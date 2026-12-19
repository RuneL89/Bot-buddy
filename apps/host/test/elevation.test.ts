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
import type { RunnerResult, ZcodeRunner } from '../src/runner.js';

/**
 * HW-6 (sprint 10): POST /chat { elevated: true } grants per-task elevation for THAT
 * run only. The mechanism is the desktop's existing one (task.autonomy='elevated' →
 * policy allows A3 + eligible A4; payments/deny/blocked still hold), so these tests pin
 * the /chat wiring: task creation, audit trail, run scoping and the expiry.
 */

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-elev-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

function fakeRunner(hold?: Promise<void>): ZcodeRunner {
  // A successful "CLI run": enough for executeRun's happy path. `hold` lets a test pin
  // the moment before run-end (the demotion point) deterministically.
  return {
    run: async (): Promise<RunnerResult> => {
      if (hold) await hold;
      return { sessionId: 'zs_test', response: 'done', exitCode: 0, timedOut: false, stderrTail: '' };
    },
    cancel: () => undefined,
    cancelAll: () => undefined,
    isRunning: () => false,
  } as unknown as ZcodeRunner;
}

function tempServer(store: Store, runner: ZcodeRunner): HostServer {
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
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

const DESKTOP = { authorization: 'Bearer desktop-token' };

const cleanup: Array<() => void> = [];

afterEach(() => {
  while (cleanup.length) cleanup.pop()!();
});

async function waitForRunEnd(store: Store, runId: string): Promise<void> {
  // executeRun is void-fired; the fake runner settles in microtasks but the store writes
  // happen across awaits — poll briefly instead of guessing a sleep.
  for (let attempt = 0; attempt < 200; attempt += 1) {
    const run = store.getRun(runId);
    if (run && run.status !== 'running') return;
    await new Promise((resolve) => setTimeout(resolve, 25));
  }
  throw new Error('run never finished');
}

describe('HW-6 elevated chat', () => {
  it('creates an elevated task scoped to the run, audited, and demotes it at run end', async () => {
    // Gated runner: the run stays open until the test releases it, so the mid-run
    // assertions cannot race the run-end demotion (a fake CLI finishes in microtasks).
    let releaseRun: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      releaseRun = resolve;
    });
    const store = tempStore();
    cleanup.push(() => store.close());
    const workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ws-'));
    cleanup.push(() => rmSync(workspace, { recursive: true, force: true }));
    const server = tempServer(store, fakeRunner(gate));
    cleanup.push(() => server.app.close());
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: workspace });

    const sent = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { text: 'send an email for me', elevated: true },
    });
    expect(sent.statusCode).toBe(200);
    const { runId, taskId } = sent.json();
    expect(taskId).toBeTruthy();

    const task = store.getTask(taskId);
    expect(task.autonomy).toBe('elevated');
    expect(task.origin).toBe('chat');
    expect(store.getRun(runId).task_id).toBe(taskId);

    // Elevation is an audited owner decision, and its expiry too.
    const audit = store.listAudit(50);
    expect(audit.some((row: any) => row.decision === 'allow' && String(row.resultSummary).includes('task elevation granted'))).toBe(true);

    releaseRun();
    await waitForRunEnd(store, runId);
    expect(store.getTask(taskId).autonomy).toBe('auto_review');
    expect(store.listAudit(50).some((row: any) => String(row.resultSummary).includes('elevation expired'))).toBe(true);
    void bot;
  });

  it('carries elevation through a queued send and demotes it when the drained run ends', async () => {
    let releaseFirst: () => void = () => undefined;
    let releaseSecond: () => void = () => undefined;
    const firstGate = new Promise<void>((resolve) => {
      releaseFirst = resolve;
    });
    const secondGate = new Promise<void>((resolve) => {
      releaseSecond = resolve;
    });
    let runCount = 0;
    const runner = {
      run: async (): Promise<RunnerResult> => {
        runCount += 1;
        if (runCount === 1) await firstGate;
        else await secondGate;
        return { sessionId: 'zs_test', response: 'done', exitCode: 0, timedOut: false, stderrTail: '' };
      },
      cancel: () => undefined,
      cancelAll: () => undefined,
      isRunning: () => true,
    } as unknown as ZcodeRunner;
    const store = tempStore();
    cleanup.push(() => store.close());
    const workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ws-'));
    cleanup.push(() => rmSync(workspace, { recursive: true, force: true }));
    const server = tempServer(store, runner);
    cleanup.push(() => server.app.close());
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: workspace });

    const first = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { text: 'first run' },
    });
    expect(first.statusCode).toBe(200);
    const firstRunId = first.json().runId;
    const firstSessionId = store.getRun(firstRunId).session_id;

    const second = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { sessionId: firstSessionId, text: 'queued with full access', elevated: true },
    });
    expect(second.statusCode).toBe(200);
    expect(second.json().queued).toBe(true);
    const queued = store.listQueuedMessages(store.getRun(firstRunId).session_id);
    expect(queued).toHaveLength(1);
    expect(queued[0].elevated).toBe(1);

    releaseFirst();
    await waitForRunEnd(store, firstRunId);
    let secondRun: any;
    for (let attempt = 0; attempt < 200; attempt += 1) {
      secondRun = (store.db.prepare('SELECT * FROM runs WHERE id != ? ORDER BY started_at').all(firstRunId) as any[])[0];
      if (secondRun?.task_id) break;
      await new Promise((resolve) => setTimeout(resolve, 25));
    }
    expect(secondRun?.task_id).toBeTruthy();
    expect(store.getTask(secondRun.task_id).autonomy).toBe('elevated');
    expect(
      store.listAudit(50).some((row: any) => String(row.resultSummary).includes('task elevation granted for queued message')),
    ).toBe(true);

    releaseSecond();
    await waitForRunEnd(store, secondRun.id);
    expect(store.getTask(secondRun.task_id).autonomy).toBe('auto_review');
    expect(
      store.listAudit(50).some((row: any) => String(row.resultSummary).includes('elevation expired with its run')),
    ).toBe(true);
    void bot;
  });

  it('a plain send creates no task and stays on Auto Review', async () => {
    const store = tempStore();
    cleanup.push(() => store.close());
    const workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ws-'));
    cleanup.push(() => rmSync(workspace, { recursive: true, force: true }));
    const server = tempServer(store, fakeRunner());
    cleanup.push(() => server.app.close());
    store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: workspace });

    const sent = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { text: 'hello' },
    });
    expect(sent.statusCode).toBe(200);
    const { runId, taskId } = sent.json();
    expect(taskId).toBeFalsy();
    expect(store.getRun(runId).task_id).toBeNull();
    await waitForRunEnd(store, runId);
    expect(store.listTasks().length).toBe(0);
  });

  it('elevation through the wire actually lets a send through the policy engine', async () => {
    // End-to-end at the policy seam, mid-run: an A3 send under the elevated task from
    // /chat is allowed by reason 'per-task elevation' — the same rule the desktop's
    // task scope uses. The gated runner holds the run open so the check cannot race
    // the run-end demotion.
    let releaseRun: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      releaseRun = resolve;
    });
    const store = tempStore();
    cleanup.push(() => store.close());
    const workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ws-'));
    cleanup.push(() => rmSync(workspace, { recursive: true, force: true }));
    const server = tempServer(store, fakeRunner(gate));
    cleanup.push(() => server.app.close());
    store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: workspace });

    const sent = await server.app.inject({
      method: 'POST',
      url: '/chat',
      headers: DESKTOP,
      payload: { text: 'email Boozt about the order', elevated: true },
    });
    const { taskId, runId } = sent.json();
    const policy = new PolicyEngine(store);
    const decision = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__send',
      input: { to: 'a@b.c', subject: 'order' },
      botId: store.listBots()[0].id,
      taskId,
      origin: 'chat',
    });
    expect(decision.decision).toBe('allow');
    expect(decision.reason).toContain('per-task elevation');
    // Payments never ride on elevation.
    const pay = policy.evaluate({
      toolName: 'mcp__botbuddy-browser__pay_with_saved_card',
      input: {},
      botId: store.listBots()[0].id,
      taskId,
      origin: 'chat',
    });
    expect(pay.decision).toBe('ask');

    // And the grant really does expire with the run.
    releaseRun();
    await waitForRunEnd(store, runId);
    expect(store.getTask(taskId).autonomy).toBe('auto_review');
  });
});
