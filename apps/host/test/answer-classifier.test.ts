import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  ANTHROPIC_VERSION,
  CLASSIFIER_MAX_TOKENS,
  CLASSIFIER_SYSTEM_PROMPT,
  MAX_CLASSIFIER_FIELD_CHARS,
  buildClassifierUserTurn,
  classifyRunRows,
  resolveClassifierTarget,
  validateClassificationReply,
} from '../src/answer-classifier.js';
import { ApprovalManager } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { MESSAGE_PLACEHOLDER_TEXT, Store } from '../src/store.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

const FAKE_KEY_DEEPSEEK = 'sk-FAKE-KEY-DO-NOT-LEAK-DEEPSEEK';
const FAKE_KEY_META = 'sk-FAKE-KEY-DO-NOT-LEAK-META';
const DESKTOP = { authorization: 'Bearer desktop-token' };

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ac-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

function tempServer(store: Store): HostServer {
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
  return new HostServer({
    store,
    runner: { cancel: () => undefined, cancelAll: () => undefined } as unknown as ZcodeRunner,
    policy,
    approvals,
    google: {} as unknown as GoogleConnector,
    vault: {} as unknown as Vault,
    token: 'desktop-token',
  });
}

function writeProviderConfig(configObj: unknown): string {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-zcode-'));
  const v2 = path.join(dir, 'v2');
  mkdirSync(v2, { recursive: true });
  writeFileSync(path.join(v2, 'provider_config.json'), JSON.stringify(configObj), 'utf8');
  return dir;
}

const origZcodeDir = process.env.BOTBUDDY_ZCODE_DIR;

afterEach(() => {
  if (origZcodeDir === undefined) delete process.env.BOTBUDDY_ZCODE_DIR;
  else process.env.BOTBUDDY_ZCODE_DIR = origZcodeDir;
  vi.unstubAllGlobals();
});

describe('HW-23: migration v6 + store classification methods', () => {
  it('stamps v6, round-trips classifications, tolerates corrupt JSON, and lists assistant rows in rowid order', () => {
    const store = tempStore();
    const v6 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 6').get() as
      | { version: number }
      | undefined;
    expect(v6?.version).toBe(6);

    const bot = store.createBot({ slug: 'ac-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'T');
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'chat', prompt: 'hi' });

    const r1 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: MESSAGE_PLACEHOLDER_TEXT, runId: run.id, pending: true });
    const r2 = store.insertMessage({ sessionId: session.id, role: 'user', content: 'ignored user row', runId: run.id });
    const r3 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'step 1', runId: run.id });
    const r4 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'final answer', runId: run.id });
    expect(r2.role).toBe('user');

    const rows = store.listRunAssistantRows(run.id);
    expect(rows.map((r) => r.id)).toEqual([r1.id, r3.id, r4.id]);
    expect(rows[0].placeholder).toBe(true);
    expect(rows[0].pending).toBe(true);
    expect(rows[1].placeholder).toBe(false);

    store.saveRunClassification(
      run.id,
      [
        { messageId: r3.id, label: 'progress' },
        { messageId: r4.id, label: 'answer' },
      ],
      'deepseek/deepseek-flash',
    );
    const saved = store.getRunClassification(run.id);
    expect(saved?.model).toBe('deepseek/deepseek-flash');
    expect(saved?.labels).toEqual([
      { messageId: r3.id, label: 'progress' },
      { messageId: r4.id, label: 'answer' },
    ]);

    // Corrupt JSON behaves as undefined, never throws.
    store.db.prepare('UPDATE run_classifications SET labels_json = ? WHERE run_id = ?').run('{not-json', run.id);
    expect(store.getRunClassification(run.id)).toBeUndefined();

    store.close();
  });
});

