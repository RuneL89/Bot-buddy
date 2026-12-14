import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { DatabaseSync } from 'node:sqlite';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ANTHROPIC_VERSION } from '../src/answer-classifier.js';
import { ApprovalManager } from '../src/approvals.js';
import { generateBotProposal, generateClarifyingQuestions } from '../src/bot-wizard.js';
import {
  NON_PHOTOCRAFT_DISALLOWED,
  commitMascotPreview,
  generateCustomMascot,
  isValidPngFile,
  resolveBaseMascotPath,
} from '../src/mascot-gen.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import { BOT_MARKER_FILE, composePrompt, ensureBotWorkspace, readBotDocs } from '../src/workspace.js';
import type { GoogleConnector } from '../src/google.js';
import type { RunnerOptions, RunnerResult, ZcodeRunner } from '../src/runner.js';
import type { Vault } from '../src/vault.js';

const DESKTOP = { authorization: 'Bearer desktop-token' };
const FAKE_KEY_OPENAI = 'sk-FAKE-WIZARD-OPENAI-DO-NOT-LEAK';
const FAKE_KEY_ANTHROPIC = 'sk-FAKE-WIZARD-ANTHROPIC-DO-NOT-LEAK';

const tempDirs: string[] = [];
const origZcodeDir = process.env.BOTBUDDY_ZCODE_DIR;

function mkTempDir(prefix: string): string {
  const dir = mkdtempSync(path.join(os.tmpdir(), prefix));
  tempDirs.push(dir);
  return dir;
}

function tempStore(): Store {
  const dir = mkTempDir('botbuddy-bots-db-');
  return new Store(path.join(dir, 'test.sqlite'));
}

function tempServer(
  store: Store,
  runnerOverrides?: Partial<Pick<ZcodeRunner, 'run' | 'cancel' | 'cancelAll'>>,
): HostServer {
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
  const runner = {
    run: async (_opts: RunnerOptions): Promise<RunnerResult> => ({
      sessionId: 'zcode_ses_default',
      response: 'ok',
      exitCode: 0,
      timedOut: false,
      stderrTail: '',
    }),
    cancel: () => undefined,
    cancelAll: () => undefined,
    ...runnerOverrides,
  } as unknown as ZcodeRunner;

  return new HostServer({
    store,
    runner,
    policy,
    approvals,
    google: {} as unknown as GoogleConnector,
    vault: {} as unknown as Vault,
    token: 'desktop-token',
  });
}

function multipartFile(filename: string, content: string | Buffer, contentType = 'text/plain') {
  const boundary = '----BotBuddyBotsTestBoundary';
  const head = Buffer.from(
    `--${boundary}\r\n` +
      `Content-Disposition: form-data; name="file"; filename="${filename}"\r\n` +
      `Content-Type: ${contentType}\r\n\r\n`,
    'utf8',
  );
  const body = Buffer.isBuffer(content) ? content : Buffer.from(content, 'utf8');
  const tail = Buffer.from(`\r\n--${boundary}--\r\n`, 'utf8');
  return {
    contentType: `multipart/form-data; boundary=${boundary}`,
    payload: Buffer.concat([head, body, tail]),
  };
}

function writeProviderConfig(configObj: unknown): string {
  const dir = mkTempDir('botbuddy-wizard-zcode-');
  const v2 = path.join(dir, 'v2');
  mkdirSync(v2, { recursive: true });
  writeFileSync(path.join(v2, 'provider_config.json'), JSON.stringify(configObj), 'utf8');
  return dir;
}

function twoWireProviderConfig() {
  return {
    config: {
      providerOrder: ['openai-prov', 'anthropic-prov'],
      defaultModelSelection: { providerId: 'openai-prov', modelId: 'gpt-4o-mini' },
      providerConfigRules: {
        providerRules: [
          {
            providerId: 'openai-prov',
            config: {
              api: { type: 'openai-chat-completions', baseUrl: 'https://openai.example.test/v1' },
              access: { type: 'api-key', apiKey: FAKE_KEY_OPENAI },
              modelOrder: ['gpt-4o-mini'],
            },
          },
          {
            providerId: 'anthropic-prov',
            config: {
              api: { type: 'anthropic-messages', baseUrl: 'https://anthropic.example.test' },
              access: { type: 'api-key', apiKey: FAKE_KEY_ANTHROPIC },
              modelOrder: ['claude-3-5-sonnet'],
            },
          },
        ],
      },
    },
  };
}

async function waitFor(predicate: () => boolean, timeoutMs = 2000): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (predicate()) return;
    await new Promise((r) => setTimeout(r, 15));
  }
  throw new Error('waitFor timed out');
}

afterEach(() => {
  if (origZcodeDir === undefined) delete process.env.BOTBUDDY_ZCODE_DIR;
  else process.env.BOTBUDDY_ZCODE_DIR = origZcodeDir;
  vi.unstubAllGlobals();
  while (tempDirs.length) {
    const dir = tempDirs.pop()!;
    try {
      rmSync(dir, { recursive: true, force: true });
    } catch {
      /* ignore locked sqlite handles if any */
    }
  }
});

