import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { describe, expect, it } from 'vitest';
import { ApprovalManager, FINALIZE_ORIGINS } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { RunnerResult, ZcodeRunner } from '../src/runner.js';

/**
 * Run/task lifecycle finalization (found live 2026-12-16 → fixed 2026-12-19):
 * - phone-origin tasks must finalize with their run (the Partioaitta vault capture sat
 *   'running' for days after its fulfilled resume run completed);
 * - elevated chat/queued sends must flip their task to running so the finalize can close
 *   it (every Full Access send used to leave a 'created' ghost in the Tasks list);
 * - a cancelled run gets exactly ONE run.finished — the interrupter broadcasts it
 *   synchronously; executeRun's late resume must not re-broadcast it after the follow-up
 *   run's run.started (clients then clear the new run's live state — the recorded v1.7.3
 *   known issue).
 */

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-finalize-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

function mapVault(): Vault {
  const map = new Map<string, string>();
  return {
    put: (id: string, value: string) => {
      map.set(id, value);
      return id;
    },
    get: (id: string) => map.get(id),
    delete: (id: string) => map.delete(id),
    has: (id: string) => map.has(id),
  } as unknown as Vault;
}

interface Harness {
  store: Store;
  server: HostServer;
  sse: Array<{ event: string; data: any }>;
}

function harness(runner: ZcodeRunner, store?: Store): Harness {
  const s = store ?? tempStore();
  const policy = new PolicyEngine(s);
  const approvals = new ApprovalManager(s, policy, new EventEmitter());
  const server = new HostServer({
    store: s,
    runner,
    policy,
    approvals,
    google: {} as unknown as GoogleConnector,
    vault: mapVault(),
    token: 'desktop-token',
  });
  const sse: Array<{ event: string; data: any }> = [];
  (server as any).broadcast = (event: string, data: any) => {
    sse.push({ event, data });
  };
  return { store: s, server, sse };
}

const DESKTOP = { authorization: 'Bearer desktop-token' };

/** First call waits on the gate (run A mid-flight); later calls complete immediately. */
function gatedRunner(): ZcodeRunner & { release: () => void } {
  let releaseRun: () => void = () => undefined;
  let gate: Promise<void> = new Promise((resolve) => {
    releaseRun = resolve;
  });
  return {
    release: releaseRun,
    cancel: () => undefined,
    cancelAll: () => undefined,
    isRunning: () => false,
    run: async (): Promise<RunnerResult> => {
      const wait = gate;
      gate = Promise.resolve();
      await wait;
      return { sessionId: 'zs_test', response: 'done', exitCode: 0, timedOut: false, stderrTail: '' };
    },
  } as unknown as ZcodeRunner & { release: () => void };
}

const settle = (ms = 25) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForRunEnd(store: Store, runId: string): Promise<void> {
  for (let attempt = 0; attempt < 200; attempt += 1) {
    const run = store.getRun(runId);
    if (run && run.status !== 'running') return;
    await settle();
  }
  throw new Error('run never finished');
}

function tempBot(store: Store): { botId: string; workspace: string } {
  const workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-finalize-ws-'));
  const bot = store.createBot({ slug: `bot-${Math.random().toString(36).slice(2, 8)}`, name: 'Buddy', workspacePath: workspace });
  return { botId: bot.id, workspace };
}

describe('FINALIZE_ORIGINS', () => {
  it('admits every task origin a run can carry, including phone', () => {
    for (const origin of ['chat', 'phone', 'routine', 'trigger', 'background']) {
      expect(FINALIZE_ORIGINS.has(origin), origin).toBe(true);
    }
    for (const origin of ['background', 'routine', 'trigger']) {
      expect(FINALIZE_ORIGINS.has(origin), origin).toBe(true); // BACKGROUND_ORIGINS folded in
    }
  });
});