describe('HW-25: prompt assembly + D-AC-3 validation', () => {
  it('numbers rows 1..N, head-truncates to 2000 chars, and uses blank-prompt sentinel', () => {
    const longPrompt = 'P'.repeat(2500);
    const longRow = 'R'.repeat(2500);
    const turn = buildClassifierUserTurn(longPrompt, [{ content: longRow }, { content: 'short' }]);
    expect(turn).toContain('USER REQUEST:\n' + 'P'.repeat(MAX_CLASSIFIER_FIELD_CHARS) + '\n\nASSISTANT MESSAGES:\n');
    expect(turn).toContain(`1. ${'R'.repeat(MAX_CLASSIFIER_FIELD_CHARS)}\n2. short`);

    const blankTurn = buildClassifierUserTurn('   ', [{ content: 'ok' }]);
    expect(blankTurn).toContain('USER REQUEST:\n(no request text recorded)\n\nASSISTANT MESSAGES:\n1. ok');
  });

  it('validates with visibility bias (unknown/missing -> answer, out-of-range ignored, fence extracted, unparseable -> null)', () => {
    const rows = [{ id: 'm1' }, { id: 'm2' }, { id: 'm3' }];

    // Valid array
    expect(
      validateClassificationReply(
        JSON.stringify([
          { n: 1, label: 'progress' },
          { n: 2, label: 'answer' },
          { n: 3, label: 'progress' },
        ]),
        rows,
      ),
    ).toEqual([
      { messageId: 'm1', label: 'progress' },
      { messageId: 'm2', label: 'answer' },
      { messageId: 'm3', label: 'progress' },
    ]);

    // Unknown label + out-of-range n + missing row -> visibility bias ('answer')
    expect(
      validateClassificationReply(
        JSON.stringify([
          { n: 1, label: 'bogus' },
          { n: 99, label: 'progress' },
          { n: 1.5, label: 'progress' },
          { n: 2, label: 'progress' },
        ]),
        rows,
      ),
    ).toEqual([
      { messageId: 'm1', label: 'answer' },
      { messageId: 'm2', label: 'progress' },
      { messageId: 'm3', label: 'answer' },
    ]);

    // Fence-wrapped JSON array parses via bracket extraction
    expect(
      validateClassificationReply('```json\n[{"n":1,"label":"progress"},{"n":2,"label":"answer"}]\n```', rows),
    ).toEqual([
      { messageId: 'm1', label: 'progress' },
      { messageId: 'm2', label: 'answer' },
      { messageId: 'm3', label: 'answer' },
    ]);

    // Parseable-but-garbage array -> all rows answer (cached)
    expect(validateClassificationReply('[{"foo":"bar"}]', rows)).toEqual([
      { messageId: 'm1', label: 'answer' },
      { messageId: 'm2', label: 'answer' },
      { messageId: 'm3', label: 'answer' },
    ]);

    // Unparseable -> null (unavailable, no cache write)
    expect(validateClassificationReply('I cannot classify this.', rows)).toBeNull();
  });
});

describe('HW-25: D-AC-7 rev 2 provider resolution chain', () => {
  const todayConfig = {
    schemaVersion: 2,
    config: {
      providerOrder: ['deepseek-uuid', 'meta-provider', 'kimi-no-api', 'resp-only'],
      providerConfigRules: {
        providerRules: [
          {
            providerId: 'deepseek-uuid',
            config: {
              access: { type: 'api-key', apiKey: FAKE_KEY_DEEPSEEK },
              api: { type: 'anthropic-messages', baseUrl: 'https://api.deepseek.com/anthropic' },
              modelOrder: ['deepseek-flash'],
            },
          },
          {
            providerId: 'meta-provider',
            config: {
              access: { type: 'api-key', apiKey: FAKE_KEY_META },
              api: { type: 'openai-chat-completions', baseUrl: 'https://api.meta.ai/v1' },
              modelOrder: ['muse-spark-1.3-contributor'],
            },
          },
          {
            providerId: 'kimi-no-api',
            config: {
              access: { type: 'api-key', apiKey: 'sk-FAKE-KIMI' },
              modelOrder: ['kimi-k2'],
            },
          },
          {
            providerId: 'resp-only',
            config: {
              access: { type: 'api-key', apiKey: 'sk-FAKE-RESP' },
              api: { type: 'openai-responses', baseUrl: 'https://api.example.com/v1' },
              modelOrder: ['r1'],
            },
          },
        ],
      },
    },
  };

  it('resolves DeepSeek via anthropic-messages as today default, setting override wins (stripping $level), and unsupported wires fall through', () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig(todayConfig);

    // Step 2: no defaultModelSelection -> providerOrder[0] (DeepSeek) via anthropic-messages.
    const def = resolveClassifierTarget(null);
    expect(def?.providerId).toBe('deepseek-uuid');
    expect(def?.modelId).toBe('deepseek-flash');
    expect(def?.modelRef).toBe('deepseek-uuid/deepseek-flash');
    expect(def?.wire).toBe('anthropic-messages');

    // Step 1: explicit setting wins and strips $reasoningLevel.
    const override = resolveClassifierTarget('meta-provider/muse-spark-1.3-contributor$high');
    expect(override?.providerId).toBe('meta-provider');
    expect(override?.modelId).toBe('muse-spark-1.3-contributor');
    expect(override?.modelRef).toBe('meta-provider/muse-spark-1.3-contributor');
    expect(override?.wire).toBe('openai-chat-completions');

    // Unsupported setting falls through to default.
    const badSetting = resolveClassifierTarget('resp-only/r1');
    expect(badSetting?.providerId).toBe('deepseek-uuid');

    // Step 3: when default provider is unsupported, falls through to first supported in providerOrder (Meta).
    const fallbackConfig = {
      config: {
        providerOrder: ['resp-only', 'kimi-no-api', 'meta-provider'],
        providerConfigRules: todayConfig.config.providerConfigRules,
      },
    };
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig(fallbackConfig);
    const fb = resolveClassifierTarget(null);
    expect(fb?.providerId).toBe('meta-provider');
    expect(fb?.wire).toBe('openai-chat-completions');

    // None supported -> null.
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig({
      config: {
        providerOrder: ['resp-only', 'kimi-no-api'],
        providerConfigRules: todayConfig.config.providerConfigRules,
      },
    });
    expect(resolveClassifierTarget(null)).toBeNull();
  });
});