describe('migration v7 (HW-26)', () => {
  it('fresh DB stamps v7 and creates all multi-bot columns', () => {
    const store = tempStore();
    const v7 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 7').get() as
      | { version: number }
      | undefined;
    expect(v7?.version).toBe(7);

    const botCols = (store.db.prepare('PRAGMA table_info(bots)').all() as Array<{ name: string }>).map((c) => c.name);
    expect(botCols).toEqual(expect.arrayContaining(['tagline', 'avatar_path', 'avatar_updated_at', 'is_primary']));

    const sesCols = (store.db.prepare('PRAGMA table_info(sessions)').all() as Array<{ name: string }>).map((c) => c.name);
    expect(sesCols).toContain('persona_hash');
    store.close();
  });

  it('upgrades a pre-v7 (v6) database, adds all columns, backfills primary, and stamps v7', () => {
    const dir = mkTempDir('botbuddy-v6-upgrade-');
    const file = path.join(dir, 'legacy.sqlite');
    const raw = new DatabaseSync(file);
    raw.exec(`
      CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL);
      INSERT INTO schema_migrations (version, applied_at) VALUES
        (1, '2026-01-01T00:00:00Z'),
        (2, '2026-01-01T00:00:00Z'),
        (3, '2026-01-01T00:00:00Z'),
        (4, '2026-01-01T00:00:00Z'),
        (5, '2026-01-01T00:00:00Z'),
        (6, '2026-01-01T00:00:00Z');
      CREATE TABLE bots (
        id TEXT PRIMARY KEY, slug TEXT NOT NULL UNIQUE, name TEXT NOT NULL,
        workspace_path TEXT NOT NULL, persona TEXT, model_label TEXT, model TEXT,
        disabled_tools_json TEXT NOT NULL DEFAULT '[]',
        created_at TEXT NOT NULL, archived_at TEXT
      );
      CREATE TABLE sessions (
        id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, zcode_session_id TEXT, title TEXT,
        status TEXT NOT NULL, created_at TEXT NOT NULL, last_active_at TEXT NOT NULL, digest TEXT
      );
      CREATE TABLE messages (
        id TEXT PRIMARY KEY, session_id TEXT NOT NULL, role TEXT NOT NULL,
        content TEXT NOT NULL, created_at TEXT NOT NULL, run_id TEXT,
        pending INTEGER NOT NULL DEFAULT 0, queued INTEGER NOT NULL DEFAULT 0
      );
      CREATE TABLE runs (
        id TEXT PRIMARY KEY, session_id TEXT NOT NULL, bot_id TEXT NOT NULL, task_id TEXT,
        mode TEXT NOT NULL, prompt TEXT, status TEXT NOT NULL, exit_code INTEGER,
        started_at TEXT NOT NULL, ended_at TEXT, error_code TEXT, error_text TEXT,
        usage_json TEXT, pid INTEGER, model TEXT, origin TEXT
      );
      CREATE TABLE vault_items (
        id TEXT PRIMARY KEY, kind TEXT NOT NULL, site TEXT, username_hint TEXT, card_brand TEXT,
        card_last4 TEXT, exp_month INTEGER, exp_year INTEGER, holder_name TEXT,
        label TEXT, fields_json TEXT, credential_ref TEXT NOT NULL, created_at TEXT NOT NULL, last_used_at TEXT
      );
      CREATE TABLE run_classifications (
        run_id TEXT PRIMARY KEY, labels_json TEXT NOT NULL, model TEXT, created_at TEXT NOT NULL
      );
      INSERT INTO bots (id, slug, name, workspace_path, created_at)
        VALUES ('bot_p', 'primary', 'Buddy', 'C:\\tmp\\primary', '2026-01-01T00:00:00Z');
      INSERT INTO bots (id, slug, name, workspace_path, created_at)
        VALUES ('bot_s', 'travel', 'Atlas', 'C:\\tmp\\travel', '2026-01-02T00:00:00Z');
      INSERT INTO sessions (id, bot_id, title, status, created_at, last_active_at)
        VALUES ('ses_1', 'bot_p', 'Old chat', 'active', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');
    `);
    raw.close();

    const store = new Store(file);
    const botCols = (store.db.prepare('PRAGMA table_info(bots)').all() as Array<{ name: string }>).map((c) => c.name);
    expect(botCols).toEqual(expect.arrayContaining(['tagline', 'avatar_path', 'avatar_updated_at', 'is_primary']));
    const sesCols = (store.db.prepare('PRAGMA table_info(sessions)').all() as Array<{ name: string }>).map((c) => c.name);
    expect(sesCols).toContain('persona_hash');

    expect(store.getBot('bot_p').is_primary).toBe(1);
    expect(store.getBot('bot_s').is_primary).toBe(0);
    const v7 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 7').get() as
      | { version: number }
      | undefined;
    expect(v7?.version).toBe(7);
    store.close();
  });

  it('v6->v7 backfill promotes oldest bot to primary when no slug=primary row exists', () => {
    const dir = mkTempDir('botbuddy-v6-fallback-');
    const file = path.join(dir, 'legacy-nonprimary.sqlite');
    const raw = new DatabaseSync(file);
    raw.exec(`
      CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL);
      INSERT INTO schema_migrations (version, applied_at) VALUES
        (1, '2026-01-01T00:00:00Z'), (2, '2026-01-01T00:00:00Z'), (3, '2026-01-01T00:00:00Z'),
        (4, '2026-01-01T00:00:00Z'), (5, '2026-01-01T00:00:00Z'), (6, '2026-01-01T00:00:00Z');
      CREATE TABLE bots (
        id TEXT PRIMARY KEY, slug TEXT NOT NULL UNIQUE, name TEXT NOT NULL,
        workspace_path TEXT NOT NULL, persona TEXT, model_label TEXT, model TEXT,
        disabled_tools_json TEXT NOT NULL DEFAULT '[]', created_at TEXT NOT NULL, archived_at TEXT
      );
      CREATE TABLE sessions (
        id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, zcode_session_id TEXT, title TEXT,
        status TEXT NOT NULL, created_at TEXT NOT NULL, last_active_at TEXT NOT NULL, digest TEXT
      );
      INSERT INTO bots (id, slug, name, workspace_path, created_at)
        VALUES ('bot_old', 'alpha', 'Alpha', 'C:\\tmp\\alpha', '2026-01-01T00:00:00Z');
      INSERT INTO bots (id, slug, name, workspace_path, created_at)
        VALUES ('bot_new', 'beta', 'Beta', 'C:\\tmp\\beta', '2026-01-02T00:00:00Z');
    `);
    raw.close();

    const store = new Store(file);
    expect(store.getBot('bot_old').is_primary).toBe(1);
    expect(store.getBot('bot_new').is_primary).toBe(0);
    store.close();
  });
});

describe('Bot CRUD & disk-as-source-of-truth (HW-28, D-MB-3, D-MB-4)', () => {
  it('validates explicit model, scaffolds specialist workspace, enriches GET /bots ordering/status, and reflects disk edits live', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const root = mkTempDir('botbuddy-crud-ws-');
    const primaryWs = path.join(root, 'primary');
    const travelWs = path.join(root, 'travel');
    const chefWs = path.join(root, 'chef');

    const primary = store.ensurePrimaryBot(primaryWs);
    ensureBotWorkspace(primary);

    // POST /bots requires explicit valid model.
    const noModel = await server.app.inject({
      method: 'POST',
      url: '/bots',
      headers: DESKTOP,
      payload: { name: 'Missing Model', workspacePath: travelWs },
    });
    expect(noModel.statusCode).toBe(400);

    const badModel = await server.app.inject({
      method: 'POST',
      url: '/bots',
      headers: DESKTOP,
      payload: { name: 'Bad Model', model: 'just-a-string', workspacePath: travelWs },
    });
    expect(badModel.statusCode).toBe(400);

    // Create two specialist bots.
    const travelRes = await server.app.inject({
      method: 'POST',
      url: '/bots',
      headers: DESKTOP,
      payload: {
        name: 'Atlas',
        slug: 'travel',
        tagline: 'Plans effortless trips',
        model: 'deepseek/deepseek-chat',
        workspacePath: travelWs,
        personalityMd: '# Atlas\nCalm and well-organized.\n',
        purposeMd: '# Purpose\nBuild day-by-day travel itineraries.\n',
        disabledTools: ['mcp__rea'],
      },
    });
    expect(travelRes.statusCode).toBe(201);
    const travel = travelRes.json();
    expect(travel.slug).toBe('travel');
    expect(travel.model).toBe('deepseek/deepseek-chat');
    expect(travel.isPrimary).toBe(false);
    expect(travel.lastChat).toBeNull();
    expect(travel.status).toBe('idle');

    // Verify scaffolded files and marker on disk.
    expect(existsSync(path.join(travelWs, 'personality.md'))).toBe(true);
    expect(existsSync(path.join(travelWs, 'purpose.md'))).toBe(true);
    expect(existsSync(path.join(travelWs, 'AGENTS.md'))).toBe(true);
    expect(existsSync(path.join(travelWs, 'files'))).toBe(true);
    expect(existsSync(path.join(travelWs, 'outputs'))).toBe(true);
    expect(existsSync(path.join(travelWs, BOT_MARKER_FILE))).toBe(true);
    const marker = JSON.parse(readFileSync(path.join(travelWs, BOT_MARKER_FILE), 'utf8'));
    expect(marker.botId).toBe(travel.id);
    expect(marker.slug).toBe('travel');

    const chefRes = await server.app.inject({
      method: 'POST',
      url: '/bots',
      headers: DESKTOP,
      payload: {
        name: 'Chef Remy',
        slug: 'chef',
        tagline: 'Weeknight meal prep',
        model: 'deepseek/deepseek-chat',
        workspacePath: chefWs,
        personalityMd: '# Chef Remy\nWarm kitchen mentor.\n',
        purposeMd: '# Purpose\nPlan recipes and grocery lists.\n',
      },
    });
    expect(chefRes.statusCode).toBe(201);
    const chef = chefRes.json();

    // Seed conversations with explicit timestamps so Travel is more recent than Chef.
    const sesChef = store.createSession(chef.id, 'Pasta night');
    store.insertMessage({ sessionId: sesChef.id, role: 'user', content: 'Dinner ideas?' });
    store.insertMessage({ sessionId: sesChef.id, role: 'assistant', content: 'Cacio e pepe!' });
    store.db.prepare('UPDATE sessions SET last_active_at = ? WHERE id = ?').run('2026-12-13T10:00:00.000Z', sesChef.id);

    const sesTravel = store.createSession(travel.id, 'Kyoto spring trip');
    store.insertMessage({ sessionId: sesTravel.id, role: 'user', content: 'Plan 4 days in Kyoto' });
    store.insertMessage({ sessionId: sesTravel.id, role: 'assistant', content: 'Day 1: Higashiyama' });
    store.insertMessage({ sessionId: sesTravel.id, role: 'system', content: 'ignored from count' });
    store.insertMessage({ sessionId: sesTravel.id, role: 'user', content: 'Add ramen stops' });
    store.db.prepare('UPDATE sessions SET last_active_at = ? WHERE id = ?').run('2026-12-13T12:00:00.000Z', sesTravel.id);

    // Make Chef working (active run) and Travel needs_you (pending approval).
    const chefRun = store.createRun({ sessionId: sesChef.id, botId: chef.id, mode: 'guarded', prompt: 'cook' });
    expect(chefRun.status).toBe('running');
    const travelRun = store.createRun({ sessionId: sesTravel.id, botId: travel.id, mode: 'guarded', prompt: 'book' });
    store.updateRun(travelRun.id, { status: 'completed', endedAt: new Date().toISOString() });
    store.createApproval({
      runId: travelRun.id,
      toolName: 'mcp__botbuddy-gmail__send',
      actionClass: 'A3',
      argsRedactedJson: '{}',
      argsHash: 'h1',
      riskSummary: 'send email',
      origin: 'chat',
    });

    const listRes = await server.app.inject({ method: 'GET', url: '/bots', headers: DESKTOP });
    expect(listRes.statusCode).toBe(200);
    const list = listRes.json() as any[];
    expect(list.map((b) => b.id)).toEqual([primary.id, travel.id, chef.id]);
    expect(list[0].isPrimary).toBe(true);
    expect(list[1].lastChat).toEqual({
      sessionId: sesTravel.id,
      title: 'Kyoto spring trip',
      messageCount: 3, // user + assistant only; system row excluded
      lastActiveAt: '2026-12-13T12:00:00.000Z',
    });
    expect(list[1].status).toBe('needs_you');
    expect(list[1].pendingCount).toBe(1);
    expect(list[2].lastChat.title).toBe('Pasta night');
    expect(list[2].lastChat.messageCount).toBe(2);
    expect(list[2].status).toBe('working');

    // Flipping Chef's session newer reorders Chef ahead of Travel (primary stays #1).
    store.db.prepare('UPDATE sessions SET last_active_at = ? WHERE id = ?').run('2026-12-13T15:00:00.000Z', sesChef.id);
    const listAfter = (await server.app.inject({ method: 'GET', url: '/bots', headers: DESKTOP })).json() as any[];
    expect(listAfter.map((b) => b.id)).toEqual([primary.id, chef.id, travel.id]);

    // PUT /bots/:id refuses primary .md edits (400).
    const editPrimaryMd = await server.app.inject({
      method: 'PUT',
      url: `/bots/${primary.id}`,
      headers: DESKTOP,
      payload: { personalityMd: '# Custom Buddy' },
    });
    expect(editPrimaryMd.statusCode).toBe(400);

    // PUT /bots/:id updates specialist disk files directly.
    const editTravel = await server.app.inject({
      method: 'PUT',
      url: `/bots/${travel.id}`,
      headers: DESKTOP,
      payload: {
        name: 'Atlas Pro',
        tagline: 'Global itinerary architect',
        personalityMd: '# Atlas Pro\nCrisp, energetic, detail-oriented.\n',
        purposeMd: '# Purpose\nDesign multi-city trips.\n',
      },
    });
    expect(editTravel.statusCode).toBe(200);
    expect(readFileSync(path.join(travelWs, 'personality.md'), 'utf8')).toContain('Crisp, energetic');
    expect(readFileSync(path.join(travelWs, 'purpose.md'), 'utf8')).toContain('Design multi-city trips');

    // External disk edit appears immediately on GET /bots/:id (D-MB-4 single source of truth).
    writeFileSync(path.join(travelWs, 'personality.md'), '# External VS Code Edit\nSpeaks in haiku.\n', 'utf8');
    const fetched = await server.app.inject({ method: 'GET', url: `/bots/${travel.id}`, headers: DESKTOP });
    expect(fetched.statusCode).toBe(200);
    expect(fetched.json().personalityMd).toContain('Speaks in haiku.');
    expect(fetched.json().disabledTools).toEqual(['mcp__rea']);

    await server.app.close();
    store.close();
  });
});

