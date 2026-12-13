import { mkdirSync, mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

// gmail-watch imports logger (opens host.log) — set env before dynamic import.
let GmailWatcher: typeof import('../src/gmail-watch.js').GmailWatcher;
let fireEmailReplyWaits: typeof import('../src/gmail-watch.js').fireEmailReplyWaits;
let Store: typeof import('../src/store.js').Store;
let homeDir: string;

beforeAll(async () => {
  homeDir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gw-'));
  process.env.BOTBUDDY_HOME = homeDir;
  mkdirSync(path.join(homeDir, 'logs'), { recursive: true });
  ({ GmailWatcher, fireEmailReplyWaits } = await import('../src/gmail-watch.js'));
  ({ Store } = await import('../src/store.js'));
  // Stabilization (W2 round 4, verifier advisory): the two dynamic imports here pull in
  // googleapis + node:sqlite, which blows vitest's default 10s hookTimeout when all 25
  // suite workers spawn at once (HookTimeout failed ~3/4 parallel runs; solo passes
  // 11/11). An explicit 60s per-hook timeout keeps the release gate deterministic.
  // isolate:false / single-worker was considered and rejected: this file EXPORTS
  // process.env.BOTBUDDY_HOME and must not leak into other suites sharing a worker.
}, 60_000);

afterAll(() => {
  delete process.env.BOTBUDDY_HOME;
});

const ACCOUNT = 'owner@test.local';
const msg = {
  id: 'msg1',
  threadId: 'thr1',
  from: 'Boss <boss@example.com>',
  subject: 'Re: status',
  snippet: 'looks good',
  internalDate: '1700000000000',
};

function fakeClient(overrides: Record<string, any> = {}) {
  return {
    getHistoryId: async () => '100',
    listNewMessages: async (start: string) => ({
      messages: start === '100' ? [msg] : [],
      nextHistoryId: '200',
    }),
    ...overrides,
  };
}

describe('gmail watcher', () => {
  it('baselines the historyId on first poll without firing', async () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    const fired: any[] = [];
    const watcher = new GmailWatcher({
      store,
      accounts: () => [ACCOUNT],
      clientFactory: () => fakeClient(),
      onMessages: (_a, m) => fired.push(...m),
    });
    await watcher.pollAll();
    expect(store.getSetting(GmailWatcher.historyKey(ACCOUNT), null)).toBe('100');
    expect(fired).toHaveLength(0);
    store.close();
  });

  it('delivers new messages to the host callback', async () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    store.setSetting(GmailWatcher.historyKey(ACCOUNT), '100'); // skip baseline
    const fired: any[] = [];
    const watcher = new GmailWatcher({
      store,
      accounts: () => [ACCOUNT],
      clientFactory: () => fakeClient(),
      onMessages: (_a, m) => fired.push(...m),
    });
    await watcher.pollAll();
    expect(fired).toHaveLength(1);
    expect(fired[0].threadId).toBe('thr1');
    store.close();
  });

  it('fires a matching email_reply wait via fireEmailReplyWaits', async () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    const task = store.createTask({ botId: 'bot_x', title: 't', goal: 'g', origin: 'chat' });
    const wait = store.createWait({ taskId: task.id, kind: 'email_reply', spec: { thread_id: 'thr1' } });
    const fired: string[] = [];
    const count = fireEmailReplyWaits(store, msg, (w, detail) => {
      fired.push(detail);
    });
    expect(count).toBe(1);
    expect(fired[0]).toContain('boss@example.com');
    expect(store.getWait(wait.id).status).toBe('fired');
    expect(store.fireWait(wait.id)).toBe(false); // idempotent — second fire is a no-op
    expect(store.getTask(task.id).status).toBe('running');
    store.close();
  });

  it('ignores waits on other threads and dead tasks', () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    const task = store.createTask({ botId: 'bot_x', title: 't', goal: 'g', origin: 'chat' });
    const wait = store.createWait({ taskId: task.id, kind: 'email_reply', spec: { thread_id: 'thr_other' } });
    const count = fireEmailReplyWaits(store, msg, () => {});
    expect(count).toBe(0);
    expect(store.getWait(wait.id).status).toBe('pending');
    store.close();
  });

  it('dedupes messages within one process', async () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    const fired: any[] = [];
    const watcher = new GmailWatcher({
      store,
      accounts: () => [ACCOUNT],
      clientFactory: () => fakeClient(),
      onMessages: (_a, m) => fired.push(...m),
    });
    await watcher.pollAll();
    await watcher.pollAll(); // second poll: historyId already 200 → client returns []
    expect(fired).toHaveLength(1);
    store.close();
  });

  it('re-baselines when the historyId expired (404)', async () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    store.setSetting(GmailWatcher.historyKey(ACCOUNT), '999');
    let getHistoryCalls = 0;
    const expired = new Error('The requested entity was not found.');
    (expired as any).status = 404;
    const watcher = new GmailWatcher({
      store,
      accounts: () => [ACCOUNT],
      clientFactory: () =>
        fakeClient({
          getHistoryId: async () => {
            getHistoryCalls += 1;
            return '500';
          },
          listNewMessages: async () => {
            throw expired;
          },
        }),
      onMessages: () => {},
    });
    await watcher.pollAll();
    expect(store.getSetting(GmailWatcher.historyKey(ACCOUNT), null)).toBeNull();
    await watcher.pollAll();
    expect(getHistoryCalls).toBe(1);
    expect(store.getSetting(GmailWatcher.historyKey(ACCOUNT), null)).toBe('500');
    store.close();
  });

  it('does nothing while autonomy is paused', async () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    let polled = 0;
    const watcher = new GmailWatcher({
      store,
      accounts: () => [ACCOUNT],
      clientFactory: () => fakeClient({ getHistoryId: async () => (polled++, '100') }),
      paused: () => true,
      onMessages: () => {},
    });
    await watcher.pollAll();
    expect(polled).toBe(0);
    expect(store.getSetting(GmailWatcher.historyKey(ACCOUNT), null)).toBeNull();
    store.close();
  });
});