describe('HW-25: dual-wire adapters (fake HTTP, never real network)', () => {
  it('anthropic-messages: exact request shape, text-block concat, and 529 retry', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig({
      config: {
        providerOrder: ['deepseek-uuid'],
        providerConfigRules: {
          providerRules: [
            {
              providerId: 'deepseek-uuid',
              config: {
                access: { type: 'api-key', apiKey: FAKE_KEY_DEEPSEEK },
                api: { type: 'anthropic-messages', baseUrl: 'https://api.deepseek.com/anthropic/' },
                modelOrder: ['deepseek-flash'],
              },
            },
          ],
        },
      },
    });

    const calls: Array<{ url: string; init: RequestInit }> = [];
    const fakeFetch: typeof fetch = async (url, init) => {
      calls.push({ url: String(url), init: init ?? {} });
      if (calls.length === 1) {
        return new Response('overloaded', { status: 529 });
      }
      return new Response(
        JSON.stringify({
          content: [
            { type: 'text', text: '[{"n":1,"label":"progress"},' },
            { type: 'text', text: '{"n":2,"label":"answer"}]' },
          ],
        }),
        { status: 200, headers: { 'content-type': 'application/json' } },
      );
    };

    const res = await classifyRunRows({
      runId: 'run_1',
      prompt: 'Find X',
      rows: [
        { id: 'm1', content: 'Searching...' },
        { id: 'm2', content: 'Here is X.' },
      ],
      fetchImpl: fakeFetch,
    });

    expect(calls).toHaveLength(2);
    expect(calls[0].url).toBe('https://api.deepseek.com/anthropic/v1/messages');
    const headers = calls[0].init.headers as Record<string, string>;
    expect(headers['x-api-key']).toBe(FAKE_KEY_DEEPSEEK);
    expect(headers['anthropic-version']).toBe(ANTHROPIC_VERSION);
    const body = JSON.parse(String(calls[0].init.body));
    expect(body.model).toBe('deepseek-flash');
    expect(body.system).toBe(CLASSIFIER_SYSTEM_PROMPT);
    expect(body.max_tokens).toBe(CLASSIFIER_MAX_TOKENS);
    expect(body.thinking).toEqual({ type: 'disabled' });
    expect(body.temperature).toBe(0);
    expect(body.messages).toHaveLength(1);
    expect(body.messages[0].role).toBe('user');

    expect(res).toEqual({
      status: 'ready',
      model: 'deepseek-uuid/deepseek-flash',
      labels: [
        { messageId: 'm1', label: 'progress' },
        { messageId: 'm2', label: 'answer' },
      ],
    });
  });

  it('openai-chat-completions: exact request shape, timeout retry, 500 exhaustion, and 400 fail-fast', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig({
      config: {
        providerOrder: ['meta-provider'],
        providerConfigRules: {
          providerRules: [
            {
              providerId: 'meta-provider',
              config: {
                access: { type: 'api-key', apiKey: FAKE_KEY_META },
                api: { type: 'openai-chat-completions', baseUrl: 'https://api.meta.ai/v1' },
                modelOrder: ['muse-spark-1.3-contributor'],
              },
            },
          ],
        },
      },
    });

    // Timeout (abort) on attempt 1 -> success on attempt 2.
    let attempts = 0;
    let capturedUrl = '';
    let capturedHeaders: Record<string, string> = {};
    let capturedBody: any;
    const timeoutThenOk: typeof fetch = async (url, init) => {
      attempts++;
      capturedUrl = String(url);
      capturedHeaders = (init?.headers ?? {}) as Record<string, string>;
      capturedBody = JSON.parse(String(init?.body));
      if (attempts === 1) {
        throw new DOMException('aborted', 'AbortError');
      }
      return new Response(
        JSON.stringify({
          choices: [{ message: { content: '[{"n":1,"label":"answer"}]' } }],
        }),
        { status: 200 },
      );
    };

    const okRes = await classifyRunRows({
      runId: 'run_2',
      prompt: 'Hello',
      rows: [{ id: 'm1', content: 'Hi!' }],
      fetchImpl: timeoutThenOk,
    });
    expect(attempts).toBe(2);
    expect(capturedUrl).toBe('https://api.meta.ai/v1/chat/completions');
    expect(capturedHeaders.authorization).toBe(`Bearer ${FAKE_KEY_META}`);
    expect(capturedBody.max_tokens).toBe(CLASSIFIER_MAX_TOKENS);
    expect(capturedBody.messages[0]).toEqual({ role: 'system', content: CLASSIFIER_SYSTEM_PROMPT });
    expect(okRes).toEqual({
      status: 'ready',
      model: 'meta-provider/muse-spark-1.3-contributor',
      labels: [{ messageId: 'm1', label: 'answer' }],
    });

    // 500 then 500 -> unavailable (2 attempts).
    let fiveHundreds = 0;
    const always500: typeof fetch = async () => {
      fiveHundreds++;
      return new Response('err', { status: 500 });
    };
    const res500 = await classifyRunRows({
      runId: 'run_3',
      prompt: 'Hello',
      rows: [{ id: 'm1', content: 'Hi!' }],
      fetchImpl: always500,
    });
    expect(fiveHundreds).toBe(2);
    expect(res500).toEqual({ status: 'unavailable' });

    // 400 -> fail fast (1 attempt, no retry).
    let fourHundreds = 0;
    const always400: typeof fetch = async () => {
      fourHundreds++;
      return new Response('bad request', { status: 400 });
    };
    const res400 = await classifyRunRows({
      runId: 'run_4',
      prompt: 'Hello',
      rows: [{ id: 'm1', content: 'Hi!' }],
      fetchImpl: always400,
    });
    expect(fourHundreds).toBe(1);
    expect(res400).toEqual({ status: 'unavailable' });
  });

  it('REL-F1 truncation regression: 4-row anthropic request sends flat max_tokens=1024 and thinking disabled', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig({
      config: {
        providerOrder: ['deepseek-uuid'],
        providerConfigRules: {
          providerRules: [
            {
              providerId: 'deepseek-uuid',
              config: {
                access: { type: 'api-key', apiKey: FAKE_KEY_DEEPSEEK },
                api: { type: 'anthropic-messages', baseUrl: 'https://api.deepseek.com/anthropic' },
                modelOrder: ['deepseek-flash'],
              },
            },
          ],
        },
      },
    });

    let capturedBody: any = null;
    const fakeFetch: typeof fetch = async (_url, init) => {
      capturedBody = JSON.parse(String(init?.body));
      // Simulate DeepSeek compat behavior: only return text when thinking is disabled or cap >= 1024.
      if (capturedBody.max_tokens < 1024 || capturedBody.thinking?.type !== 'disabled') {
        return new Response(
          JSON.stringify({ stop_reason: 'max_tokens', content: [{ type: 'thinking', thinking: 'truncated...' }] }),
          { status: 200 },
        );
      }
      return new Response(
        JSON.stringify({
          stop_reason: 'end_turn',
          content: [
            {
              type: 'text',
              text: '[{"n":1,"label":"progress"},{"n":2,"label":"progress"},{"n":3,"label":"answer"},{"n":4,"label":"answer"}]',
            },
          ],
        }),
        { status: 200 },
      );
    };

    const res = await classifyRunRows({
      runId: 'run_4row',
      prompt: 'Find laptops on verkkokauppa',
      rows: [
        { id: 'm1', content: 'Opening verkkokauppa...' },
        { id: 'm2', content: 'Comparing prices...' },
        { id: 'm3', content: 'Here are the top 3 laptops.' },
        { id: 'm4', content: 'Would you like me to filter by RAM?' },
      ],
      fetchImpl: fakeFetch,
    });

    expect(capturedBody.max_tokens).toBe(1024);
    expect(capturedBody.thinking).toEqual({ type: 'disabled' });
    expect(res).toEqual({
      status: 'ready',
      model: 'deepseek-uuid/deepseek-flash',
      labels: [
        { messageId: 'm1', label: 'progress' },
        { messageId: 'm2', label: 'progress' },
        { messageId: 'm3', label: 'answer' },
        { messageId: 'm4', label: 'answer' },
      ],
    });
  });
});