describe('composePrompt & resumed-session persona delta (HW-26, D-MB-5)', () => {
  it('injects specialist docs on new sessions, delta on changed resumed sessions, and plain text when unchanged', () => {
    const fresh = composePrompt({
      botName: 'Atlas',
      userText: 'Plan Tokyo',
      personalityMd: '# Atlas\nPlayful guide.',
      purposeMd: '# Purpose\nTravel planning.',
      isPrimary: false,
      isNewSession: true,
    });
    expect(fresh).toContain('consult and follow your specialist persona and purpose');
    expect(fresh).toContain('--- personality.md ---');
    expect(fresh).toContain('Playful guide.');
    expect(fresh).toContain('--- purpose.md ---');
    expect(fresh).toContain('Travel planning.');
    expect(fresh).toContain('Plan Tokyo');

    const resumedUnchanged = composePrompt({
      botName: 'Atlas',
      userText: 'What about Kyoto?',
      personalityMd: '# Atlas\nPlayful guide.',
      purposeMd: '# Purpose\nTravel planning.',
      instructionsChanged: false,
      isPrimary: false,
      isNewSession: false,
    });
    expect(resumedUnchanged).toBe('What about Kyoto?');

    const resumedChanged = composePrompt({
      botName: 'Atlas',
      userText: 'Now make it budget-friendly',
      personalityMd: '# Atlas\nUltra-frugal backpacker tone.',
      purposeMd: '# Purpose\nBudget travel planning.',
      instructionsChanged: true,
      isPrimary: false,
      isNewSession: false,
    });
    expect(resumedChanged).toContain('Updated bot instructions for Atlas');
    expect(resumedChanged).toContain('Ultra-frugal backpacker tone.');
    expect(resumedChanged).toContain('Budget travel planning.');
    expect(resumedChanged).toContain('Now make it budget-friendly');

    const primaryResumed = composePrompt({
      botName: 'Buddy',
      userText: 'Hello',
      personalityMd: 'ignored',
      instructionsChanged: true,
      isPrimary: true,
      isNewSession: false,
    });
    expect(primaryResumed).toBe('Hello');
  });

  it('tracks persona_hash across chat turns and injects delta only after disk edits', async () => {
    const store = tempStore();
    const prompts: string[] = [];
    const server = tempServer(store, {
      run: async (opts) => {
        prompts.push(opts.prompt);
        return {
          sessionId: 'zcode_ses_travel_1',
          response: `reply ${prompts.length}`,
          exitCode: 0,
          timedOut: false,
          stderrTail: '',
        };
      },
    });
    const ws = mkTempDir('botbuddy-delta-ws-');
    const bot = store.createBot({
      slug: 'delta-travel',
      name: 'Atlas',
      workspacePath: ws,
      model: 'deepseek/deepseek-chat',
    });
    ensureBotWorkspace(bot, {
      personalityMd: '# Atlas\nInitial friendly tone.\n',
      purposeMd: '# Purpose\nInitial itinerary scope.\n',
    });

    // Turn 1: new session -> injects full personality + purpose and records persona_hash.
    const r1 = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId: bot.id, text: 'Plan Lisbon' },
    });
    expect(r1.statusCode).toBe(200);
    const { sessionId, runId: run1 } = r1.json();
    await waitFor(() => store.getRun(run1)?.status === 'completed');
    expect(prompts[0]).toContain('Initial friendly tone.');
    expect(prompts[0]).toContain('Initial itinerary scope.');
    const initialHash = readBotDocs(ws).hash;
    expect(store.getSession(sessionId).persona_hash).toBe(initialHash);

    // Turn 2: resumed without disk changes (also omitting botId to verify session->bot resolution) -> plain userText.
    const r2 = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { sessionId, text: 'Add Sintra day trip' },
    });
    expect(r2.statusCode).toBe(200);
    const { runId: run2 } = r2.json();
    await waitFor(() => store.getRun(run2)?.status === 'completed');
    expect(store.getRun(run2).bot_id).toBe(bot.id);
    expect(prompts[1]).toBe('Add Sintra day trip');

    // External disk edit to personality.md -> Turn 3 injects "Updated bot instructions" delta.
    writeFileSync(path.join(ws, 'personality.md'), '# Atlas\nSpeak like a luxury concierge.\n', 'utf8');
    const r3 = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId: bot.id, sessionId, text: 'Recommend hotels' },
    });
    expect(r3.statusCode).toBe(200);
    const { runId: run3 } = r3.json();
    await waitFor(() => store.getRun(run3)?.status === 'completed');
    expect(prompts[2]).toContain('Updated bot instructions for Atlas');
    expect(prompts[2]).toContain('Speak like a luxury concierge.');
    expect(prompts[2]).toContain('Recommend hotels');
    expect(store.getSession(sessionId).persona_hash).toBe(readBotDocs(ws).hash);
    expect(store.getSession(sessionId).persona_hash).not.toBe(initialHash);

    await server.app.close();
    store.close();
  });
});

