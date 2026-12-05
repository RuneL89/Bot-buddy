import { EventEmitter } from 'node:events';
import { describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { hashToken } from '../src/devices.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import { buildTailnetApp } from '../src/tailnet.js';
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

describe('HW-2 session rename/delete', () => {
  it('PATCH /sessions/:id validates and persists the title', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'test session');

    const renamed = await server.app.inject({
      method: 'PATCH',
      url: `/sessions/${session.id}`,
      headers: DESKTOP,
      payload: { title: '  Renamed chat  ' },
    });
    expect(renamed.statusCode).toBe(200);
    expect(store.getSession(session.id).title).toBe('Renamed chat');

    for (const [payload, code] of [
      [{ title: '' }, 400],
      [{ title: '   ' }, 400],
      [{ title: 'x'.repeat(121) }, 400],
      [{}, 400],
    ] as Array<[{ title?: string }, number]>) {
      const bad = await server.app.inject({
        method: 'PATCH',
        url: `/sessions/${session.id}`,
        headers: DESKTOP,
        payload,
      });
      expect(bad.statusCode).toBe(code);
    }

    const missing = await server.app.inject({
      method: 'PATCH',
      url: '/sessions/ses_none',
      headers: DESKTOP,
      payload: { title: 'x' },
    });
    expect(missing.statusCode).toBe(404);
    await server.app.close();
    store.close();
  });

  it('DELETE /sessions/:id cascades messages, keeps runs (dangling id by design)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'deletable');
    store.insertMessage({ sessionId: session.id, role: 'user', content: 'hello' });
    store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'hi' });
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p' });

    const deleted = await server.app.inject({
      method: 'DELETE',
      url: `/sessions/${session.id}`,
      headers: DESKTOP,
    });
    expect(deleted.statusCode).toBe(200);
    expect(store.getSession(session.id)).toBeUndefined();
    expect(store.listMessages(session.id)).toEqual([]);
    // Documented cascade choice: the run row SURVIVES with its dangling session_id —
    // runs are the laptop's activity history; nothing resolves run.session_id.
    expect(store.getRun(run.id)).toBeTruthy();
    expect(store.getRun(run.id).session_id).toBe(session.id);

    const missing = await server.app.inject({ method: 'DELETE', url: '/sessions/ses_none', headers: DESKTOP });
    expect(missing.statusCode).toBe(404);
    await server.app.close();
    store.close();
  });

  it('PATCH /routines/:id edits name and schedule; invalid cron applies nothing', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const routine = store.createRoutine({
      botId: bot.id,
      name: 'briefing',
      cron: '0 8 * * *',
      timezone: 'Europe/Helsinki',
      instructions: 'brief me',
    });

    const renamed = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${routine.id}`,
      headers: DESKTOP,
      payload: { name: 'Morning brief' },
    });
    expect(renamed.statusCode).toBe(200);
    expect(store.getRoutine(routine.id).name).toBe('Morning brief');

    const rescheduled = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${routine.id}`,
      headers: DESKTOP,
      payload: { cron: '30 7 * * *' },
    });
    expect(rescheduled.statusCode).toBe(200);
    const spec = JSON.parse(store.getRoutine(routine.id).spec_json);
    expect(spec.cron).toBe('30 7 * * *');
    expect(spec.nextRunAt).toBeTruthy();

    // Invalid cron: 400 and NOTHING applied — the enabled flip in the same patch must
    // not survive a rejected schedule (validate-then-apply).
    store.setRoutineEnabled(routine.id, true);
    const bad = await server.app.inject({
      method: 'PATCH',
      url: `/routines/${routine.id}`,
      headers: DESKTOP,
      payload: { enabled: false, cron: 'not a cron' },
    });
    expect(bad.statusCode).toBe(400);
    expect(store.getRoutine(routine.id).enabled).toBe(1);
    expect(JSON.parse(store.getRoutine(routine.id).spec_json).cron).toBe('30 7 * * *');

    await server.app.close();
    store.close();
  });

  it('DELETE /routines/:id removes routine, trigger, run history and pending waits', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const routine = store.createRoutine({
      botId: bot.id,
      name: 'briefing',
      cron: '0 8 * * *',
      timezone: 'UTC',
      instructions: 'brief me',
    });
    const task = store.createTask({ botId: bot.id, title: 'run', goal: 'g', origin: 'routine' });
    store.recordRoutineRun(routine.id, task.id, 'done', 'briefed');
    const wait = store.createWait({ taskId: task.id, kind: 'timer', spec: { at: new Date().toISOString() } });

    const deleted = await server.app.inject({
      method: 'DELETE',
      url: `/routines/${routine.id}`,
      headers: DESKTOP,
    });
    expect(deleted.statusCode).toBe(200);
    expect(store.getRoutine(routine.id)).toBeUndefined();
    expect(store.listRoutines().length).toBe(0);
    expect(store.listRoutineRuns(routine.id)).toEqual([]);
    expect(store.getWait(wait.id).status).toBe('expired');

    const missing = await server.app.inject({ method: 'DELETE', url: '/routines/rtn_none', headers: DESKTOP });
    expect(missing.statusCode).toBe(404);
    await server.app.close();
    store.close();
  });

  it('every new write route requires the bearer token', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 's');
    const routine = store.createRoutine({
      botId: bot.id,
      name: 'r',
      cron: '0 8 * * *',
      timezone: 'UTC',
      instructions: 'i',
    });
    for (const [method, url] of [
      ['PATCH', `/sessions/${session.id}`],
      ['DELETE', `/sessions/${session.id}`],
      ['DELETE', `/routines/${routine.id}`],
    ] as Array<['PATCH' | 'DELETE', string]>) {
      const res = await server.app.inject({ method, url });
      expect(res.statusCode).toBe(401);
    }
    await server.app.close();
    store.close();
  });
});

