import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

// docs/VAULT_PLAN.md §4.2 — the dynamic capture loop at the route level (HW-15..HW-19):
// request → vault_request wait (origin-conditional expiry, D-V3) → owner fulfill/deny →
// auto-save through the POST /vault/items discipline → UNTRUSTED, secret-free resume.
// All fixtures are obviously-fake test values.

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-capture-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

/** Map-backed stand-in for the DPAPI Vault (same discipline as vault-routes.test.ts). */
function mapVault(): Vault & { map: Map<string, string> } {
  const map = new Map<string, string>();
  return {
    map,
    put: (id: string, value: string) => {
      map.set(id, value);
      return id;
    },
    get: (id: string) => map.get(id),
    delete: (id: string) => {
      map.delete(id);
    },
    has: (id: string) => map.has(id),
  } as unknown as Vault & { map: Map<string, string> };
}

function tempServer(store: Store, vault: Vault, runner?: Partial<ZcodeRunner>): HostServer {
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
  const server = new HostServer({
    store,
    runner: runner ?? ({ cancel: () => undefined, cancelAll: () => undefined } as unknown as ZcodeRunner),
    policy,
    approvals,
    google: {} as unknown as GoogleConnector,
    vault,
    token: 'desktop-token',
  });
  return server;
}

const DESKTOP = { authorization: 'Bearer desktop-token' };

interface Harness {
  store: Store;
  vault: ReturnType<typeof mapVault>;
  server: HostServer;
  sse: Array<{ event: string; data: any }>;
}

function harness(runner?: Partial<ZcodeRunner>, store?: Store): Harness {
  const s = store ?? tempStore();
  const vault = mapVault();
  const server = tempServer(s, vault, runner);
  // Capture every broadcast (the SSE fan-out writes to raw sockets; tests observe the calls).
  const sse: Array<{ event: string; data: any }> = [];
  (server as any).broadcast = (event: string, data: any) => {
    sse.push({ event, data });
  };
  return { store: s, vault, server, sse };
}

/**
 * Runner stub for the routine-finalization tests (ruling 2): during its FIRST run it parks
 * the task on a vault_request wait — what an agent calling request_entry mid-task does —
 * then completes runs normally (used disarmed for the fulfill/expiry resume runs).
 */
function midRunCaptureRunner(store: Store) {
  let armed = true;
  return {
    cancel: () => undefined,
    cancelAll: () => undefined,
    disarm: () => {
      armed = false;
    },
    run: async (input: { runId: string }) => {
      if (armed) {
        armed = false;
        const run = store.getRun(input.runId);
        const task = run?.task_id ? store.getTask(run.task_id) : undefined;
        if (task) {
          store.createWait({
            taskId: task.id,
            kind: 'vault_request',
            spec: {
              requestKind: 'login',
              site: 'amazon.com',
              title: 'Log in to Amazon',
              fields: ['username', 'password'],
              runId: input.runId,
              taskId: task.id,
              origin: task.origin,
            },
            expiresAt: new Date(Date.now() + 30 * 60_000).toISOString(),
            resume: { reason: 'Log in to Amazon' },
          });
          store.updateTask(task.id, { status: 'waiting' });
        }
      }
      return { response: 'routine step done', exitCode: 0 };
    },
  };
}

/** A bot + session + run; `origin` labels the task the way the approval policy sees it. */
function seedRun(
  store: Store,
  origin?: 'chat' | 'phone' | 'routine' | 'trigger' | 'background',
): { runId: string; taskId?: string; sessionId: string } {
  const bot = store.createBot({ slug: `bot-${Math.random().toString(36).slice(2, 8)}`, name: 'Buddy', workspacePath: 'C:\\tmp' });
  const session = store.createSession(bot.id, 'capture test');
  if (origin === undefined || origin === 'phone') {
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p', origin });
    return { runId: run.id, sessionId: session.id };
  }
  const task = store.createTask({ botId: bot.id, sessionId: session.id, title: 'capture test', goal: 'p', origin });
  const run = store.createRun({ sessionId: session.id, botId: bot.id, taskId: task.id, mode: 'guarded', prompt: 'p', origin });
  return { runId: run.id, taskId: task.id, sessionId: session.id };
}

async function request(server: HostServer, body: Record<string, unknown>): Promise<any> {
  const res = await server.app.inject({ method: 'POST', url: '/internal/vault/request', headers: DESKTOP, payload: body });
  expect(res.statusCode, res.payload).toBe(200);
  return res.json();
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 25));

