import { EventEmitter } from 'node:events';
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer, screenshotRunsFromEvents } from '../src/server.js';
import { Store } from '../src/store.js';
import { screenshotsDir } from '../src/paths.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

function tempStore(): Store {
  return new Store(':memory:');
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

const DESKTOP = { authorization: 'Bearer desktop-token' };

/**
 * Sprint-13 fix round 2: F-18 (every activity row carries a one-line human `summary`)
 * and F-44 (screenshot rows are tagged with the run that took them).
 */
describe('F-18/F-44 activity feed', () => {
  let store: Store;
  let server: HostServer;
  let shotFile: string;

  beforeEach(() => {
    store = tempStore();
    server = tempServer(store);
    mkdirSync(screenshotsDir, { recursive: true });
    shotFile = path.join(screenshotsDir, 'test-f44-tag.png');
    writeFileSync(shotFile, 'png');
  });

  afterEach(() => {
    rmSync(shotFile, { force: true });
  });

  it('F-18: every row carries a one-line human summary', async () => {
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'feed test');
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p' });
    store.insertRunEvent(run.id, 1, 'tool.use', {
      name: 'mcp__botbuddy-browser__read_page',
      input: { url: 'https://www2.hm.com/browse' },
    });
    store.insertRunEvent(run.id, 2, 'tool.result', {
      name: 'mcp__botbuddy-browser__read_page',
      ok: true,
      summary: 'Found 3 products on the page',
    });

    const rows = await server.app.inject({ method: 'GET', url: '/activity', headers: DESKTOP });
    expect(rows.statusCode).toBe(200);
    const items = rows.json() as Array<{ kind: string; summary?: string; tool?: string }>;

    const toolRow = items.find((row) => row.kind === 'tool');
    expect(toolRow?.summary).toBe('Read the page · www2.hm.com');
    const resultRow = items.find((row) => row.kind === 'result');
    expect(resultRow?.summary).toBe('Found 3 products on the page');
    // Every row the feed returns speaks — no blank summaries (F-18 host part).
    for (const row of items) {
      expect(typeof row.summary).toBe('string');
      expect(row.summary!.length).toBeGreaterThan(0);
      expect(row.summary).not.toMatch(/^\s*[[{]/); // never a JSON wall
    }
  });

  it('F-18: a JSON result summary degrades to the verb phrase, not the blob', async () => {
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'feed test 2');
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p' });
    store.insertRunEvent(run.id, 1, 'tool.result', {
      name: 'mcp__botbuddy-browser__read_page',
      ok: true,
      summary: '{"items":[1,2,3]}',
    });
    const rows = await server.app.inject({ method: 'GET', url: '/activity', headers: DESKTOP });
    const resultRow = (rows.json() as Array<{ kind: string; summary?: string }>).find((r) => r.kind === 'result');
    expect(resultRow?.summary).toBe('Read the page — done');
  });

  it('F-44: a screenshot row is tagged with the run whose events reference it', async () => {
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'shot test');
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p' });
    store.insertRunEvent(run.id, 1, 'tool.result', {
      name: 'screenshot',
      ok: true,
      summary: `Screenshot of example.com (saved to ${screenshotsDir}\\test-f44-tag.png)`,
    });

    const rows = await server.app.inject({ method: 'GET', url: '/activity', headers: DESKTOP });
    const shot = (rows.json() as Array<{ kind: string; file?: string; runId?: string }>).find(
      (row) => row.kind === 'screenshot' && row.file === 'test-f44-tag.png',
    );
    expect(shot).toBeDefined();
    expect(shot?.runId).toBe(run.id);
  });

  it('F-44: the lookup maps a file to its first referencing run only', () => {
    const map = screenshotRunsFromEvents([
      { type: 'tool.result', run_id: 'run_a', payload_json: '{"summary":"saved to C:\\\\x\\\\screenshots\\\\a.png"}' },
      { type: 'tool.use', run_id: 'run_b', payload_json: '{"input":{"file_path":"C:\\\\x\\\\screenshots\\\\a.png"}}' },
    ]);
    expect(map.get('a.png')).toBe('run_a');
  });
});
