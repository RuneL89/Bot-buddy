import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { Store } from '../src/store.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-sweep-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

describe('dead-pid run sweep (sprint-7 ISSUE-3)', () => {
  it('finalises running rows whose pid is gone, leaves live pids alone', () => {
    const store = tempStore();
    const bot = store.ensurePrimaryBot(path.join(os.tmpdir(), 'botbuddy-sweep-bot'));

    const dead = store.createRun({ sessionId: 's_dead', botId: bot.id, mode: 'guarded', prompt: 'p' });
    store.updateRun(dead.id, { pid: 4_000_000 }); // pid far above any real pid on Windows/Linux
    const alive = store.createRun({ sessionId: 's_alive', botId: bot.id, mode: 'guarded', prompt: 'p' });
    store.updateRun(alive.id, { pid: process.pid }); // this test process is alive

    const swept = store.sweepDeadPidRuns();
    expect(swept).toContain(dead.id);
    expect(swept).not.toContain(alive.id);
    expect(store.getRun(dead.id).status).toBe('cancelled');
    expect(store.getRun(dead.id).error_code).toBe('process_lost');
    expect(store.getRun(alive.id).status).toBe('running');
    store.close();
  });

  it('sweeps nothing when no running rows carry pids', () => {
    const store = tempStore();
    store.ensurePrimaryBot(path.join(os.tmpdir(), 'botbuddy-sweep-bot2'));
    store.createRun({ sessionId: 's_plain', botId: 'bot_x', mode: 'guarded', prompt: 'p' });
    expect(store.sweepDeadPidRuns()).toEqual([]);
    expect(store.getRun(store.listRunningRunIds()[0]).status).toBe('running');
    store.close();
  });

  it('failStaleRunningRuns finalises boot-time stragglers', () => {
    const store = tempStore();
    store.ensurePrimaryBot(path.join(os.tmpdir(), 'botbuddy-sweep-bot3'));
    store.createRun({ sessionId: 's_stale', botId: 'bot_x', mode: 'guarded', prompt: 'p' });
    const swept = store.failStaleRunningRuns();
    expect(swept.length).toBe(1);
    expect(store.getRun(swept[0]).status).toBe('failed');
    expect(store.getRun(swept[0]).error_code).toBe('interrupted');
    store.close();
  });
});