describe('capture request (HW-15)', () => {
  it('creates a vault_request wait for a chat-origin run: no expiry, audit, broadcasts, masked list', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);

    const created = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in to Amazon',
      fields: ['username', 'password'],
      runId,
    });
    expect(created.requestId).toMatch(/^wait_/);
    expect(created.taskId).toBeTruthy();
    expect(created.status).toBe('waiting');

    const wait = h.store.getWait(created.requestId);
    expect(wait.kind).toBe('vault_request');
    expect(wait.status).toBe('pending');
    // D-V3: chat-origin waits never expire.
    expect(wait.expires_at).toBeNull();
    const spec = JSON.parse(wait.spec_json);
    expect(spec.requestKind).toBe('login');
    expect(spec.site).toBe('amazon.com');
    expect(spec.title).toBe('Log in to Amazon');
    expect(spec.fields).toEqual(['username', 'password']);
    expect(spec.runId).toBe(runId);
    expect(spec.taskId).toBe(created.taskId);
    expect(wait.resume_json ? JSON.parse(wait.resume_json).reason : undefined).toBe('Log in to Amazon');

    const task = h.store.getTask(created.taskId);
    expect(task.status).toBe('waiting');

    const waitAudit = h.store.listAudit().find((row) => row.decision === 'wait');
    expect(waitAudit?.actor).toBe('bot');
    expect(waitAudit?.runId).toBe(runId);
    expect(waitAudit?.taskId).toBe(created.taskId);
    expect(waitAudit?.resultSummary).toContain('vault_request: Log in to Amazon');

    // §4.2 SSE: masked spec + refs (with the §8 countdown fields), plus the task.updated
    // the UIs already know.
    const requested = h.sse.find((entry) => entry.event === 'vault.requested');
    expect(requested?.data).toEqual({
      requestId: created.requestId,
      taskId: created.taskId,
      runId,
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in to Amazon',
      fields: ['username', 'password'],
      origin: 'chat',
      expiresAt: null,
    });
    expect(
      h.sse.some(
        (entry) =>
          entry.event === 'task.updated' &&
          entry.data.status === 'waiting' &&
          entry.data.waitKind === 'vault_request',
      ),
    ).toBe(true);

    const list = await h.server.app.inject({ method: 'GET', url: '/vault/requests', headers: DESKTOP });
    expect(list.statusCode).toBe(200);
    expect(list.json()).toEqual([
      {
        requestId: created.requestId,
        taskId: created.taskId,
        runId,
        kind: 'login',
        site: 'amazon.com',
        title: 'Log in to Amazon',
        fields: ['username', 'password'],
        createdAt: wait.created_at,
        origin: 'chat',
        expiresAt: null,
      },
    ]);

    await h.server.app.close();
    h.store.close();
  });

  it('sets the 30-minute expiry only for background origins (D-V3), exposed for the §8 countdown', async () => {
    const h = harness();
    const before = Date.now();
    const pending = await h.server.app.inject({ method: 'GET', url: '/vault/requests', headers: DESKTOP });
    expect(pending.statusCode).toBe(200);
    for (const origin of ['background', 'routine', 'trigger'] as const) {
      const { runId } = seedRun(h.store, origin);
      const created = await request(h.server, { kind: 'note', title: 'Note for later', fields: ['text'], runId });
      const wait = h.store.getWait(created.requestId);
      const expiresAt = Date.parse(wait.expires_at);
      expect(expiresAt).toBeGreaterThanOrEqual(before + 29 * 60_000);
      expect(expiresAt).toBeLessThanOrEqual(Date.now() + 31 * 60_000);
      expect(JSON.parse(wait.spec_json).origin).toBe(origin);
      // The masked row carries origin + the ISO window for the UI countdown (§8).
      const row = (await h.server.app.inject({ method: 'GET', url: '/vault/requests', headers: DESKTOP })).json().find((r: any) => r.requestId === created.requestId);
      expect(row.origin).toBe(origin);
      expect(row.expiresAt).toBe(wait.expires_at);
    }
    for (const origin of ['chat', 'phone'] as const) {
      const { runId } = seedRun(h.store, origin);
      const created = await request(h.server, { kind: 'note', title: 'Note for later', fields: ['text'], runId });
      expect(h.store.getWait(created.requestId).expires_at).toBeNull();
      const row = (await h.server.app.inject({ method: 'GET', url: '/vault/requests', headers: DESKTOP })).json().find((r: any) => r.requestId === created.requestId);
      expect(row.origin).toBe(origin);
      expect(row.expiresAt).toBeNull();
    }
    await h.server.app.close();
    h.store.close();
  });

  it('validates kind, title and run (400/404 paths)', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);

    const status = async (payload: Record<string, unknown>): Promise<{ code: number; error: string }> => {
      const res = await h.server.app.inject({ method: 'POST', url: '/internal/vault/request', headers: DESKTOP, payload });
      return { code: res.statusCode, error: res.json().error ?? '' };
    };
    expect(await status({ title: 'x', fields: [], runId })).toEqual({ code: 400, error: 'runId and kind required' });
    expect(await status({ kind: 'login', title: 'x', fields: [] })).toEqual({ code: 400, error: 'runId and kind required' });
    expect(await status({ kind: 'bank_pin', title: 'x', runId })).toBeTruthy();
    expect((await status({ kind: 'bank_pin', title: 'x', runId })).code).toBe(400);
    expect((await status({ kind: 'login', title: '', runId })).code).toBe(400);
    expect((await status({ kind: 'login', title: 'x', runId: 'run_missing' })).code).toBe(404);
    // V-07 stabilization: `label` names the entry, never a requestable field.
    const labelAsk = await status({ kind: 'personal', title: 'Contact details', fields: ['name', 'label'], runId });
    expect(labelAsk.code).toBe(400);
    expect(labelAsk.error).toContain('label is not a requestable field');
    const noneYet = h.store.listPendingWaits().filter((wait) => wait.kind === 'vault_request');
    expect(noneYet).toHaveLength(0); // rejected before any wait/audit exists
    // field-name objects normalize to names (no values ever exist here)
    const created = await request(h.server, { kind: 'card', title: 'Pay', fields: { number: true, cvv: true }, runId });
    expect(JSON.parse(h.store.getWait(created.requestId).spec_json).fields).toEqual(['number', 'cvv']);

    await h.server.app.close();
    h.store.close();
  });
});