describe('global single-run serialization (HW-27, D-MB-11)', () => {
  it('queues cross-bot sends FIFO while Bot A is running, drains on finish, and cancels Bot A on interrupt:true', async () => {
    const store = tempStore();
    const cancelled: string[] = [];
    const startedRuns: Array<{ runId: string; botId: string; prompt: string }> = [];
    const resolvers = new Map<string, (res: RunnerResult) => void>();

    const server = tempServer(store, {
      run: (opts) => {
        startedRuns.push({ runId: opts.runId, botId: opts.botId, prompt: opts.prompt });
        return new Promise<RunnerResult>((resolve) => {
          resolvers.set(opts.runId, resolve);
        });
      },
      cancel: (runId) => {
        cancelled.push(runId);
        const resolve = resolvers.get(runId);
        if (resolve) {
          resolvers.delete(runId);
          resolve({ exitCode: null, timedOut: false, stderrTail: '' });
        }
      },
    });

    const wsA = mkTempDir('botbuddy-ser-a-');
    const wsB = mkTempDir('botbuddy-ser-b-');
    const botA = store.createBot({ slug: 'bot-a', name: 'Bot Alpha', workspacePath: wsA, model: 'deepseek/deepseek-chat' });
    const botB = store.createBot({ slug: 'bot-b', name: 'Bot Beta', workspacePath: wsB, model: 'deepseek/deepseek-chat' });
    ensureBotWorkspace(botA);
    ensureBotWorkspace(botB);

    // Start run on Bot A (stays pending).
    const resA = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId: botA.id, text: 'Long task on A' },
    });
    expect(resA.statusCode).toBe(200);
    const runA = resA.json().runId as string;
    await waitFor(() => resolvers.has(runA));

    // Send message to Bot B while Bot A is running -> queued!
    const resB = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId: botB.id, text: 'Queued task on B' },
    });
    expect(resB.statusCode).toBe(200);
    const bodyB = resB.json();
    expect(bodyB.queued).toBe(true);
    expect(bodyB.activeRunId).toBe(runA);
    expect(bodyB.activeBotId).toBe(botA.id);
    expect(bodyB.activeBotName).toBe('Bot Alpha');
    expect(store.listQueuedMessages(bodyB.sessionId)).toHaveLength(1);

    // Finish Bot A -> Bot B's queued message drains automatically!
    resolvers.get(runA)!({ sessionId: 'z_a', response: 'done A', exitCode: 0, timedOut: false, stderrTail: '' });
    resolvers.delete(runA);
    await waitFor(() => startedRuns.some((r) => r.botId === botB.id));
    const drainedRunB = startedRuns.find((r) => r.botId === botB.id)!;
    expect(drainedRunB.prompt).toContain('Queued task on B');

    // Finish Bot B's drained run.
    resolvers.get(drainedRunB.runId)!({ sessionId: 'z_b', response: 'done B', exitCode: 0, timedOut: false, stderrTail: '' });
    resolvers.delete(drainedRunB.runId);
    await waitFor(() => store.getRun(drainedRunB.runId)?.status === 'completed');

    // Start another run on Bot A, then interrupt it from Bot B with interrupt:true.
    const resA2 = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId: botA.id, text: 'Another task on A' },
    });
    const runA2 = resA2.json().runId as string;
    await waitFor(() => resolvers.has(runA2));

    const interruptB = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId: botB.id, text: 'Urgent task on B', interrupt: true },
    });
    expect(interruptB.statusCode).toBe(200);
    const runB2 = interruptB.json().runId as string;
    expect(interruptB.json().queued).toBeUndefined();
    expect(cancelled).toContain(runA2);
    expect(store.getRun(runA2).status).toBe('cancelled');
    await waitFor(() => resolvers.has(runB2));

    resolvers.get(runB2)!({ sessionId: 'z_b2', response: 'done B2', exitCode: 0, timedOut: false, stderrTail: '' });
    resolvers.delete(runB2);
    await waitFor(() => store.getRun(runB2)?.status === 'completed');

    await server.app.close();
    store.close();
  });
});

describe('workspace files routes (HW-28)', () => {
  it('uploads into files/, lists files/ and outputs/, downloads, deletes, and rejects path traversal', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const ws = mkTempDir('botbuddy-files-ws-');
    const bot = store.createBot({ slug: 'files-bot', name: 'Archivist', workspacePath: ws, model: 'deepseek/deepseek-chat' });
    ensureBotWorkspace(bot);

    // Plant a secret file in the workspace root (outside files/ and outputs/) to test traversal blocks.
    const outsideSecret = path.join(ws, 'secret.txt');
    writeFileSync(outsideSecret, 'DO_NOT_READ', 'utf8');

    // Seed an output artifact in outputs/.
    writeFileSync(path.join(ws, 'outputs', 'report.md'), '# Final Report\n', 'utf8');

    // Upload a file into files/.
    const mp = multipartFile('brief.txt', 'Client brief contents');
    const upload = await server.app.inject({
      method: 'POST',
      url: `/bots/${bot.id}/files`,
      headers: { ...DESKTOP, 'content-type': mp.contentType },
      payload: mp.payload,
    });
    expect(upload.statusCode).toBe(200);
    expect(upload.json()).toEqual({
      ok: true,
      files: [{ name: 'brief.txt', size: 21, folder: 'files' }],
    });
    expect(readFileSync(path.join(ws, 'files', 'brief.txt'), 'utf8')).toBe('Client brief contents');

    // Non-multipart POST fails cleanly with 400.
    const badUpload = await server.app.inject({
      method: 'POST',
      url: `/bots/${bot.id}/files`,
      headers: DESKTOP,
      payload: { not: 'multipart' },
    });
    expect(badUpload.statusCode).toBe(400);

    // List files/ and outputs/.
    const listRes = await server.app.inject({ method: 'GET', url: `/bots/${bot.id}/files`, headers: DESKTOP });
    expect(listRes.statusCode).toBe(200);
    const listed = listRes.json().files as Array<{ folder: string; name: string; relativePath: string }>;
    expect(listed).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ folder: 'files', name: 'brief.txt', relativePath: 'files/brief.txt' }),
        expect.objectContaining({ folder: 'outputs', name: 'report.md', relativePath: 'outputs/report.md' }),
      ]),
    );

    // Download from both folders.
    const dl1 = await server.app.inject({
      method: 'GET',
      url: `/bots/${bot.id}/files/download?folder=files&name=brief.txt`,
      headers: DESKTOP,
    });
    expect(dl1.statusCode).toBe(200);
    expect(dl1.body).toBe('Client brief contents');

    const dl2 = await server.app.inject({
      method: 'GET',
      url: `/bots/${bot.id}/files/download?folder=outputs&name=report.md`,
      headers: DESKTOP,
    });
    expect(dl2.statusCode).toBe(200);
    expect(dl2.body).toBe('# Final Report\n');

    // Path traversal rejected on download and delete.
    for (const badName of ['../secret.txt', '..\\secret.txt', 'sub/file.txt', '..']) {
      const dlBad = await server.app.inject({
        method: 'GET',
        url: `/bots/${bot.id}/files/download?folder=files&name=${encodeURIComponent(badName)}`,
        headers: DESKTOP,
      });
      expect(dlBad.statusCode, `download ${badName}`).toBe(404);

      const delBad = await server.app.inject({
        method: 'DELETE',
        url: `/bots/${bot.id}/files?folder=files&name=${encodeURIComponent(badName)}`,
        headers: DESKTOP,
      });
      expect(delBad.statusCode, `delete ${badName}`).toBe(404);
    }
    expect(existsSync(outsideSecret)).toBe(true);

    // Delete valid file.
    const delOk = await server.app.inject({
      method: 'DELETE',
      url: `/bots/${bot.id}/files?folder=files&name=brief.txt`,
      headers: DESKTOP,
    });
    expect(delOk.statusCode).toBe(200);
    expect(existsSync(path.join(ws, 'files', 'brief.txt'))).toBe(false);

    await server.app.close();
    store.close();
  });
});