describe('phone-origin task finalization', () => {
  it('finalizes a phone-origin vault-capture task when its fulfilled resume run ends', async () => {
    const runner = gatedRunner();
    const store = tempStore();
    const h = harness(runner, store);
    const { botId } = tempBot(store);

    // Phone-origin send (the X-BB-Device header is what the paired phone carries).
    const sent = await h.server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: { ...DESKTOP, 'x-bb-device': 'dev_test' },
      payload: { botId, text: 'Order the Kuksa' },
    });
    expect(sent.statusCode).toBe(200);
    const runId = sent.json().runId;
    expect(store.getRun(runId).origin).toBe('phone');

    // The agent hits a vault gap mid-run: the request route creates the phone-origin task.
    const created = await h.server.app.inject({
      method: 'POST',
      url: '/internal/vault/request',
      headers: DESKTOP,
      payload: { kind: 'personal', site: 'partioaitta.fi', title: 'Contact for checkout', fields: ['email', 'phone'], runId },
    });
    expect(created.statusCode, created.payload).toBe(200);
    const taskId = created.json().taskId;
    expect(store.getTask(taskId).origin).toBe('phone');
    expect(store.getTask(taskId).status).toBe('waiting');

    runner.release();
    await waitForRunEnd(store, runId);
    // Run 1 ended with the wait pending — the task stays parked (ruling 2 shape).
    expect(store.getTask(taskId).status).toBe('waiting');

    // The owner answers from the phone: auto-save + resume; the resume run finalizes.
    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.json().requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { email: 'owner@example.com', phone: '+358 40 1234567' } },
    });
    expect(done.statusCode, done.payload).toBe(200);

    const runs = store.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at').all(taskId) as any[];
    await waitForRunEnd(store, runs.at(-1).id);
    expect(store.getTask(taskId).status).toBe('done');
    expect(store.getWait(created.json().requestId).status).toBe('fired');

    await h.server.app.close();
    store.close();
  });
});

describe('elevated chat task lifecycle', () => {
  it('marks the task running when its run starts and done when the run ends', async () => {
    const runner = gatedRunner();
    const store = tempStore();
    const h = harness(runner, store);
    const { botId } = tempBot(store);

    const sent = await h.server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId, text: 'Do the thing', elevated: true },
    });
    expect(sent.statusCode).toBe(200);
    const { taskId, runId } = sent.json();
    expect(taskId).toBeTruthy();
    // Mid-run: the task is genuinely running (before the fix it stayed 'created' forever).
    await settle();
    expect(store.getTask(taskId).status).toBe('running');
    expect(h.sse.some((entry) => entry.event === 'task.updated' && entry.data.taskId === taskId && entry.data.status === 'running')).toBe(true);

    runner.release();
    await waitForRunEnd(store, runId);
    expect(store.getTask(taskId).status).toBe('done');
    expect(store.getTask(taskId).autonomy).toBe('auto_review'); // HW-6 demotion unchanged

    await h.server.app.close();
    store.close();
  });
});

describe('cancelled run broadcasts exactly once', () => {
  it('interrupt broadcast precedes the follow-up run.started and never repeats', async () => {
    const runner = gatedRunner();
    const store = tempStore();
    const h = harness(runner, store);
    const { botId } = tempBot(store);

    const first = await h.server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId, text: 'original instruction' },
    });
    const runA = first.json().runId;
    await settle(); // executeRun(A) is parked inside the fake runner

    // Owner interrupts: the route broadcasts run.finished(A) synchronously and starts run B.
    const second = await h.server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { botId, text: 'redirect', interrupt: true },
    });
    const runB = second.json().runId;
    const startedBIndex = h.sse.findIndex((entry) => entry.event === 'run.started' && entry.data.runId === runB);
    expect(startedBIndex).toBeGreaterThan(-1);

    // Let B finish first, THEN release A: the late resume is exactly the race window.
    await waitForRunEnd(store, runB);
    runner.release();
    await waitForRunEnd(store, runA);

    const finishedA = h.sse
      .map((entry, index) => ({ entry, index }))
      .filter(({ entry }) => entry.event === 'run.finished' && entry.data.runId === runA);
    expect(finishedA).toHaveLength(1); // the interrupter's — no late duplicate
    expect(finishedA[0].entry.data.status).toBe('cancelled');
    expect(finishedA[0].index).toBeLessThan(startedBIndex);
    expect(store.getRun(runA).status).toBe('cancelled');
    expect(store.getRun(runB).status).toBe('completed');

    await h.server.app.close();
    store.close();
  });
});