describe('email-triggered routines', () => {
  it('matches from/subject rules case-insensitively', () => {
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-gws-')), 't.sqlite'));
    store.createTriggeredRoutine({
      botId: 'bot_x',
      name: 'boss ping',
      instructions: 'check',
      triggerKind: 'email',
      triggerSpec: { from: 'boss@example.com' },
    });
    store.createTriggeredRoutine({
      botId: 'bot_x',
      name: 'invoice watch',
      instructions: 'check',
      triggerKind: 'email',
      triggerSpec: { subjectContains: 'invoice' },
    });
    expect(store.routinesForEmailTrigger('Boss <BOSS@example.com>', 'hello').map((r: any) => r.name)).toEqual([
      'boss ping',
    ]);
    expect(store.routinesForEmailTrigger('a@b.c', 'Your INVOICE is ready').map((r: any) => r.name)).toEqual([
      'invoice watch',
    ]);
    expect(store.routinesForEmailTrigger('a@b.c', 'nothing')).toHaveLength(0);
    store.close();
  });
});

describe('email_reply poller (baseline thread change)', () => {
  it('fires only when the thread gains a message after the baseline', async () => {
    const { evaluateEmailReply } = await import('../src/gmail-watch.js');
    const spec = { baseline_last_id: 'msgA' };
    expect(evaluateEmailReply(spec, { lastMessageId: 'msgA' })).toBe(false); // unchanged
    expect(evaluateEmailReply(spec, { lastMessageId: 'msgB' })).toBe(true); // new reply
    expect(evaluateEmailReply({}, { lastMessageId: 'msgB' })).toBe(false); // no baseline → never fire
    expect(evaluateEmailReply(spec, { lastMessageId: null })).toBe(false); // probe failed
  });

  it('poller fires the wait and marks the task running', async () => {
    const { EmailReplyPoller } = await import('../src/gmail-watch.js');
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ewp-')), 't.sqlite'));
    const task = store.createTask({ botId: 'bot_x', title: 't', goal: 'g', origin: 'chat' });
    store.updateTask(task.id, { status: 'waiting' });
    const wait = store.createWait({
      taskId: task.id,
      kind: 'email_reply',
      spec: { thread_id: 'thr1', baseline_last_id: 'msgA' },
    });
    const fired: string[] = [];
    let probeResult: any = { lastMessageId: 'msgA' };
    const poller = new EmailReplyPoller(store, {
      probeThread: async () => probeResult,
      paused: () => false,
      fire: (w, detail) => fired.push(`${w.id}:${detail.slice(0, 30)}`),
    });
    await poller.poll();
    expect(fired).toHaveLength(0); // unchanged → no fire
    probeResult = { lastMessageId: 'msgB' };
    await poller.poll();
    expect(fired).toHaveLength(1);
    expect(store.getWait(wait.id).status).toBe('fired');
    expect(store.getTask(task.id).status).toBe('running');
    // done task is skipped
    store.updateTask(task.id, { status: 'done' });
    probeResult = { lastMessageId: 'msgC' };
    await poller.poll();
    expect(fired).toHaveLength(1);
    store.close();
  });

  it('skips polling while autonomy is paused', async () => {
    const { EmailReplyPoller } = await import('../src/gmail-watch.js');
    const store = new Store(path.join(mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ewp2-')), 't.sqlite'));
    const task = store.createTask({ botId: 'bot_x', title: 't', goal: 'g', origin: 'chat' });
    store.updateTask(task.id, { status: 'waiting' });
    store.createWait({ taskId: task.id, kind: 'email_reply', spec: { thread_id: 'thr1', baseline_last_id: 'msgA' } });
    let probes = 0;
    const poller = new EmailReplyPoller(store, {
      probeThread: async () => {
        probes += 1;
        return { lastMessageId: 'msgZ' };
      },
      paused: () => true,
      fire: () => {},
    });
    await poller.poll();
    expect(probes).toBe(0);
    store.close();
  });
});