describe('HW-24: GET /runs/:id/classification route shapes and cache semantics', () => {
  it('handles 404, live run, zero-row fast path, miss->ready->cached:true, and unavailable without cache write', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig({
      config: {
        providerOrder: ['deepseek-uuid'],
        providerConfigRules: {
          providerRules: [
            {
              providerId: 'deepseek-uuid',
              config: {
                access: { type: 'api-key', apiKey: FAKE_KEY_DEEPSEEK },
                api: { type: 'anthropic-messages', baseUrl: 'https://api.deepseek.com/anthropic' },
                modelOrder: ['deepseek-flash'],
              },
            },
          ],
        },
      },
    });

    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({ slug: 'route-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'Route');

    // 404 unknown run
    const notFound = await server.app.inject({ method: 'GET', url: '/runs/run_missing/classification', headers: DESKTOP });
    expect(notFound.statusCode).toBe(404);
    expect(notFound.json()).toEqual({ error: 'run not found' });

    // Live run -> unavailable, no cache row
    const liveRun = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'chat', prompt: 'live' });
    const liveRes = await server.app.inject({ method: 'GET', url: `/runs/${liveRun.id}/classification`, headers: DESKTOP });
    expect(liveRes.statusCode).toBe(200);
    expect(liveRes.json()).toEqual({ status: 'unavailable' });
    expect(store.getRunClassification(liveRun.id)).toBeUndefined();

    // Zero settled non-placeholder rows -> ready/[]/model:null persisted without model call
    const emptyRun = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'chat', prompt: 'empty' });
    store.updateRun(emptyRun.id, { status: 'completed', endedAt: new Date().toISOString() });
    store.insertMessage({ sessionId: session.id, role: 'assistant', content: MESSAGE_PLACEHOLDER_TEXT, runId: emptyRun.id, pending: true });
    const emptyFirst = await server.app.inject({ method: 'GET', url: `/runs/${emptyRun.id}/classification`, headers: DESKTOP });
    expect(emptyFirst.statusCode).toBe(200);
    expect(emptyFirst.json()).toEqual({ status: 'ready', labels: [], model: null, cached: false });
    const emptySecond = await server.app.inject({ method: 'GET', url: `/runs/${emptyRun.id}/classification`, headers: DESKTOP });
    expect(emptySecond.json()).toEqual({ status: 'ready', labels: [], model: null, cached: true });

    // Miss -> ready (cached: false) -> hit (cached: true)
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'chat', prompt: 'What is 2+2?' });
    store.updateRun(run.id, { status: 'completed', endedAt: new Date().toISOString() });
    const m1 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'Calculating...', runId: run.id });
    const m2 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: '4', runId: run.id });

    let fetchCount = 0;
    vi.stubGlobal('fetch', async () => {
      fetchCount++;
      return new Response(
        JSON.stringify({ content: [{ type: 'text', text: '[{"n":1,"label":"progress"},{"n":2,"label":"answer"}]' }] }),
        { status: 200 },
      );
    });

    const miss = await server.app.inject({ method: 'GET', url: `/runs/${run.id}/classification`, headers: DESKTOP });
    expect(miss.statusCode).toBe(200);
    expect(miss.json()).toEqual({
      status: 'ready',
      labels: [
        { messageId: m1.id, label: 'progress' },
        { messageId: m2.id, label: 'answer' },
      ],
      model: 'deepseek-uuid/deepseek-flash',
      cached: false,
    });
    expect(fetchCount).toBe(1);

    const hit = await server.app.inject({ method: 'GET', url: `/runs/${run.id}/classification`, headers: DESKTOP });
    expect(hit.statusCode).toBe(200);
    expect(hit.json().cached).toBe(true);
    expect(fetchCount).toBe(1);

    // Provider failure -> unavailable, NO cache write
    const failRun = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'chat', prompt: 'fail' });
    store.updateRun(failRun.id, { status: 'completed', endedAt: new Date().toISOString() });
    store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'output', runId: failRun.id });
    vi.stubGlobal('fetch', async () => new Response('bad', { status: 400 }));

    const failRes = await server.app.inject({ method: 'GET', url: `/runs/${failRun.id}/classification`, headers: DESKTOP });
    expect(failRes.statusCode).toBe(200);
    expect(failRes.json()).toEqual({ status: 'unavailable' });
    expect(store.getRunClassification(failRun.id)).toBeUndefined();

    await server.app.close();
    store.close();
  });
});