describe('HW-2/HW-3 device allowlist additions', () => {
  it('admits rename/delete of sessions, routine delete and /folders; neighbours stay refused', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = buildTailnetApp({
      store,
      registerApi: (api) => (server as any).registerApiRoutes(api),
    });
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'phone-deletable');
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    // 1. PATCH /sessions/:id — a real rename from a device token.
    const rename = await tailnet.inject({
      method: 'PATCH',
      url: `/sessions/${session.id}`,
      headers,
      payload: { title: 'Renamed on phone' },
    });
    expect(rename.statusCode).toBe(200);
    expect(store.getSession(session.id).title).toBe('Renamed on phone');

    // 2. GET /folders — read-only, root-bounded server-side.
    const folders = await tailnet.inject({ method: 'GET', url: '/folders', headers });
    expect(folders.statusCode).toBe(200);

    // 3. DELETE /routines/:id — 404 proves the ROUTE ran (403 would be the allowlist).
    const deleteRoutine = await tailnet.inject({ method: 'DELETE', url: '/routines/rtn_none', headers });
    expect(deleteRoutine.statusCode).toBe(404);

    // 4. DELETE /sessions/:id — 200, and the labelled test chat is gone.
    const deleteSession = await tailnet.inject({ method: 'DELETE', url: `/sessions/${session.id}`, headers });
    expect(deleteSession.statusCode).toBe(200);
    expect(store.getSession(session.id)).toBeUndefined();

    // Neighbours stay device-refused: session/routine CREATION via other verbs and the
    // broader settings surface are unchanged.
    const putSessions = await tailnet.inject({ method: 'PUT', url: `/sessions/${session.id}`, headers, payload: {} });
    expect(putSessions.statusCode).toBe(403);
    const patchRoutinesAll = await tailnet.inject({ method: 'GET', url: '/settings/tailnet.enabled', headers });
    expect(patchRoutinesAll.statusCode).toBe(403);

    await tailnet.close();
    await server.app.close();
    store.close();
  });
});