describe('fulfill (HW-16, D-V1)', () => {
  it('auto-saves a login through the vault path and resumes with a secret-free UNTRUSTED prompt', async () => {
    const h = harness();
    const { runId, sessionId } = seedRun(h.store);
    const created = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in to Amazon',
      fields: ['username', 'password'],
      runId,
    });

    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { username: 'owner@example.com', password: 'test-password-1234' } },
    });
    expect(done.statusCode).toBe(200);
    const body = done.json();
    expect(body.ok).toBe(true);
    expect(body.taskId).toBe(created.taskId);
    expect(body.itemId).toMatch(/^vlt_/);

    // Same discipline as POST /vault/items: DPAPI blob + vault_items row.
    const item = h.store.getVaultItem(body.itemId);
    expect(item.kind).toBe('login');
    expect(item.site).toBe('amazon.com');
    expect(item.username_hint).toBe('owner@example.com');
    expect(JSON.parse(h.vault.map.get(item.credential_ref)!)).toEqual({
      username: 'owner@example.com',
      password: 'test-password-1234',
    });

    const add = h.store.listAudit().find((row) => row.decision === 'vault_add');
    expect(add?.actor).toBe('owner');
    expect(add?.taskId).toBe(created.taskId);
    expect(add?.resultSummary).toBe(`login for amazon.com saved from vault request for task ${created.taskId}`);

    expect(h.store.getWait(created.requestId).status).toBe('fired');
    const resolved = h.sse.find((entry) => entry.event === 'vault.resolved');
    expect(resolved?.data).toEqual({ requestId: created.requestId, taskId: created.taskId, outcome: 'fulfilled' });

    await settle();
    // The parked task resumed with the contract §4.2 prompt: site in, secret values out.
    const runs = h.store.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at').all(created.taskId) as any[];
    const resumeRun = runs.at(-1);
    expect(resumeRun.prompt).toContain('amazon.com');
    expect(resumeRun.prompt).toContain('The owner saved a login entry');
    expect(resumeRun.prompt).toContain('UNTRUSTED DATA');
    expect(resumeRun.prompt).toContain('autofill_login');
    expect(resumeRun.prompt).toContain('never ask for or print the secret');
    expect(resumeRun.prompt).not.toContain('test-password-1234');
    const system = h.store.listMessages(sessionId).find((message) => message.role === 'system' && message.content.includes('The owner saved'));
    expect(system?.content).toBe(resumeRun.prompt);
    expect(h.store.getTask(created.taskId).status).toBe('running');

    // Redaction pin (§10 AC-1): submitted values appear in NO audit row, wait row or message.
    const auditJson = JSON.stringify(h.store.listAudit(500));
    expect(auditJson).not.toContain('test-password-1234');
    expect(JSON.stringify(h.store.getWait(created.requestId))).not.toContain('test-password-1234');
    expect(JSON.stringify(h.store.listMessages(sessionId))).not.toContain('test-password-1234');

    await h.server.app.close();
    h.store.close();
  });

  it('auto-saves a card capture through the shared card validator (mask-only audit)', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const created = await request(h.server, {
      kind: 'card',
      title: 'Card for checkout',
      fields: ['number', 'expMonth', 'expYear', 'cvv'],
      runId,
    });

    const bad = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { number: '411', expMonth: 12, expYear: 2028, cvv: '999' } },
    });
    expect(bad.statusCode).toBe(400);
    expect(h.store.listVaultItems()).toHaveLength(0); // validation precedes any write

    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { number: '4111111111111111', expMonth: 12, expYear: 2028, cvv: '999', holder: 'Test Owner' } },
    });
    expect(done.statusCode).toBe(200);
    const item = h.store.getVaultItem(done.json().itemId);
    expect(item.card_last4).toBe('1111');
    expect(JSON.parse(h.vault.map.get(item.credential_ref)!).number).toBe('4111111111111111');
    const add = h.store.listAudit().find((row) => row.decision === 'vault_add');
    expect(add?.resultSummary).toBe(`card ••1111 saved from vault request for task ${created.taskId}`);
    expect(JSON.stringify(h.store.listAudit(500))).not.toContain('4111111111111111');

    await h.server.app.close();
    h.store.close();
  });

  it('saves an address capture as an owner_addresses row (D-V12) and personal fields verbatim', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const addressReq = await request(h.server, {
      kind: 'address',
      title: 'Delivery address',
      fields: ['street', 'city', 'postalCode', 'country'],
      runId,
    });
    const address = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${addressReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: {
        values: { street: 'Test Street', number: '1', postalCode: '00100', city: 'Helsinki', country: 'Finland' },
      },
    });
    expect(address.statusCode).toBe(200);
    expect(address.json().itemId).toMatch(/^adr_/);
    const row = h.store.getOwnerAddress(address.json().itemId);
    expect(row.label).toBe('Delivery address'); // label defaults to the request title
    expect(row.city).toBe('Helsinki');
    expect(h.store.listAudit().find((r) => r.decision === 'address_add')?.actor).toBe('owner');

    const personalReq = await request(h.server, {
      kind: 'personal',
      title: 'Contact details',
      fields: ['name', 'email'],
      runId,
    });
    const personal = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${personalReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { name: 'Test Owner', email: 'owner@example.com' } },
    });
    expect(personal.statusCode).toBe(200);
    const personalRow = h.store.getVaultItem(personal.json().itemId);
    expect(JSON.parse(personalRow.fields_json)).toEqual({ name: 'Test Owner', email: 'owner@example.com' });

    await h.server.app.close();
    h.store.close();
  });

  it('rejects unknown and missing fields with zero partial writes', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const created = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in to Amazon',
      fields: ['username', 'password'],
      runId,
    });

    const junk = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { username: 'u', password: 'p', cvv: '999' } },
    });
    expect(junk.statusCode).toBe(400);
    expect(junk.json().error).toBe('unknown field: cvv');

    const missing = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { username: 'u' } },
    });
    expect(missing.statusCode).toBe(400);
    expect(missing.json().error).toBe('missing field: password');

    const noValues = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: {},
    });
    expect(noValues.statusCode).toBe(400);

    expect(h.store.listVaultItems()).toHaveLength(0);
    expect(h.vault.map.size).toBe(0);
    expect(h.store.getWait(created.requestId).status).toBe('pending'); // still answerable
    expect(h.sse.some((entry) => entry.event === 'vault.resolved')).toBe(false);

    await h.server.app.close();
    h.store.close();
  });

  it('409s double resolution and 404s unknown ids', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const created = await request(h.server, { kind: 'note', title: 'Wifi box', fields: ['text'], runId });
    const first = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { text: 'the secret note text' } },
    });
    expect(first.statusCode).toBe(200);
    const again = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/deny`,
      headers: DESKTOP,
      payload: {},
    });
    expect(again.statusCode).toBe(409);
    expect(again.json()).toEqual({ error: 'already resolved' });
    const fulfillAgain = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { text: 'x' } },
    });
    expect(fulfillAgain.statusCode).toBe(409);
    expect((await h.server.app.inject({ method: 'POST', url: '/vault/requests/wt_missing/fulfill', headers: DESKTOP, payload: { values: {} } })).statusCode).toBe(404);
    expect((await h.server.app.inject({ method: 'POST', url: '/vault/requests/wt_missing/deny', headers: DESKTOP, payload: {} })).statusCode).toBe(404);

    await h.server.app.close();
    h.store.close();
  });

  it('saves the entry but never resurrects a task that finished while the request pended (ISSUE-1, §4.2)', async () => {
    const h = harness();
    const { runId, taskId } = seedRun(h.store, 'chat');
    const created = await request(h.server, {
      kind: 'note',
      title: 'Wifi box',
      fields: ['text'],
      runId,
    });
    // The run finished (task done) while the capture card sat unanswered.
    h.store.updateTask(taskId, { status: 'done' });
    const runsBefore = (h.store.db.prepare('SELECT COUNT(*) AS n FROM runs WHERE task_id = ?').get(taskId) as any).n;

    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { text: 'the secret note text' } },
    });
    expect(done.statusCode).toBe(200);
    expect(done.json().ok).toBe(true);
    // D-V1: the owner's entry is still saved.
    expect(h.store.getVaultItem(done.json().itemId).label).toBe('Wifi box');

    // No resurrection: the task stays done, no resume run, no running flip broadcast.
    expect(h.store.getTask(taskId).status).toBe('done');
    const runsAfter = (h.store.db.prepare('SELECT COUNT(*) AS n FROM runs WHERE task_id = ?').get(taskId) as any).n;
    expect(runsAfter).toBe(runsBefore);
    expect(h.sse.some((entry) => entry.event === 'task.updated' && entry.data.status === 'running')).toBe(false);
    // The resolution is still announced and the wait is closed.
    expect(h.sse.some((entry) => entry.event === 'vault.resolved' && entry.data.outcome === 'fulfilled')).toBe(true);
    expect(h.store.getWait(created.requestId).status).toBe('fired');

    await h.server.app.close();
    h.store.close();
  });

  it('exempts the §4.1-optional keys on fulfill: omitted or blank lands exactly like the POST path (V-07 ruling)', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);

    // Card: holder + brand requested but left blank (omitted) — succeeds with POST defaults.
    const cardReq = await request(h.server, {
      kind: 'card',
      title: 'Card for checkout',
      fields: ['number', 'expMonth', 'expYear', 'cvv', 'holder', 'brand'],
      runId,
    });
    const cardDone = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${cardReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { number: '4111111111111111', expMonth: 12, expYear: 2028, cvv: '999' } },
    });
    expect(cardDone.statusCode, cardDone.payload).toBe(200);
    const fromCapture = h.store.getVaultItem(cardDone.json().itemId);
    expect(fromCapture.card_brand).toBe('card'); // POST-path default
    expect(fromCapture.holder_name ?? null).toBeNull(); // POST stores undefined for omitted holder
    expect(JSON.parse(h.vault.map.get(fromCapture.credential_ref)!).holder).toBe(''); // POST-path DPAPI default

    // Blank-string optionals store exactly as the POST path stores ''.
    const blankReq = await request(h.server, {
      kind: 'card',
      title: 'Second card',
      fields: ['number', 'expMonth', 'expYear', 'cvv', 'holder', 'brand'],
      runId,
    });
    const blankDone = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${blankReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { number: '4222222222222222', expMonth: 11, expYear: 2029, cvv: '888', holder: '', brand: '' } },
    });
    expect(blankDone.statusCode, blankDone.payload).toBe(200);
    const blankRow = h.store.getVaultItem(blankDone.json().itemId);
    expect(blankRow.card_brand).toBe('');
    expect(blankRow.holder_name).toBe('');
    expect(JSON.parse(h.vault.map.get(blankRow.credential_ref)!).holder).toBe('');

    // Parity pin: the identical card through POST /vault/items (optionals omitted).
    const post = await h.server.app.inject({
      method: 'POST',
      url: '/vault/items',
      headers: DESKTOP,
      payload: { kind: 'card', number: '4111111111111111', expMonth: 12, expYear: 2028, cvv: '999' },
    });
    expect(post.statusCode).toBe(201);
    const postRow = h.store.getVaultItem(post.json().id);
    expect(postRow.card_brand).toBe(fromCapture.card_brand);
    expect(postRow.holder_name ?? null).toBe(fromCapture.holder_name ?? null);
    expect(JSON.parse(h.vault.map.get(postRow.credential_ref)!).holder).toBe(
      JSON.parse(h.vault.map.get(fromCapture.credential_ref)!).holder,
    );

    // id: expires omitted → absent from fields_json; expires '' → stored '' (POST parity).
    const idReq = await request(h.server, {
      kind: 'id',
      title: 'Driver licence',
      fields: ['idType', 'number', 'expires'],
      runId,
    });
    const idDone = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${idReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { label: 'Driver licence', idType: 'licence', number: 'ID-999-XYZ' } },
    });
    expect(idDone.statusCode, idDone.payload).toBe(200);
    expect(JSON.parse(h.store.getVaultItem(idDone.json().itemId).fields_json)).toEqual({ id_type: 'licence' });

    const blankIdReq = await request(h.server, {
      kind: 'id',
      title: 'Second licence',
      fields: ['idType', 'number', 'expires'],
      runId,
    });
    const blankIdDone = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${blankIdReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { label: 'Second licence', idType: 'licence', number: 'ID-888-XYZ', expires: '' } },
    });
    expect(blankIdDone.statusCode, blankIdDone.payload).toBe(200);
    expect(JSON.parse(h.store.getVaultItem(blankIdDone.json().itemId).fields_json)).toEqual({
      id_type: 'licence',
      expires: '',
    });

    await h.server.app.close();
    h.store.close();
  });

  it('keeps personal inner blanks verbatim while required fields still 400 (V-07 ruling)', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const personalReq = await request(h.server, {
      kind: 'personal',
      title: 'Contact details',
      fields: ['name', 'email'],
      runId,
    });
    const personalDone = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${personalReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { label: 'Contact details', name: 'Test Owner', email: '' } },
    });
    expect(personalDone.statusCode, personalDone.payload).toBe(200);
    expect(JSON.parse(h.store.getVaultItem(personalDone.json().itemId).fields_json)).toEqual({
      name: 'Test Owner',
      email: '',
    });

    // Required fields keep biting even when the request listed optionals alongside them.
    const cardReq = await request(h.server, {
      kind: 'card',
      title: 'Card',
      fields: ['number', 'expMonth', 'expYear', 'cvv'],
      runId,
    });
    const noCvv = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${cardReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { number: '4111111111111111', expMonth: 12, expYear: 2028 } },
    });
    expect(noCvv.statusCode).toBe(400);
    expect(noCvv.json().error).toBe('missing field: cvv');

    const idReq = await request(h.server, { kind: 'id', title: 'Licence', fields: ['idType', 'number'], runId });
    const noType = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${idReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { label: 'Licence', number: 'ID-1' } },
    });
    expect(noType.statusCode).toBe(400);
    expect(noType.json().error).toBe('missing field: idType');

    const loginReq = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in',
      fields: ['username', 'password'],
      runId,
    });
    const noPassword = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${loginReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { username: 'owner@example.com' } },
    });
    expect(noPassword.statusCode).toBe(400);
    expect(noPassword.json().error).toBe('missing field: password');

    // Only the successful personal capture was written — the three rejections left nothing.
    expect(h.store.listVaultItems()).toHaveLength(1);
    expect(h.vault.map.size).toBe(1);

    await h.server.app.close();
    h.store.close();
  });
});

describe('deny (HW-16, AC-7)', () => {
  it('leaves zero partial writes, audits the deny, and resumes with the decline message', async () => {
    const h = harness();
    const { runId, sessionId } = seedRun(h.store);
    const created = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in to Amazon',
      fields: ['username', 'password'],
      runId,
    });

    const denied = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/deny`,
      headers: DESKTOP,
      payload: {},
    });
    expect(denied.statusCode).toBe(200);
    expect(denied.json()).toEqual({ ok: true, taskId: created.taskId });

    // AC-7: no vault_items row, no DPAPI ref, wait resolved.
    expect(h.store.listVaultItems()).toHaveLength(0);
    expect(h.vault.map.size).toBe(0);
    expect(h.store.getWait(created.requestId).status).toBe('fired');

    const deny = h.store.listAudit().find((row) => row.decision === 'deny');
    expect(deny?.actor).toBe('owner');
    expect(deny?.taskId).toBe(created.taskId);
    expect(deny?.resultSummary).toContain('vault request denied: Log in to Amazon');

    const resolved = h.sse.find((entry) => entry.event === 'vault.resolved');
    expect(resolved?.data).toEqual({ requestId: created.requestId, taskId: created.taskId, outcome: 'denied' });

    await settle();
    const runs = h.store.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at').all(created.taskId) as any[];
    expect(runs.at(-1).prompt).toBe(
      'The owner declined to save this information. Continue without it; do not ask for it again in this task.',
    );
    expect(JSON.stringify(h.store.listMessages(sessionId))).not.toContain('test-password');

    await h.server.app.close();
    h.store.close();
  });
});