describe('total deletion DELETE /bots/:id (HW-28, D-MB-9)', () => {
  it('refuses primary bot, refuses folders missing or mismatching .botbuddy-bot, and completely wipes valid specialists', async () => {
    const store = tempStore();
    const cancelled: string[] = [];
    const server = tempServer(store, {
      cancel: (runId) => {
        cancelled.push(runId);
      },
    });

    const primaryWs = mkTempDir('botbuddy-del-primary-');
    const primary = store.ensurePrimaryBot(primaryWs);
    ensureBotWorkspace(primary);

    // 1. Refuses primary bot (400).
    const delPrimary = await server.app.inject({
      method: 'DELETE',
      url: `/bots/${primary.id}`,
      headers: DESKTOP,
    });
    expect(delPrimary.statusCode).toBe(400);
    expect(store.getBot(primary.id)).toBeTruthy();
    expect(existsSync(primaryWs)).toBe(true);

    // 2. Refuses folder missing .botbuddy-bot marker (400).
    const unmarkedWs = mkTempDir('botbuddy-del-unmarked-');
    writeFileSync(path.join(unmarkedWs, 'important.txt'), 'keep me', 'utf8');
    const unmarkedBot = store.createBot({
      slug: 'unmarked',
      name: 'Unmarked',
      workspacePath: unmarkedWs,
      model: 'deepseek/deepseek-chat',
    });
    const delUnmarked = await server.app.inject({
      method: 'DELETE',
      url: `/bots/${unmarkedBot.id}`,
      headers: DESKTOP,
    });
    expect(delUnmarked.statusCode).toBe(400);
    expect(store.getBot(unmarkedBot.id)).toBeTruthy();
    expect(existsSync(path.join(unmarkedWs, 'important.txt'))).toBe(true);

    // 3. Refuses folder whose .botbuddy-bot belongs to a different botId (400).
    writeFileSync(path.join(unmarkedWs, BOT_MARKER_FILE), JSON.stringify({ botId: 'bot_someone_else' }), 'utf8');
    const delMismatched = await server.app.inject({
      method: 'DELETE',
      url: `/bots/${unmarkedBot.id}`,
      headers: DESKTOP,
    });
    expect(delMismatched.statusCode).toBe(400);
    expect(store.getBot(unmarkedBot.id)).toBeTruthy();

    // 4. Full valid specialist deletion: cancels active run, wipes all DB tables for this bot, removes workspace folder.
    const specWs = mkTempDir('botbuddy-del-spec-');
    const spec = store.createBot({
      slug: 'disposable',
      name: 'Disposable Specialist',
      workspacePath: specWs,
      model: 'deepseek/deepseek-chat',
    });
    ensureBotWorkspace(spec, { personalityMd: '# Disposable\n', purposeMd: '# Purpose\n' });
    writeFileSync(path.join(specWs, 'outputs', 'artifact.txt'), 'bye', 'utf8');

    const ses = store.createSession(spec.id, 'Delete me');
    store.insertMessage({ sessionId: ses.id, role: 'user', content: 'hello' });
    const task = store.createTask({ botId: spec.id, sessionId: ses.id, title: 'T1', goal: 'G1', origin: 'chat' });
    const activeRun = store.createRun({ sessionId: ses.id, botId: spec.id, taskId: task.id, mode: 'guarded', prompt: 'p' });
    store.insertRunEvent(activeRun.id, 1, 'tool.use', { name: 'Bash', input: {} });
    store.saveRunClassification(activeRun.id, [], 'deepseek/deepseek-chat');
    store.createWait({ taskId: task.id, kind: 'timer', spec: { at: '2099-01-01T00:00:00Z' } });
    store.createApproval({
      taskId: task.id,
      runId: activeRun.id,
      toolName: 'Bash',
      actionClass: 'A4',
      argsRedactedJson: '{}',
      argsHash: 'h',
      riskSummary: 'rm',
      origin: 'chat',
    });
    const routine = store.createRoutine({
      botId: spec.id,
      name: 'Spec routine',
      cron: '0 8 * * *',
      timezone: 'UTC',
      instructions: 'do work',
    });
    store.recordRoutineRun(routine.id, task.id, 'done', 'ok');
    store.remember({ botId: spec.id, kind: 'fact', content: 'spec secret fact' });
    store.upsertSkill({ botId: spec.id, name: 'spec-skill', bodyMd: '# Skill' });
    store.insertPlaybook({ botId: spec.id, name: 'spec-pb', stepsJson: '[]' });
    store.insertRule({ scope: 'bot', botId: spec.id, effect: 'allow', matchJson: '{"tool":"Read"}', label: 'allow read' });

    // Seed an unrelated primary memory row to confirm it survives deletion.
    store.remember({ botId: primary.id, kind: 'fact', content: 'primary stays' });

    const delSpec = await server.app.inject({
      method: 'DELETE',
      url: `/bots/${spec.id}`,
      headers: DESKTOP,
    });
    expect(delSpec.statusCode).toBe(200);
    expect(delSpec.json()).toEqual({ ok: true, deletedId: spec.id });

    // Active run cancelled.
    expect(cancelled).toContain(activeRun.id);

    // Every DB row belonging to spec is gone.
    expect(store.getBot(spec.id)).toBeUndefined();
    expect(store.listSessions(spec.id)).toHaveLength(0);
    expect(store.listMessages(ses.id)).toHaveLength(0);
    expect(store.getRun(activeRun.id)).toBeUndefined();
    expect(store.listRunEvents(activeRun.id)).toHaveLength(0);
    expect(store.getRunClassification(activeRun.id)).toBeUndefined();
    expect(store.listTasks(spec.id)).toHaveLength(0);
    expect(store.listTaskWaits(task.id)).toHaveLength(0);
    expect(store.listTaskApprovals(task.id)).toHaveLength(0);
    expect(store.listRoutines(spec.id)).toHaveLength(0);
    expect(store.listRoutineRuns(routine.id)).toHaveLength(0);
    expect(store.listMemory(spec.id)).toHaveLength(0);
    expect(store.listPlaybooks(spec.id)).toHaveLength(0);

    // Primary bot data intact.
    expect(store.getBot(primary.id)).toBeTruthy();
    expect(store.listMemory(primary.id)).toHaveLength(1);

    // Workspace folder permanently removed from disk.
    expect(existsSync(specWs)).toBe(false);

    await server.app.close();
    store.close();
  });
});

