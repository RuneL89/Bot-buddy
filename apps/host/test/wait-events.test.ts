import { mkdtempSync, rmSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { afterEach, describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

// Waiting task events carry the wait kind so Android can alert only for owner-action
// waits (owner), leaving timers, email/page/file waits, and vault captures quiet.

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-wait-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

const DESKTOP = { authorization: 'Bearer desktop-token' };
const cleanup: Array<() => void> = [];

afterEach(() => {
  while (cleanup.length) cleanup.pop()!();
});

function harness(): { store: Store; server: HostServer; events: Array<{ event: string; data: any }> } {
  const store = tempStore();
  cleanup.push(() => store.close());
  const workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ws-'));
  cleanup.push(() => rmSync(workspace, { recursive: true, force: true }));
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
  const server = new HostServer({
    store,
    runner: { cancel: () => undefined, cancelAll: () => undefined } as unknown as ZcodeRunner,
    policy,
    approvals,
    google: {} as unknown as GoogleConnector,
    vault: {} as unknown as Vault,
    token: 'desktop-token',
  });
  cleanup.push(() => server.app.close());
  const events: Array<{ event: string; data: any }> = [];
  (server as any).broadcast = (event: string, data: any) => {
    events.push({ event, data });
  };
  store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: workspace });
  return { store, server, events };
}

async function seedRun(store: Store): Promise<{ runId: string; botId: string }> {
  const bot = store.listBots()[0];
  const session = store.createSession(bot.id, 'wait-event test');
  const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p' });
  return { runId: run.id, botId: bot.id };
}

describe('waiting task.updated events', () => {
  it('tags owner waits', async () => {
    const { store, server, events } = harness();
    const { runId, botId } = await seedRun(store);
    const res = await server.app.inject({
      method: 'POST',
      url: '/internal/waits',
      headers: DESKTOP,
      payload: { kind: 'owner', spec: { reason: '2FA' }, reason: '2FA', runId, botId },
    });
    expect(res.statusCode, res.payload).toBe(200);
    const waiting = events.find((entry) => entry.event === 'task.updated' && entry.data.status === 'waiting');
    expect(waiting?.data.waitKind).toBe('owner');
  });

  it('tags automatic waits with their kind', async () => {
    const { store, server, events } = harness();
    const { runId, botId } = await seedRun(store);
    const res = await server.app.inject({
      method: 'POST',
      url: '/internal/waits',
      headers: DESKTOP,
      payload: { kind: 'timer', spec: { at: new Date().toISOString() }, reason: 'later', runId, botId },
    });
    expect(res.statusCode, res.payload).toBe(200);
    const waiting = events.find((entry) => entry.event === 'task.updated' && entry.data.status === 'waiting');
    expect(waiting?.data.waitKind).toBe('timer');
  });
});