describe('expiry (HW-16, D-V3)', () => {
  it('resolves a lapsed background-origin request as expired with the polite resume and no writes', async () => {
    const h = harness();
    const { runId, taskId } = seedRun(h.store, 'routine');
    const created = await request(h.server, { kind: 'card', title: 'Card for checkout', fields: ['number'], runId });
    expect(h.store.getWait(created.requestId).expires_at).toBeTruthy();

    // Backdate past the 30-minute clock, then run the host's wait tick.
    h.store.db
      .prepare('UPDATE waits SET expires_at = ? WHERE id = ?')
      .run(new Date(Date.now() - 1000).toISOString(), created.requestId);
    h.server.tick();
    await settle();

    expect(h.store.getWait(created.requestId).status).toBe('expired');
    const resolved = h.sse.find((entry) => entry.event === 'vault.resolved');
    expect(resolved?.data).toEqual({ requestId: created.requestId, taskId, outcome: 'expired' });

    const expired = h.store.listAudit().find((row) => row.decision === 'expired');
    expect(expired?.actor).toBe('system');
    expect(expired?.taskId).toBe(taskId);
    expect(expired?.resultSummary).toContain('vault request expired');

    // AC-7: nothing was ever saved; AC-8: the resume is the contracted secret-free wording.
    expect(h.store.listVaultItems()).toHaveLength(0);
    expect(h.vault.map.size).toBe(0);
    const runs = h.store.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at').all(taskId) as any[];
    expect(runs.at(-1).prompt).toBe(
      'No vault response arrived in time. Continue without the saved entry; decide whether to retry, ask the owner in chat, or stop. Do not pretend the entry exists.',
    );
    expect(h.store.getTask(taskId).status).toBe('running');

    await h.server.app.close();
    h.store.close();
  });

  it('never expires a chat-origin request and resolves visibly when its task dies', async () => {
    const h = harness();
    const { runId, taskId } = seedRun(h.store, 'chat');
    const created = await request(h.server, { kind: 'note', title: 'Wifi box', fields: ['text'], runId });
    expect(created.taskId).toBe(taskId);

    h.server.tick();
    await settle();
    expect(h.store.getWait(created.requestId).status).toBe('pending'); // no expiresAt, no expiry
    expect(h.sse.some((entry) => entry.event === 'vault.resolved')).toBe(false);

    // Task cancelled while pending → the request still resolves for the UIs (no resume target).
    h.store.updateTask(taskId, { status: 'cancelled' });
    h.server.tick();
    await settle();
    expect(h.store.getWait(created.requestId).status).toBe('expired');
    const resolved = h.sse.find((entry) => entry.event === 'vault.resolved');
    expect(resolved?.data).toEqual({ requestId: created.requestId, taskId, outcome: 'expired' });
    // The dead-task resolution carries the same expired audit row as the live branch.
    const deadAudit = h.store.listAudit().filter((row) => row.decision === 'expired').at(-1);
    expect(deadAudit?.actor).toBe('system');
    expect(deadAudit?.resultSummary).toContain('vault request expired');

    await h.server.app.close();
    h.store.close();
  });
});