describe('routines, coding, tasks, activity & approvals botId scoping (HW-27)', () => {
  it('supports specialist botId across routines, coding, tasks, activity, and approvals', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const primaryWs = mkTempDir('botbuddy-scope-primary-');
    const specWs = mkTempDir('botbuddy-scope-spec-');
    const projectDir = mkTempDir('botbuddy-scope-proj-');

    const primary = store.ensurePrimaryBot(primaryWs);
    ensureBotWorkspace(primary);
    const spec = store.createBot({
      slug: 'coder',
      name: 'Code Specialist',
      workspacePath: specWs,
      model: 'deepseek/deepseek-chat',
    });
    ensureBotWorkspace(spec);

    // Routines: POST with specialist botId + POST with primary.
    const rSpecRes = await server.app.inject({
      method: 'POST',
      url: '/routines',
      headers: DESKTOP,
      payload: {
        botId: spec.id,
        name: 'Nightly lint',
        cron: '0 22 * * *',
        instructions: 'Run lint checks.',
      },
    });
    expect(rSpecRes.statusCode).toBe(200);
    const rSpec = rSpecRes.json();
    expect(rSpec.bot_id).toBe(spec.id);

    const rPrimaryRes = await server.app.inject({
      method: 'POST',
      url: '/routines',
      headers: DESKTOP,
      payload: {
        name: 'Morning briefing',
        cron: '0 8 * * *',
        instructions: 'Check calendar.',
      },
    });
    expect(rPrimaryRes.statusCode).toBe(200);
    const rPrimary = rPrimaryRes.json();
    expect(rPrimary.bot_id).toBe(primary.id);

    // GET /routines unfiltered returns both with botName attached; ?botId= filters.
    const allRoutines = (await server.app.inject({ method: 'GET', url: '/routines', headers: DESKTOP })).json() as any[];
    expect(allRoutines).toHaveLength(2);
    expect(allRoutines.find((r) => r.id === rSpec.id)?.botName).toBe('Code Specialist');
    expect(allRoutines.find((r) => r.id === rPrimary.id)?.botName).toBe('Buddy');

    const onlySpecRoutines = (
      await server.app.inject({ method: 'GET', url: `/routines?botId=${spec.id}`, headers: DESKTOP })
    ).json() as any[];
    expect(onlySpecRoutines).toHaveLength(1);
    expect(onlySpecRoutines[0].id).toBe(rSpec.id);

    // PATCH /routines/:id reassigns botId and rejects unknown botId (400).
    const badPatch = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${rPrimary.id}`,
      headers: DESKTOP,
      payload: { botId: 'bot_nonexistent' },
    });
    expect(badPatch.statusCode).toBe(400);

    const patchBot = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${rPrimary.id}`,
      headers: DESKTOP,
      payload: { botId: spec.id },
    });
    expect(patchBot.statusCode).toBe(200);
    expect(patchBot.json().bot_id).toBe(spec.id);

    // Wire contract (2026-12-14 owner report): routine `enabled` must be a real JSON
    // boolean on POST/PATCH/GET — SQLite stores 1/0 and Android's org.json
    // optBoolean(1) returns false, which showed every routine "paused" on the phone
    // and made its toggle appear dead.
    expect(typeof rSpec.enabled).toBe('boolean');
    expect(rSpec.enabled).toBe(true);
    const toggleOff = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${rSpec.id}`,
      headers: DESKTOP,
      payload: { enabled: false },
    });
    expect(toggleOff.statusCode).toBe(200);
    expect(toggleOff.json().enabled).toBe(false);
    const afterToggle = (await server.app.inject({ method: 'GET', url: '/routines', headers: DESKTOP })).json() as any[];
    const toggledRow = afterToggle.find((r) => r.id === rSpec.id);
    expect(toggledRow?.enabled).toBe(false);
    expect(typeof toggledRow?.enabled).toBe('boolean');
    const toggleOn = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${rSpec.id}`,
      headers: DESKTOP,
      payload: { enabled: true },
    });
    expect(toggleOn.json().enabled).toBe(true);

    // POST /coding/start with specialist botId creates session/task/run for specialist.
    const codingRes = await server.app.inject({
      method: 'POST',
      url: '/coding/start',
      headers: DESKTOP,
      payload: { botId: spec.id, projectPath: projectDir, prompt: 'Add unit tests' },
    });
    expect(codingRes.statusCode).toBe(200);
    const coding = codingRes.json();
    expect(store.getRun(coding.runId).bot_id).toBe(spec.id);
    expect(store.getTask(coding.taskId).bot_id).toBe(spec.id);
    expect(path.resolve(coding.overlay).startsWith(path.resolve(specWs))).toBe(true);
    await waitFor(() => store.getRun(coding.runId)?.status === 'completed');

    // Seed tasks, run events, and approvals for both bots to test /tasks, /activity, and /approvals.
    const tPrimary = store.createTask({ botId: primary.id, title: 'Primary task', goal: 'G', origin: 'chat' });
    const runPrimary = store.createRun({ sessionId: store.createSession(primary.id, 'P').id, botId: primary.id, taskId: tPrimary.id, mode: 'guarded', prompt: 'p' });
    store.insertRunEvent(runPrimary.id, 1, 'tool.use', { name: 'Read', input: { file_path: 'a.txt' } });
    store.insertRunEvent(coding.runId, 1, 'tool.use', { name: 'Bash', input: { command: 'pnpm test' } });
    store.createApproval({
      taskId: coding.taskId,
      runId: coding.runId,
      toolName: 'Bash',
      actionClass: 'A4',
      argsRedactedJson: '{}',
      argsHash: 'hc',
      riskSummary: 'delete temp',
      origin: 'chat',
    });

    // GET /tasks?botId= filters and attaches botName.
    const specTasks = (
      await server.app.inject({ method: 'GET', url: `/tasks?botId=${spec.id}`, headers: DESKTOP })
    ).json() as any[];
    expect(specTasks.length).toBeGreaterThanOrEqual(1);
    expect(specTasks.every((t) => t.bot_id === spec.id && t.botName === 'Code Specialist')).toBe(true);

    // GET /activity?botId= filters and attaches botName.
    const specActivity = (
      await server.app.inject({ method: 'GET', url: `/activity?botId=${spec.id}`, headers: DESKTOP })
    ).json() as any[];
    expect(specActivity.length).toBeGreaterThanOrEqual(3); // tool event + task + approval
    expect(specActivity.every((a) => a.botId === spec.id && a.botName === 'Code Specialist')).toBe(true);
    expect(specActivity.some((a) => a.title.includes('Primary task'))).toBe(false);

    // GET /approvals attaches botId and botName.
    const approvals = (await server.app.inject({ method: 'GET', url: '/approvals', headers: DESKTOP })).json() as any[];
    expect(approvals[0].botId).toBe(spec.id);
    expect(approvals[0].botName).toBe('Code Specialist');

    await server.app.close();
    store.close();
  });
});

describe('AI Wizard bot-wizard.ts (HW-29)', () => {
  it('supports openai-chat-completions wire for questions and draft proposal', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig(twoWireProviderConfig());
    const calls: Array<{ url: string; headers: Record<string, string>; body: any }> = [];

    const fakeFetch: typeof fetch = (async (input: any, init: any) => {
      const url = String(input);
      const body = JSON.parse(String(init?.body ?? '{}'));
      calls.push({ url, headers: init?.headers ?? {}, body });
      const content =
        calls.length === 1
          ? JSON.stringify({
              questions: [
                'Should I focus on domestic or international trips?',
                'What budget tier do you prefer?',
              ],
            })
          : JSON.stringify({
              name: 'Atlas',
              slug: 'atlas-travel',
              tagline: 'Plans stress-free trips',
              personalityMd: '# Atlas\nCalm and structured.',
              purposeMd: '# Purpose\nBuild itineraries.',
              recommendedDisabledTools: [
                'mcp__rea',
                'mcp__botbuddy-browser__pay_with_saved_card',
                'mcp__stripe__checkout',
                'mcp__nonexistent',
              ],
              mascotBrief: 'Tiny camera and sun hat',
            });
      return new Response(
        JSON.stringify({ choices: [{ message: { content } }] }),
        { status: 200, headers: { 'content-type': 'application/json' } },
      );
    }) as typeof fetch;

    const q = await generateClarifyingQuestions({
      pitch: 'A travel planner bot for weekend getaways',
      model: 'openai-prov/gpt-4o-mini',
      fetchImpl: fakeFetch,
    });
    expect(q.ok).toBe(true);
    if (q.ok) {
      expect(q.model).toBe('openai-prov/gpt-4o-mini');
      expect(q.questions).toHaveLength(2);
    }
    expect(calls[0].url).toBe('https://openai.example.test/v1/chat/completions');
    expect(calls[0].headers.authorization).toBe(`Bearer ${FAKE_KEY_OPENAI}`);

    const d = await generateBotProposal({
      pitch: 'A travel planner bot for weekend getaways',
      model: 'openai-prov/gpt-4o-mini',
      answers: [{ question: 'Budget?', answer: 'Mid-range' }],
      availableServers: ['rea', 'botbuddy-browser', 'botbuddy-gmail'],
      fetchImpl: fakeFetch,
    });
    expect(d.ok).toBe(true);
    if (d.ok) {
      expect(d.proposal.name).toBe('Atlas');
      expect(d.proposal.slug).toBe('atlas-travel');
      // Payment tools and unknown servers are stripped; valid non-payment server survives.
      expect(d.proposal.recommendedDisabledTools).toEqual(['mcp__rea']);
      expect(d.proposal.mascotBrief).toContain('camera');
    }
  });

  it('supports anthropic-messages wire with thinking:disabled and strips payment tools even without availableServers', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig(twoWireProviderConfig());
    const calls: Array<{ url: string; headers: Record<string, string>; body: any }> = [];

    const fakeFetch: typeof fetch = (async (input: any, init: any) => {
      const url = String(input);
      const body = JSON.parse(String(init?.body ?? '{}'));
      calls.push({ url, headers: init?.headers ?? {}, body });
      const text =
        calls.length === 1
          ? JSON.stringify({ questions: ['Which workout style do you follow?'] })
          : JSON.stringify({
              name: 'Coach Bolt',
              slug: 'primary', // reserved slug -> slugifyBotName protects it
              tagline: 'Daily training coach',
              personalityMd: '# Coach Bolt\nEncouraging and direct.',
              purposeMd: '# Purpose\nTrack workouts.',
              recommendedDisabledTools: [
                'mcp__botbuddy-browser__pay_with_saved_card',
                'mcp__payments__submit_payment',
                'mcp__shop__purchase',
                'mcp__rea',
              ],
              mascotBrief: 'Whistle and sweatband',
            });
      return new Response(
        JSON.stringify({ content: [{ type: 'text', text }] }),
        { status: 200, headers: { 'content-type': 'application/json' } },
      );
    }) as typeof fetch;

    const q = await generateClarifyingQuestions({
      pitch: 'Personal fitness coach',
      model: 'anthropic-prov/claude-3-5-sonnet',
      fetchImpl: fakeFetch,
    });
    expect(q.ok).toBe(true);
    expect(calls[0].url).toBe('https://anthropic.example.test/v1/messages');
    expect(calls[0].headers['x-api-key']).toBe(FAKE_KEY_ANTHROPIC);
    expect(calls[0].headers['anthropic-version']).toBe(ANTHROPIC_VERSION);
    expect(calls[0].body.thinking).toEqual({ type: 'disabled' });

    const d = await generateBotProposal({
      pitch: 'Personal fitness coach',
      model: 'anthropic-prov/claude-3-5-sonnet',
      fetchImpl: fakeFetch,
    });
    expect(d.ok).toBe(true);
    if (d.ok) {
      expect(d.proposal.slug).toBe('primary-specialist');
      expect(d.proposal.recommendedDisabledTools).toEqual(['mcp__rea']);
    }
    expect(calls[1].body.thinking).toEqual({ type: 'disabled' });
  });

  it('handles validation errors, missing provider config, retries on 500/529, and invalid JSON replies', async () => {
    // Empty pitch fails before provider lookup.
    expect(await generateClarifyingQuestions({ pitch: '   ' })).toEqual({ ok: false, error: 'pitch is required' });
    expect(await generateBotProposal({ pitch: '' })).toEqual({ ok: false, error: 'pitch is required' });

    // Missing provider config returns clean error.
    process.env.BOTBUDDY_ZCODE_DIR = mkTempDir('botbuddy-empty-zcode-');
    expect(await generateClarifyingQuestions({ pitch: 'Travel bot' })).toEqual({
      ok: false,
      error: 'no supported model provider configured',
    });

    // Non-retryable 400 -> 1 attempt only.
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig(twoWireProviderConfig());
    let attempts = 0;
    const fail400 = (async () => {
      attempts += 1;
      return new Response('bad request', { status: 400 });
    }) as typeof fetch;
    const res400 = await generateClarifyingQuestions({ pitch: 'Travel bot', fetchImpl: fail400 });
    expect(res400).toEqual({ ok: false, error: 'model provider returned HTTP 400' });
    expect(attempts).toBe(1);

    // Retryable 529 -> retries once (2 attempts) and recovers.
    attempts = 0;
    const retry529 = (async () => {
      attempts += 1;
      if (attempts === 1) return new Response('overloaded', { status: 529 });
      return new Response(
        JSON.stringify({ choices: [{ message: { content: JSON.stringify({ questions: ['Q1?'] }) } }] }),
        { status: 200 },
      );
    }) as typeof fetch;
    const res529 = await generateClarifyingQuestions({ pitch: 'Travel bot', fetchImpl: retry529 });
    expect(res529.ok).toBe(true);
    expect(attempts).toBe(2);

    // Invalid JSON on draft -> clean parse error.
    const badJson = (async () =>
      new Response(JSON.stringify({ choices: [{ message: { content: 'not json at all' } }] }), { status: 200 })) as typeof fetch;
    const resBad = await generateBotProposal({ pitch: 'Travel bot', fetchImpl: badJson });
    expect(resBad).toEqual({ ok: false, error: 'model returned invalid JSON for bot proposal' });
  });

  it('POST /bots/wizard/draft returns flat contract fields at top level alongside additive proposal and model', async () => {
    process.env.BOTBUDDY_ZCODE_DIR = writeProviderConfig(twoWireProviderConfig());
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(
          JSON.stringify({
            choices: [
              {
                message: {
                  content: JSON.stringify({
                    name: 'Voyager',
                    slug: 'voyager',
                    tagline: 'Weekend trip architect',
                    personalityMd: '# Voyager\nUpbeat and practical.',
                    purposeMd: '# Purpose\nBuild weekend itineraries.',
                    recommendedDisabledTools: [],
                    mascotBrief: 'Compass and tiny suitcase',
                  }),
                },
              },
            ],
          }),
          { status: 200, headers: { 'content-type': 'application/json' } },
        ),
      ),
    );

    const store = tempStore();
    const server = tempServer(store);
    try {
      const res = await server.app.inject({
        method: 'POST',
        url: '/bots/wizard/draft',
        headers: DESKTOP,
        payload: {
          pitch: 'Weekend travel planner',
          model: 'openai-prov/gpt-4o-mini',
        },
      });
      expect(res.statusCode).toBe(200);
      const body = res.json();
      // Flat top-level contract keys (docs/MULTI_BOT_PLAN.md §4).
      expect(body.name).toBe('Voyager');
      expect(body.slug).toBe('voyager');
      expect(body.tagline).toBe('Weekend trip architect');
      expect(body.personalityMd).toContain('Upbeat and practical.');
      expect(body.purposeMd).toContain('Build weekend itineraries.');
      expect(Array.isArray(body.recommendedDisabledTools)).toBe(true);
      expect(body.mascotBrief).toBe('Compass and tiny suitcase');
      // Additive nested proposal & model preserved for nested callers.
      expect(body.proposal).toEqual({
        name: body.name,
        slug: body.slug,
        tagline: body.tagline,
        personalityMd: body.personalityMd,
        purposeMd: body.purposeMd,
        recommendedDisabledTools: body.recommendedDisabledTools,
        mascotBrief: body.mascotBrief,
      });
      expect(body.model).toBe('openai-prov/gpt-4o-mini');
    } finally {
      await server.app.close();
      store.close();
    }
  });
});