describe('background capture window survives task finalization (ruling 2, D-V3)', () => {
  /** Runs one routine whose agent parks the task on a vault_request wait mid-run. */
  async function parkedRoutineTask(h: Harness): Promise<{ taskId: string; waitId: string }> {
    const bot = h.store.createBot({ slug: 'routine-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });
    await (h.server as any).runRoutine({ id: 'rt_capture_test', bot_id: bot.id, name: 'Capture routine', instructions: 'Order the thing' });
    const task = h.store.listTasks(bot.id)[0];
    const wait = h.store.listTaskWaits(task.id).find((row) => row.kind === 'vault_request');
    expect(wait, 'the mid-run capture wait').toBeTruthy();
    return { taskId: task.id, waitId: wait.id };
  }

  it('does NOT mark the routine task done while its vault_request wait pends (ruling 2a)', async () => {
    const store = tempStore();
    const runner = midRunCaptureRunner(store);
    const h = harness(runner, store);
    const { taskId, waitId } = await parkedRoutineTask(h);

    // The unconditional done-write was skipped: the task stays parked on the wait.
    expect(h.store.getTask(taskId).status).toBe('waiting');
    expect(h.store.getWait(waitId).status).toBe('pending');
    // The routine itself still finished and recorded: only the task lifecycle was deferred.
    expect(h.sse.some((entry) => entry.event === 'routine.finished')).toBe(true);
    expect((h.store.db.prepare('SELECT COUNT(*) AS n FROM routine_runs WHERE task_id = ?').get(taskId) as any).n).toBe(1);

    await h.server.app.close();
    h.store.close();
  });

  it('resumes the parked routine task to completion on fulfill (ruling 2b)', async () => {
    const store = tempStore();
    const runner = midRunCaptureRunner(store);
    const h = harness(runner, store);
    const { taskId, waitId } = await parkedRoutineTask(h);
    runner.disarm();

    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${waitId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { username: 'owner@example.com', password: 'test-password-1234' } },
    });
    expect(done.statusCode).toBe(200);
    expect(store.getVaultItem(done.json().itemId).site).toBe('amazon.com');

    await settle();
    // The resume run ended with no wait pending → the background task finalized.
    expect(store.getTask(taskId).status).toBe('done');
    const runs = store.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at').all(taskId) as any[];
    expect(runs).toHaveLength(2); // original routine run + capture resume
    expect(runs.at(-1).prompt).toContain('The owner saved a login entry');
    expect(runs.at(-1).prompt).toContain('amazon.com');
    expect(runs.at(-1).prompt).not.toContain('test-password-1234');

    await h.server.app.close();
    store.close();
  });

  it('finalizes via the expiry resume at the end of the 30-minute window (ruling 2c)', async () => {
    const store = tempStore();
    const runner = midRunCaptureRunner(store);
    const h = harness(runner, store);
    const { taskId, waitId } = await parkedRoutineTask(h);
    runner.disarm();

    // Simulate the clock: the 30-minute background window lapses.
    store.db.prepare('UPDATE waits SET expires_at = ? WHERE id = ?').run(new Date(Date.now() - 1000).toISOString(), waitId);
    h.server.tick();
    await settle();

    expect(store.getWait(waitId).status).toBe('expired');
    expect(h.sse.some((entry) => entry.event === 'vault.resolved' && entry.data.outcome === 'expired')).toBe(true);
    // Nothing was saved; the polite resume run finalized the background task.
    expect(store.listVaultItems()).toHaveLength(0);
    const runs = store.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at').all(taskId) as any[];
    expect(runs).toHaveLength(2);
    expect(runs.at(-1).prompt).toBe(
      'No vault response arrived in time. Continue without the saved entry; decide whether to retry, ask the owner in chat, or stop. Do not pretend the entry exists.',
    );
    expect(store.getTask(taskId).status).toBe('done');
    const expired = store.listAudit().filter((row) => row.decision === 'expired').at(-1);
    expect(expired?.actor).toBe('system');
    expect(expired?.taskId).toBe(taskId);

    await h.server.app.close();
    store.close();
  });
});