describe('ArtCraft Mascot mascot-gen.ts (HW-29, D-MB-8)', () => {
  it('stages base.png, passes NON_PHOTOCRAFT_DISALLOWED, validates PNG, cleans staging, and commits to avatar.png', async () => {
    const stagingRoot = mkTempDir('botbuddy-mascot-stage-');
    const botWorkspace = mkTempDir('botbuddy-mascot-bot-');
    const basePng = readFileSync(resolveBaseMascotPath());
    let seenCwd = '';
    let seenDisallowed: string[] | undefined;
    let seenPrompt = '';
    let baseExistedDuringRun = false;

    const result = await generateCustomMascot({
      runner: {
        run: async (opts) => {
          seenCwd = opts.cwd;
          seenDisallowed = opts.disallowedTools;
          seenPrompt = opts.prompt;
          baseExistedDuringRun = isValidPngFile(path.join(opts.cwd, 'base.png'));
          // Simulate PhotoCraft exporting a valid PNG to stageOutput.
          writeFileSync(path.join(opts.cwd, 'avatar.png'), basePng);
          return { exitCode: 0, timedOut: false, stderrTail: '', response: 'Added camera and sun hat' };
        },
      },
      name: 'Atlas',
      tagline: 'Travel planner',
      personalityMd: '# Atlas\nPlayful explorer.',
      purposeMd: '# Purpose\nPlan trips.',
      mascotBrief: 'Tiny camera and sun hat',
      tweak: 'Make the hat brighter coral',
      stagingRoot,
    });

    expect(baseExistedDuringRun).toBe(true);
    expect(seenDisallowed).toEqual(NON_PHOTOCRAFT_DISALLOWED);
    expect(seenDisallowed).toEqual(
      expect.arrayContaining(['ApplyPatch', 'MultiEdit', 'Agent', 'Task', 'NotebookEdit']),
    );
    expect(seenDisallowed).not.toContain('mcp__photocraft');
    expect(seenPrompt).toContain('Atlas');
    expect(seenPrompt).toContain('Make the hat brighter coral');
    expect(existsSync(seenCwd)).toBe(false); // staging dir cleaned up

    expect(result.ok).toBe(true);
    if (!result.ok) throw new Error('expected ok');
    try {
      expect(isValidPngFile(result.previewPath)).toBe(true);

      const committed = commitMascotPreview(result.jobId, botWorkspace);
      expect(committed).toBe(path.join(botWorkspace, 'avatar.png'));
      expect(isValidPngFile(committed!)).toBe(true);
      expect(existsSync(result.previewPath)).toBe(false); // preview removed after commit
    } finally {
      rmSync(result.previewPath, { force: true });
    }
  });

  it('returns { ok: false, error } on missing output, corrupt PNG, timeout, runner throw, or missing base template', async () => {
    const stagingRoot = mkTempDir('botbuddy-mascot-fail-');
    let stageDir = '';

    // 1. Runner produces no avatar.png.
    const missing = await generateCustomMascot({
      runner: {
        run: async (opts) => {
          stageDir = opts.cwd;
          return { exitCode: 0, timedOut: false, stderrTail: 'photocraft exited without export' };
        },
      },
      name: 'NoOut',
      personalityMd: '# p',
      purposeMd: '# u',
      stagingRoot,
    });
    expect(missing.ok).toBe(false);
    if (!missing.ok) expect(missing.error).toContain('photocraft exited without export');
    expect(existsSync(stageDir)).toBe(false);

    // 2. Runner writes corrupt non-PNG bytes.
    const corrupt = await generateCustomMascot({
      runner: {
        run: async (opts) => {
          stageDir = opts.cwd;
          writeFileSync(path.join(opts.cwd, 'avatar.png'), 'not a png at all'.repeat(10), 'utf8');
          return { exitCode: 0, timedOut: false, stderrTail: '' };
        },
      },
      name: 'Corrupt',
      personalityMd: '# p',
      purposeMd: '# u',
      stagingRoot,
    });
    expect(corrupt.ok).toBe(false);
    if (!corrupt.ok) expect(corrupt.error).toContain('did not produce a valid avatar.png');
    expect(existsSync(stageDir)).toBe(false);

    // 3. Timed out run.
    const timedOut = await generateCustomMascot({
      runner: {
        run: async () => ({ exitCode: null, timedOut: true, stderrTail: '' }),
      },
      name: 'Slow',
      personalityMd: '# p',
      purposeMd: '# u',
      stagingRoot,
    });
    expect(timedOut.ok).toBe(false);
    if (!timedOut.ok) expect(timedOut.error.toLowerCase()).toContain('timed out');

    // 4. Runner throws.
    const threw = await generateCustomMascot({
      runner: {
        run: async (opts) => {
          stageDir = opts.cwd;
          throw new Error('spawn ENOENT');
        },
      },
      name: 'Boom',
      personalityMd: '# p',
      purposeMd: '# u',
      stagingRoot,
    });
    expect(threw).toEqual({ ok: false, error: 'spawn ENOENT' });
    expect(existsSync(stageDir)).toBe(false);

    // 5. Missing base template image.
    const noBase = await generateCustomMascot({
      runner: {
        run: async () => ({ exitCode: 0, timedOut: false, stderrTail: '' }),
      },
      name: 'NoBase',
      personalityMd: '# p',
      purposeMd: '# u',
      baseImagePath: path.join(stagingRoot, 'does-not-exist.png'),
      stagingRoot,
    });
    expect(noBase.ok).toBe(false);
    if (!noBase.ok) expect(noBase.error).toContain('base Bot Buddy mascot template');
  });
});

describe('rules API (D-AP-11)', () => {
  it('GET/POST/DELETE validates, persists, audits and lists bot names', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({
      slug: 'rules-bot',
      name: 'Rules Bot',
      workspacePath: mkTempDir('botbuddy-rules-ws-'),
    });

    const initial = await server.app.inject({ method: 'GET', url: '/rules', headers: DESKTOP });
    expect(initial.statusCode).toBe(200);
    expect(initial.json()).toEqual([]);

    // POST global allow rule with an explicit label.
    const createdRes = await server.app.inject({
      method: 'POST',
      url: '/rules',
      headers: DESKTOP,
      payload: { scope: 'global', effect: 'allow', match: { tool: 'Bash' }, label: 'Allow Bash' },
    });
    expect(createdRes.statusCode).toBe(200);
    const created = createdRes.json();
    expect(created).toMatchObject({
      scope: 'global',
      botId: null,
      botName: null,
      effect: 'allow',
      match: { tool: 'Bash' },
      label: 'Allow Bash',
      source: 'user',
      expiresAt: null,
    });
    expect(typeof created.id).toBe('string');
    expect(typeof created.createdAt).toBe('string');

    const addAudit = store.listAudit(10).find((row) => row.resultSummary === 'rule added: Allow Bash');
    expect(addAudit?.actor).toBe('owner');

    // POST bot ask-first rule with default label derived from match/effect.
    const botRuleRes = await server.app.inject({
      method: 'POST',
      url: '/rules',
      headers: DESKTOP,
      payload: {
        scope: 'bot',
        botId: bot.id,
        effect: 'ask',
        match: { pathPrefix: 'C:\Users\owner\notes', amountMax: 5 },
      },
    });
    expect(botRuleRes.statusCode).toBe(200);
    const botRule = botRuleRes.json();
    expect(botRule.botId).toBe(bot.id);
    expect(botRule.botName).toBe('Rules Bot');
    expect(botRule.label).toBe('Ask first: pathPrefix C:\Users\owner\notes');

    // GET /rules returns both with parsed match objects.
    const listRes = await server.app.inject({ method: 'GET', url: '/rules', headers: DESKTOP });
    expect(listRes.statusCode).toBe(200);
    const list = listRes.json() as any[];
    expect(list).toHaveLength(2);
    const listedBotRule = list.find((row) => row.id === botRule.id);
    expect(listedBotRule.match).toEqual({ pathPrefix: 'C:\Users\owner\notes', amountMax: 5 });
    expect(listedBotRule.botName).toBe('Rules Bot');
    expect(list.find((row) => row.id === created.id).match).toEqual({ tool: 'Bash' });

    // Validation rejects before writing (zero partial writes).
    const invalidBody: Array<Record<string, unknown>> = [
      { scope: 'task', effect: 'allow', match: { tool: 'Bash' } },
      { scope: 'global', effect: 'deny', match: { tool: 'Bash' } },
      { scope: 'global', effect: 'allow', match: {} },
      { scope: 'global', effect: 'allow', match: 'Bash' },
      { scope: 'global', effect: 'allow', match: { unknownKey: 'x' } },
      { scope: 'global', effect: 'allow', match: { amountMax: '5' } },
      { scope: 'global', effect: 'allow', match: { tool: '' } },
      { scope: 'global', effect: 'allow', match: { tool: 'Bash' }, label: 42 },
      { scope: 'global', effect: 'allow', match: { commandPattern: '(' } },
    ];
    for (const payload of invalidBody) {
      const res = await server.app.inject({ method: 'POST', url: '/rules', headers: DESKTOP, payload });
      expect(res.statusCode, JSON.stringify(payload)).toBe(400);
    }
    const badPattern = await server.app.inject({
      method: 'POST',
      url: '/rules',
      headers: DESKTOP,
      payload: { scope: 'global', effect: 'allow', match: { commandPattern: '(' } },
    });
    expect(badPattern.statusCode).toBe(400);
    expect(badPattern.json().error).toBe('invalid commandPattern');
    const missingBot = await server.app.inject({
      method: 'POST',
      url: '/rules',
      headers: DESKTOP,
      payload: { scope: 'bot', effect: 'allow', match: { tool: 'Bash' } },
    });
    expect(missingBot.statusCode).toBe(400);
    const unknownBot = await server.app.inject({
      method: 'POST',
      url: '/rules',
      headers: DESKTOP,
      payload: { scope: 'bot', botId: 'bot_missing', effect: 'allow', match: { tool: 'Bash' } },
    });
    expect(unknownBot.statusCode).toBe(404);
    const afterRejected = await server.app.inject({ method: 'GET', url: '/rules', headers: DESKTOP });
    expect(afterRejected.json()).toHaveLength(2);

    // DELETE unknown -> 404; known -> { ok: true }, row removed, audit appended.
    const missingDelete = await server.app.inject({ method: 'DELETE', url: '/rules/rule_missing', headers: DESKTOP });
    expect(missingDelete.statusCode).toBe(404);
    const delRes = await server.app.inject({ method: 'DELETE', url: `/rules/${created.id}`, headers: DESKTOP });
    expect(delRes.statusCode).toBe(200);
    expect(delRes.json()).toEqual({ ok: true });
    const delAudit = store.listAudit(10).find((row) => row.resultSummary === 'rule deleted: Allow Bash');
    expect(delAudit?.actor).toBe('owner');
    const finalList = await server.app.inject({ method: 'GET', url: '/rules', headers: DESKTOP });
    expect((finalList.json() as any[]).map((row) => row.id)).toEqual([botRule.id]);

    await server.app.close();
    store.close();
  });
});