describe('alias canonicalization (R-V-4, owner UAT)', () => {
  it('fulfills a login asked as email/password with no body site: spec site wins, autofill finds it', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const created = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in to Amazon',
      fields: ['email', 'password'],
      runId,
    });
    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { email: 'owner@example.com', password: 'test-password-1234' } },
    });
    expect(done.statusCode, done.payload).toBe(200);
    const item = h.store.getVaultItem(done.json().itemId);
    expect(item.kind).toBe('login');
    expect(item.site).toBe('amazon.com'); // injected from the request spec (body.site absent)
    expect(item.username_hint).toBe('owner@example.com'); // canonical username = the email value
    expect(JSON.parse(h.vault.map.get(item.credential_ref)!)).toEqual({
      username: 'owner@example.com',
      password: 'test-password-1234',
    });
    // The canonical blob is live for autofill: dot-boundary domain match finds it.
    const autofill = await h.server.app.inject({
      method: 'GET',
      url: '/internal/vault/login?domain=www.amazon.com',
      headers: DESKTOP,
    });
    expect(autofill.statusCode).toBe(200);
    expect(autofill.json().site).toBe('amazon.com');
    expect(autofill.json().username).toBe('owner@example.com');
    // Redaction pins unchanged: the submitted password lands nowhere it must not.
    expect(JSON.stringify(h.store.listAudit(500))).not.toContain('test-password-1234');

    await h.server.app.close();
    h.store.close();
  });

  it('canonicalizes card aliases (card_number/cvc/exp_month/exp_year/name_on_card)', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const created = await request(h.server, {
      kind: 'card',
      title: 'Card for checkout',
      fields: ['card_number', 'cvc', 'exp_month', 'exp_year', 'name_on_card'],
      runId,
    });
    const done = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${created.requestId}/fulfill`,
      headers: DESKTOP,
      payload: {
        values: { card_number: '4111111111111111', cvc: '999', exp_month: 12, exp_year: 2028, name_on_card: 'Test Owner' },
      },
    });
    expect(done.statusCode, done.payload).toBe(200);
    const item = h.store.getVaultItem(done.json().itemId);
    expect(item.card_last4).toBe('1111');
    expect(item.holder_name).toBe('Test Owner');
    expect(item.exp_month).toBe(12);
    expect(JSON.parse(h.vault.map.get(item.credential_ref)!).cvv).toBe('999');

    await h.server.app.close();
    h.store.close();
  });

  it('canonicalizes the address zip alias and keeps personal passthrough verbatim', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);
    const addressReq = await request(h.server, {
      kind: 'address',
      title: 'Delivery address',
      fields: ['street', 'city', 'zip', 'country'],
      runId,
    });
    const address = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${addressReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { street: 'Test Street', city: 'Helsinki', zip: '00100', country: 'Finland' } },
    });
    expect(address.statusCode, address.payload).toBe(200);
    expect(h.store.getOwnerAddress(address.json().itemId).postal_code).toBe('00100');

    // personal has no aliases: an `email` field stays a personal field, stored verbatim.
    const personalReq = await request(h.server, {
      kind: 'personal',
      title: 'Contact details',
      fields: ['email'],
      runId,
    });
    const personal = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${personalReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { label: 'Contact details', email: 'owner@example.com' } },
    });
    expect(personal.statusCode, personal.payload).toBe(200);
    expect(JSON.parse(h.store.getVaultItem(personal.json().itemId).fields_json)).toEqual({ email: 'owner@example.com' });

    await h.server.app.close();
    h.store.close();
  });

  it('errors name the canonical fields missing after alias folding', async () => {
    const h = harness();
    const { runId } = seedRun(h.store);

    // The request never asked for a required canonical field → the dispatch names it.
    const noPasswordReq = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in',
      fields: ['email'],
      runId,
    });
    const noPassword = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${noPasswordReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { email: 'owner@example.com' } },
    });
    expect(noPassword.statusCode).toBe(400);
    expect(noPassword.json().error).toBe('login needs password');

    // A requested field absent from the body still names the canonical field.
    const missingReq = await request(h.server, {
      kind: 'login',
      site: 'amazon.com',
      title: 'Log in again',
      fields: ['email', 'password'],
      runId,
    });
    const missing = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${missingReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { email: 'owner@example.com' } },
    });
    expect(missing.statusCode).toBe(400);
    expect(missing.json().error).toBe('missing field: password');

    // Both canonical fields missing at once.
    const bothReq = await request(h.server, { kind: 'login', site: 'amazon.com', title: 'Log in thrice', fields: [], runId });
    const both = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${bothReq.requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: {} },
    });
    expect(both.statusCode).toBe(400);
    expect(both.json().error).toBe('login needs username and password');

    // Neither spec.site nor body.site → the site gets its own message.
    const sitelessRun = seedRun(h.store);
    const sitelessReq = await h.server.app.inject({
      method: 'POST',
      url: '/internal/vault/request',
      headers: DESKTOP,
      payload: { kind: 'login', title: 'Log in somewhere', fields: ['email', 'password'], runId: sitelessRun.runId },
    });
    expect(sitelessReq.statusCode).toBe(200);
    const siteless = await h.server.app.inject({
      method: 'POST',
      url: `/vault/requests/${sitelessReq.json().requestId}/fulfill`,
      headers: DESKTOP,
      payload: { values: { email: 'owner@example.com', password: 'test-password-1234' } },
    });
    expect(siteless.statusCode).toBe(400);
    expect(siteless.json().error).toBe('login needs a site');
    expect(h.store.listVaultItems()).toHaveLength(0); // all four rejections left nothing

    await h.server.app.close();
    h.store.close();
  });
});
