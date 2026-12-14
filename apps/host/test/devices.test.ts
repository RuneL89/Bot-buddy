import { randomBytes } from 'node:crypto';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { PairingBroker, hashToken } from '../src/devices.js';
import { mascotPreviewsDir, resolveBaseMascotPath } from '../src/mascot-gen.js';
import { botsRoot } from '../src/paths.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import { buildTailnetApp } from '../src/tailnet.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-devices-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

/** A HostServer against a temp store with inert runner/google (nothing executes). */
function tempServer(store: Store): HostServer {
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
  // Map-backed vault stand-in: the vault-route tests below need real put/get/delete
  // semantics without spawning PowerShell DPAPI. Values are obviously-fake test strings.
  const map = new Map<string, string>();
  const vault = {
    put: (id: string, value: string) => {
      map.set(id, value);
      return id;
    },
    get: (id: string) => map.get(id),
    delete: (id: string) => {
      map.delete(id);
    },
    has: (id: string) => map.has(id),
  } as unknown as Vault;
  const server = new HostServer({
    store,
    runner: { cancel: () => undefined, cancelAll: () => undefined } as unknown as ZcodeRunner,
    policy,
    approvals,
    google: {} as unknown as GoogleConnector,
    vault,
    token: 'desktop-token',
  });
  return server;
}

function tailnetOf(server: HostServer, store: Store) {
  return buildTailnetApp({
    store,
    registerApi: (api) => (server as any).registerApiRoutes(api),
  });
}

const DESKTOP = { authorization: 'Bearer desktop-token' };

describe('pairing broker', () => {
  it('mints a code and claims it exactly once', () => {
    const store = tempStore();
    const broker = new PairingBroker(store);
    const offer = broker.mint('Pixel');
    expect(offer.code).toMatch(/^[A-Z2-9]{4}-[A-Z2-9]{4}$/);
    const { device, token } = broker.claim(offer.code, 'Pixel 9');
    expect(device.name).toBe('Pixel 9');
    expect(token).toMatch(/^[0-9a-f]{64}$/);
    expect(store.findDeviceByTokenHash(hashToken(token)).id).toBe(device.id);
    expect(() => broker.claim(offer.code)).toThrow(); // single use
    store.close();
  });

  it('rejects unknown and expired codes', () => {
    const store = tempStore();
    const broker = new PairingBroker(store);
    expect(() => broker.claim('ZZZZ-ZZZZ')).toThrow(/unknown/);
    const offer = broker.mint('Phone');
    (broker as any).offers.get(hashToken(offer.code)).expiresAt = Date.now() - 1;
    expect(() => broker.claim(offer.code)).toThrow(/expired/);
    store.close();
  });
});

describe('pairing HTTP flow', () => {
  it('desktop mints an offer; phone claims it on the tailnet listener', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    await tailnet.listen({ port: 0, host: '127.0.0.1' });
    // Mirror production state: the pair route needs a live tailnet target for the QR payload.
    (server as any).tailnetApp = tailnet;
    (server as any).tailnetIp = '127.0.0.1';

    const pairRes = await server.app.inject({
      method: 'POST',
      url: '/devices/pair',
      headers: DESKTOP,
      payload: { name: 'Pixel' },
    });
    expect(pairRes.statusCode).toBe(200);
    const pair = pairRes.json();
    expect(pair.payload).toContain(pair.code);

    // Pairing needs the desktop bearer on the loopback listener…
    const noAuth = await server.app.inject({ method: 'POST', url: '/devices/pair', payload: {} });
    expect(noAuth.statusCode).toBe(401);

    // …and the phone exchanges the code without any token (rate-limited exemption).
    const claimRes = await tailnet.inject({
      method: 'POST',
      url: '/devices/claim',
      payload: { code: pair.code, name: 'Pixel 9' },
    });
    expect(claimRes.statusCode).toBe(200);
    const { token } = claimRes.json();
    expect(token).toBeTruthy();

    const badClaim = await tailnet.inject({
      method: 'POST',
      url: '/devices/claim',
      payload: { code: 'AAAA-AAAA' },
    });
    expect(badClaim.statusCode).toBe(400);

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

describe('tailnet device auth', () => {
  it('accepts device tokens, rejects strangers, and blocks the internal surface', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);

    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    const ok = await tailnet.inject({ method: 'GET', url: '/state', headers });
    expect(ok.statusCode).toBe(200);

    const stranger = await tailnet.inject({ method: 'GET', url: '/state' });
    expect(stranger.statusCode).toBe(401);

    const wrongToken = await tailnet.inject({ method: 'GET', url: '/state', headers: { authorization: 'Bearer nope' } });
    expect(wrongToken.statusCode).toBe(401);

    // The internal surface (vault, Google tokens, hooks) never answers device clients.
    for (const url of ['/internal/vault/login?domain=x', '/internal/google/token', '/internal/hooks/status', '/hooks/whatever']) {
      const res = await tailnet.inject({ method: 'GET', url, headers });
      expect(res.statusCode, url).toBe(404);
    }

    // Owner-admin surfaces stay desktop-only.
    const admin = await tailnet.inject({ method: 'POST', url: '/settings/model.default', headers, payload: { value: 'x' } });
    expect(admin.statusCode).toBe(403);
    const pairOnTailnet = await tailnet.inject({ method: 'POST', url: '/devices/pair', headers, payload: {} });
    expect(pairOnTailnet.statusCode).toBe(403);
    const revokeOnTailnet = await tailnet.inject({ method: 'DELETE', url: `/devices/${device.id}`, headers });
    expect(revokeOnTailnet.statusCode).toBe(403);

    // Revocation kills access immediately.
    store.revokeDevice(device.id);
    const revoked = await tailnet.inject({ method: 'GET', url: '/state', headers });
    expect(revoked.statusCode).toBe(401);

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

describe('phone-origin runs', () => {
  it('tags runs created from device chats with origin=phone', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);

    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const res = await tailnet.inject({
      method: 'POST',
      url: '/chat',
      headers,
      payload: { text: 'brief me' },
    });
    expect(res.statusCode).toBe(200);
    const { runId } = res.json();
    // The stub runner cannot execute; the run row still records the origin.
    await new Promise((resolve) => setTimeout(resolve, 60));
    expect(store.getRun(runId).origin).toBe('phone');

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

describe('approval lifetime', () => {
  it('phone-origin cards never expire; routine-origin cards keep the 30-minute clock', async () => {
    const store = tempStore();
    const policy = new PolicyEngine(store);
    const approvals = new ApprovalManager(store, policy, new EventEmitter());

    const ask = async (origin: string): Promise<any> => {
      const pending = approvals.authorize({
        toolName: 'botbuddy-gmail__send',
        input: { to: 'x@example.com' },
        botId: 'bot_x',
        origin: origin as any,
      });
      // The card row exists before the (80s) hook wait; assert, then deny to unwind.
      await new Promise((resolve) => setTimeout(resolve, 40));
      const row = store.listApprovals('pending').at(-1);
      expect(row.origin).toBe(origin);
      approvals.decide(row.id, 'deny', 'once', 'test cleanup');
      const result = await pending;
      expect(result.decision).toBe('deny');
      return row;
    };

    const phoneRow = await ask('phone');
    expect(phoneRow.expires_at ?? null).toBeNull();

    const routineRow = await ask('routine');
    expect(routineRow.expires_at).toBeTruthy();
    expect(Date.parse(routineRow.expires_at) - Date.now()).toBeGreaterThan(25 * 60_000);

    const chatRow = await ask('chat');
    expect(chatRow.expires_at ?? null).toBeNull();

    store.close();
  });
});

// HW-12 (docs/VAULT_PLAN.md §5, D-V5): the eleven vault/addresses device admissions.
// Each rule below gets a positive (admitted, handler answers) and a negative (a near-miss
// method or path that the regex must NOT admit → 403 from the allowlist, never the handler).
describe('vault + addresses device routes (HW-12)', () => {
  it('admits each new rule exactly once and keeps near-misses at 403', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    // Seed one login item through the device itself (rule 2), then exercise the rest.
    const created = await tailnet.inject({
      method: 'POST',
      url: '/vault/items',
      headers,
      payload: { kind: 'login', site: 'example.com', username: 'owner@example.com', password: 'test-password-1234' },
    });
    expect(created.statusCode).toBe(201);
    const itemId = created.json().id as string;

    // 1-5: vault manager CRUD + reveal.
    expect((await tailnet.inject({ method: 'GET', url: '/vault/items', headers })).statusCode).toBe(200);
    expect((await tailnet.inject({ method: 'PUT', url: `/vault/items/${itemId}`, headers, payload: { label: 'L' } })).statusCode).toBe(200);
    const reveal = await tailnet.inject({ method: 'POST', url: `/vault/items/${itemId}/reveal`, headers });
    expect(reveal.statusCode).toBe(200);
    expect(reveal.json()).toEqual({ username: 'owner@example.com', password: 'test-password-1234' });
    expect((await tailnet.inject({ method: 'DELETE', url: `/vault/${itemId}`, headers })).json()).toEqual({ ok: true });

    // 6-8: capture — the W2 routes answer for real (the allowlist admits exactly these
    // three; /internal/vault/request stays hard-404 in the AC-2 test below). The phone
    // sees the pending list (masked, field NAMES only), then answers fulfill/deny.
    const bot = store.createBot({ slug: 'capture-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'capture');
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'guarded', prompt: 'p' });
    const mkRequest = async (title: string) => {
      const res = await server.app.inject({
        method: 'POST',
        url: '/internal/vault/request',
        headers: DESKTOP,
        payload: { kind: 'login', site: 'amazon.com', title, fields: ['username', 'password'], runId: run.id },
      });
      expect(res.statusCode).toBe(200);
      return res.json().requestId as string;
    };
    const fulfillMe = await mkRequest('Log in to Amazon');
    const denyMe = await mkRequest('Save a login too');

    const pending = await tailnet.inject({ method: 'GET', url: '/vault/requests', headers });
    expect(pending.statusCode).toBe(200);
    const pendingList = pending.json();
    expect(pendingList).toHaveLength(2);
    for (const entry of pendingList) {
      expect(Object.keys(entry).sort()).toEqual([
        'createdAt', 'expiresAt', 'fields', 'kind', 'origin', 'requestId', 'runId', 'site', 'taskId', 'title',
      ]);
      expect(entry.kind).toBe('login');
      expect(entry.fields).toEqual(['username', 'password']);
      expect(entry.origin).toBe('chat');
      expect(entry.expiresAt).toBeNull();
    }

    const fulfilled = await tailnet.inject({
      method: 'POST',
      url: `/vault/requests/${fulfillMe}/fulfill`,
      headers,
      payload: { values: { username: 'owner@example.com', password: 'test-password-1234' } },
    });
    expect(fulfilled.statusCode).toBe(200);
    expect(fulfilled.json().ok).toBe(true);
    const savedItem = store.getVaultItem(fulfilled.json().itemId);
    expect(savedItem.site).toBe('amazon.com');
    const fulfillAudit = store.listAudit().find((row) => row.decision === 'vault_add');
    expect(fulfillAudit?.actor).toBe(`phone:${device.id}`); // D-V14
    // Redaction pin: the submitted password landed in NO audit row, wait row or message.
    expect(JSON.stringify(store.listAudit(500))).not.toContain('test-password-1234');
    expect(JSON.stringify(store.getWait(fulfillMe))).not.toContain('test-password-1234');
    expect(JSON.stringify(store.listMessages(session.id))).not.toContain('test-password-1234');

    const denied = await tailnet.inject({ method: 'POST', url: `/vault/requests/${denyMe}/deny`, headers, payload: {} });
    expect(denied.statusCode).toBe(200);
    expect(denied.json().ok).toBe(true);
    expect(store.listAudit().filter((row) => row.decision === 'deny').at(-1)?.actor).toBe(`phone:${device.id}`);

    // Unknown request id → the handler's 404 (the route itself is admitted).
    const unknownRequest = await tailnet.inject({
      method: 'POST',
      url: '/vault/requests/wt_missing/fulfill',
      headers,
      payload: { values: {} },
    });
    expect(unknownRequest.statusCode).toBe(404);

    // 9-11: full address parity.
    expect((await tailnet.inject({ method: 'GET', url: '/addresses', headers })).statusCode).toBe(200);
    const address = await tailnet.inject({ method: 'POST', url: '/addresses', headers, payload: { label: 'Home' } });
    expect(address.statusCode).toBe(200);
    const addressId = address.json().id as string;
    expect((await tailnet.inject({ method: 'PUT', url: `/addresses/${addressId}`, headers, payload: { city: 'Espoo' } })).statusCode).toBe(200);
    expect((await tailnet.inject({ method: 'DELETE', url: `/addresses/${addressId}`, headers })).statusCode).toBe(200);

    // Near-misses: every one of these must die at the allowlist (403), not reach a handler.
    const refused: Array<[string, string]> = [
      ['GET', '/vault/items/some-id'], // no single-item GET is admitted (reveal is POST-only)
      ['PATCH', '/vault/items'],
      ['PUT', '/vault/items'],
      ['GET', '/vault/items/some-id/reveal'],
      ['POST', '/vault/items/some-id/reveal/extra'],
      ['DELETE', '/vault/some-id/extra'],
      ['GET', '/vault/requests/some-id'],
      ['POST', '/vault/requests'],
      ['GET', '/vault/requests/some-id/fulfill'],
      ['GET', '/vault/requests/some-id/deny'],
      ['GET', '/addresses/some-id'],
      ['PUT', '/addresses'],
      ['DELETE', '/addresses'],
      ['POST', '/addresses/some-id'],
    ];
    for (const [method, url] of refused) {
      const res = await tailnet.inject({ method, url, headers, payload: {} });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
    }

    // Desktop-only surfaces stay desktop-only. (HW-20, docs/SKILLS_PHONE_PLAN.md §3.2:
    // GET/PUT /bots/:id/tools, GET /zcode/mcp and GET /skills moved OUT of this list into
    // the named migration below — they are now device-admitted with per-rule tests.)
    for (const [method, url] of [
      ['GET', '/vault/cards'],
      ['POST', '/vault/cards'],
      ['GET', '/vault/logins'],
      ['POST', '/vault/logins'],
    ] as Array<[string, string]>) {
      const res = await tailnet.inject({ method, url, headers, payload: method === 'GET' ? undefined : {} });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
    }

    await server.app.close();
    await tailnet.close();
    store.close();
  });

  it('keeps every /internal/* surface hard-404 for device tokens (AC-2)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    for (const [method, url] of [
      ['GET', '/internal/vault/login?domain=example.com'],
      ['GET', '/internal/vault/card'],
      ['GET', '/internal/addresses'],
      ['POST', '/internal/vault/request'],
      ['POST', '/internal/payments/token'],
      ['GET', '/internal/waits'],
    ] as Array<[string, string]>) {
      const res = await tailnet.inject({ method, url, headers, payload: method === 'GET' ? undefined : {} });
      expect(res.statusCode, `${method} ${url}`).toBe(404);
    }

    await server.app.close();
    await tailnet.close();
    store.close();
  });

  it('resolves a stray DELETE /vault/items as the legacy no-op {ok:true} (AC-3)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    // The single-segment delete rule passes the allowlist; the DELETE /vault/:id handler
    // finds no vlt-* row for "items"/"requests" and answers the historical no-op — not a 404.
    const strayItems = await tailnet.inject({ method: 'DELETE', url: '/vault/items', headers });
    expect(strayItems.statusCode).toBe(200);
    expect(strayItems.json()).toEqual({ ok: true });
    const strayRequests = await tailnet.inject({ method: 'DELETE', url: '/vault/requests', headers });
    expect(strayRequests.statusCode).toBe(200);
    expect(strayRequests.json()).toEqual({ ok: true });
    // Two-segment paths still cannot pass (the rule matches one segment only).
    expect((await tailnet.inject({ method: 'DELETE', url: '/vault/items/some-id', headers })).statusCode).toBe(403);

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

// HW-20/HW-21 (docs/SKILLS_PHONE_PLAN.md §3.2–§3.4): the six skills/plugins device
// admissions — five reads + the ONE write (PUT /bots/:id/tools, full-list replace,
// <=200 entries, audited `permission` with device attribution). The four assertions that
// used to pin these routes inside the "Desktop-only surfaces" 403 list above were
// migrated into these positives as a named, reviewable test change (contract §3.2 note).
describe('skills + plugins device routes (HW-20/HW-21)', () => {
  it('admits each of the six rules and keeps every near-miss at the allowlist (403)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const bot = store.createBot({ slug: 'toggle-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });

    // Rule 1: GET /skills — bare array (the phone renders name + description only).
    const skills = await tailnet.inject({ method: 'GET', url: '/skills', headers });
    expect(skills.statusCode).toBe(200);
    expect(Array.isArray(skills.json())).toBe(true);

    // Rule 2: GET /zcode/mcp — { servers }; env key NAMES only, never values (AC-SP-5).
    const mcp = await tailnet.inject({ method: 'GET', url: '/zcode/mcp', headers });
    expect(mcp.statusCode).toBe(200);
    expect(Array.isArray(mcp.json().servers)).toBe(true);
    for (const entry of mcp.json().servers as any[]) {
      expect(Object.keys(entry).sort()).toEqual(['args', 'botbuddy', 'command', 'envKeys', 'name']);
      expect(Array.isArray(entry.envKeys)).toBe(true);
    }

    // Rule 3: GET /zcode/plugins — { installed, marketplaces }.
    const plugins = await tailnet.inject({ method: 'GET', url: '/zcode/plugins', headers });
    expect(plugins.statusCode).toBe(200);
    expect(Array.isArray(plugins.json().installed)).toBe(true);
    expect(Array.isArray(plugins.json().marketplaces)).toBe(true);

    // Rule 4: GET /zcode/plugins/available — the marketplace id travels in the query
    // string, which the matcher strips, so the bare path passes; an unknown marketplace
    // gets the route's own 400, which proves allowlist passage (a refusal would be 403).
    const available = await tailnet.inject({
      method: 'GET',
      url: '/zcode/plugins/available?marketplace=not-a-cached-marketplace',
      headers,
    });
    expect(available.statusCode).toBe(400);

    // Rule 5: GET /bots/:id/tools — the seeded bot's current disabled list.
    const getTools = await tailnet.inject({ method: 'GET', url: `/bots/${bot.id}/tools`, headers });
    expect(getTools.statusCode).toBe(200);
    expect(getTools.json()).toEqual({ disabledTools: [] });

    // Rule 6: PUT /bots/:id/tools — full-list replace, audited `permission` with device
    // attribution (HW-21/D-SP-3: the route used to hardcode actor 'owner').
    const putTools = await tailnet.inject({
      method: 'PUT',
      url: `/bots/${bot.id}/tools`,
      headers,
      payload: { disabledTools: ['mcp__wordcraft', 'some_non_server_entry'] },
    });
    expect(putTools.statusCode).toBe(200);
    expect(putTools.json()).toEqual({ disabledTools: ['mcp__wordcraft', 'some_non_server_entry'] });
    expect(store.getBotDisabledTools(bot.id)).toEqual(['mcp__wordcraft', 'some_non_server_entry']);
    // listAudit is newest-first (ORDER BY rowid DESC) — [0] is the row this PUT appended.
    const deviceAudit = store.listAudit().filter((row) => row.decision === 'permission')[0];
    expect(deviceAudit?.actor).toBe(`phone:${device.id}`); // D-SP-3/D-V14
    expect(deviceAudit?.resultSummary).toContain('mcp__wordcraft');
    expect(deviceAudit?.resultSummary).toContain('some_non_server_entry');

    // HW-21 acceptance: a desktop-bearer PUT on loopback (no device header) audits 'owner'.
    const desktopPut = await server.app.inject({
      method: 'PUT',
      url: `/bots/${bot.id}/tools`,
      headers: DESKTOP,
      payload: { disabledTools: ['mcp__gridcraft'] },
    });
    expect(desktopPut.statusCode).toBe(200);
    const ownerAudit = store.listAudit().filter((row) => row.decision === 'permission')[0];
    expect(ownerAudit?.actor).toBe('owner');

    // Near-misses: every one dies at the allowlist (403), never at a handler — no write
    // verb on this surface is device-admitted beyond the one tools PUT (AC-SP-1).
    const refused: Array<[string, string]> = [
      // skills: authoring stays desktop-only
      ['POST', '/skills'],
      ['DELETE', '/skills/skill_1'],
      // mcp: add/remove and single-server reads stay desktop-only
      ['POST', '/zcode/mcp'],
      ['DELETE', '/zcode/mcp/wordcraft'],
      ['GET', '/zcode/mcp/wordcraft'],
      // plugins: install/toggle/marketplace-add stay desktop-only; no trailing segments
      ['POST', '/zcode/plugins'],
      ['POST', '/zcode/plugins/marketplace'],
      ['POST', '/zcode/plugins/install'],
      ['POST', '/zcode/plugins/toggle'],
      ['GET', '/zcode/plugins/available/extra'],
      // tools: the write is method- and path-pinned (bare /tools only)
      ['GET', `/bots/${bot.id}/tools/extra`],
      ['PUT', `/bots/${bot.id}/tools/extra`],
      ['POST', `/bots/${bot.id}/tools`],
      ['DELETE', `/bots/${bot.id}/tools`],
    ];
    for (const [method, url] of refused) {
      const res = await tailnet.inject({ method, url, headers, payload: method === 'GET' ? undefined : {} });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
    }

    await server.app.close();
    await tailnet.close();
    store.close();
  });

  // D-SP-2 / AC-SP-3 (orchestrator ruling R-SP-2): the host ACCEPTS a device PUT whose
  // list contains a stored payment-family entry — 200, persisted verbatim, no 400
  // refusal (desktop parity: the desktop must be able to re-send such a list; the phone
  // renders it loud with re-enable on next pull). Pure-subtraction invariant: the list
  // reaches spawn only as --disallowed-tools, so a disabled tool can never be
  // auto-allowed — the A5 policy engine, not this list, keeps payments carded, and
  // payments.test.ts stays green.
  it('accepts a stored payment tool entry verbatim (200; subtract-only at spawn)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const bot = store.createBot({ slug: 'payment-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });

    const put = await tailnet.inject({
      method: 'PUT',
      url: `/bots/${bot.id}/tools`,
      headers,
      payload: { disabledTools: ['mcp__botbuddy-browser__pay_with_saved_card', 'mcp__wordcraft'] },
    });
    expect(put.statusCode).toBe(200);

    // Persisted verbatim — a stored payment entry survives; it is never silently dropped.
    const get = await tailnet.inject({ method: 'GET', url: `/bots/${bot.id}/tools`, headers });
    expect(get.statusCode).toBe(200);
    expect(get.json()).toEqual({ disabledTools: ['mcp__botbuddy-browser__pay_with_saved_card', 'mcp__wordcraft'] });
    // Audit carries tool names only — no tokens, no secrets (AC-SP-5).
    const audit = store.listAudit().filter((row) => row.decision === 'permission')[0];
    expect(audit?.actor).toBe(`phone:${device.id}`);
    expect(audit?.resultSummary).toContain('pay_with_saved_card');

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

// Final-answer classification (owner-review list 2026-12-13,
// docs/ANSWER_CLASSIFIER_PLAN.md §4): the ONE new tailnet rule GET /runs/:id/classification.
// The positive case below rides the cache-hit path only (saveRunClassification first), so
// the provider config is never read and this file needs no BOTBUDDY_ZCODE_DIR fixture.
describe('run classification device route (HW-26)', () => {
  function seedClassifiedRun(store: Store) {
    const bot = store.createBot({ slug: 'classify-bot', name: 'Buddy', workspacePath: 'C:\\tmp' });
    const session = store.createSession(bot.id, 'Classify');
    const run = store.createRun({ sessionId: session.id, botId: bot.id, mode: 'chat', prompt: 'test request' });
    store.updateRun(run.id, { status: 'completed', endedAt: new Date().toISOString() });
    const row1 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'first' });
    const row2 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'second' });
    const row3 = store.insertMessage({ sessionId: session.id, role: 'assistant', content: 'third' });
    for (const row of [row1, row2, row3]) store.updateMessage(row.id, row.content, false);
    return { runId: run.id, rows: [row1, row2, row3] };
  }

  it('admits the cache-hit positive with the exact ready shape (messageId-keyed, rowid order)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const { runId, rows } = seedClassifiedRun(store);

    store.saveRunClassification(
      runId,
      [
        { messageId: rows[0].id, label: 'progress' },
        { messageId: rows[1].id, label: 'answer' },
        { messageId: rows[2].id, label: 'answer' },
      ],
      'prov-a/m1',
    );

    const res = await tailnet.inject({ method: 'GET', url: `/runs/${runId}/classification`, headers });
    expect(res.statusCode).toBe(200);
    const body = res.json();
    expect(Object.keys(body).sort()).toEqual(['cached', 'labels', 'model', 'status']);
    expect(body.status).toBe('ready');
    expect(body.cached).toBe(true);
    expect(body.model).toBe('prov-a/m1');
    // Rowid order preserved; keyed by messageId only — no `n` indices anywhere.
    expect(body.labels).toEqual([
      { messageId: rows[0].id, label: 'progress' },
      { messageId: rows[1].id, label: 'answer' },
      { messageId: rows[2].id, label: 'answer' },
    ]);
    for (const entry of body.labels as any[]) {
      expect(Object.keys(entry).sort()).toEqual(['label', 'messageId']);
    }

    // Bare-id regression pin: the pre-existing bare-id rule stays unbroken.
    const bare = await tailnet.inject({ method: 'GET', url: `/runs/${runId}`, headers });
    expect(bare.statusCode).toBe(200);

    // Query-string pin: the matcher strips it before testing.
    const withQuery = await tailnet.inject({
      method: 'GET',
      url: `/runs/${runId}/classification?x=1`,
      headers,
    });
    expect(withQuery.statusCode).toBe(200);
    expect(withQuery.json().status).toBe('ready');

    await server.app.close();
    await tailnet.close();
    store.close();
  });

  it('holds every near-miss at the allowlist (403), never at a handler', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const { runId } = seedClassifiedRun(store);

    const refused: Array<[string, string]> = [
      ['POST', `/runs/${runId}/classification`],
      ['PUT', `/runs/${runId}/classification`],
      ['DELETE', `/runs/${runId}/classification`],
      ['GET', `/runs/${runId}/classification/extra`],
      ['GET', `/runs/${runId}/events`],
      ['GET', `/runs/${runId}/labels`],
    ];
    for (const [method, url] of refused) {
      const res = await tailnet.inject({ method, url, headers });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
    }

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

// Multi-bot system (owner-review list 2026-12-13, docs/MULTI_BOT_PLAN.md §4, HW-28/HW-29):
// full Desktop + Phone parity for bot inventory, CRUD, AI setup wizard, ArtCraft mascot
// preview/regeneration, and workspace files. POST /bots on phone always derives botsRoot/<slug>
// server-side; POST /bots/:id/open-folder stays desktop-only (403).
describe('multi-bot device routes (HW-28/HW-29)', () => {
  function multipartFile(filename: string, content: string, contentType = 'text/plain') {
    const boundary = '----BotBuddyMultiBotTestBoundary';
    const payload = Buffer.from(
      `--${boundary}\r\n` +
        `Content-Disposition: form-data; name="file"; filename="${filename}"\r\n` +
        `Content-Type: ${contentType}\r\n\r\n` +
        `${content}\r\n` +
        `--${boundary}--\r\n`,
      'utf8',
    );
    return { contentType: `multipart/form-data; boundary=${boundary}`, payload };
  }

  it('admits every multi-bot tailnet rule, enforces botsRoot derivation, and attributes phone:<device-id>', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    const slug = `phone-bot-${randomBytes(4).toString('hex')}`;
    const slugNoHeader = `phone-bot-nh-${randomBytes(4).toString('hex')}`;
    const previewJobId = randomBytes(10).toString('hex');
    const previewFile = path.join(mascotPreviewsDir(), `${previewJobId}.png`);
    const createdPaths: string[] = [];

    try {
      // 1. POST /bots — phone ignores a custom workspacePath outside botsRoot and derives botsRoot/<slug>.
      const outsidePath = path.join(os.tmpdir(), 'outside-phone-bot-attempt');
      const createRes = await tailnet.inject({
        method: 'POST',
        url: '/bots',
        headers,
        payload: {
          name: 'Travel Planner',
          slug,
          tagline: 'Plans itineraries',
          model: 'deepseek/deepseek-chat',
          workspacePath: outsidePath,
          personalityMd: '# Travel Planner\nWarm and concise.\n',
          purposeMd: '# Purpose\nPlan weekend trips.\n',
        },
      });
      expect(createRes.statusCode).toBe(201);
      const created = createRes.json();
      createdPaths.push(created.workspace_path);
      expect(path.resolve(created.workspace_path)).toBe(path.resolve(path.join(botsRoot, created.slug)));
      expect(created.workspace_path).not.toBe(outsidePath);
      expect(existsSync(outsidePath)).toBe(false);
      expect(existsSync(path.join(created.workspace_path, '.botbuddy-bot'))).toBe(true);

      const createAudit = store.listAudit(10).find((a) => a.botId === created.id && a.resultSummary?.includes('bot created'));
      expect(createAudit?.actor).toBe(`phone:${device.id}`);

      // Verify phone POST /bots WITHOUT X-BB-Device still enforces botsRoot & device actor via req.device.
      const createNoHeader = await tailnet.inject({
        method: 'POST',
        url: '/bots',
        headers: { authorization: 'Bearer devtoken' },
        payload: {
          name: 'No Header Bot',
          slug: slugNoHeader,
          model: 'deepseek/deepseek-chat',
          workspacePath: outsidePath,
        },
      });
      expect(createNoHeader.statusCode).toBe(201);
      const createdNh = createNoHeader.json();
      createdPaths.push(createdNh.workspace_path);
      expect(path.resolve(createdNh.workspace_path)).toBe(path.resolve(path.join(botsRoot, createdNh.slug)));
      const nhAudit = store.listAudit(10).find((a) => a.botId === createdNh.id && a.resultSummary?.includes('bot created'));
      expect(nhAudit?.actor).toBe(`phone:${device.id}`);

      // 2. GET /bots
      const listRes = await tailnet.inject({ method: 'GET', url: '/bots', headers });
      expect(listRes.statusCode).toBe(200);
      expect((listRes.json() as any[]).some((b) => b.id === created.id)).toBe(true);

      // 3. GET /bots/:id
      const getRes = await tailnet.inject({ method: 'GET', url: `/bots/${created.id}`, headers });
      expect(getRes.statusCode).toBe(200);
      expect(getRes.json().personalityMd).toContain('Warm and concise.');
      expect(getRes.json().purposeMd).toContain('Plan weekend trips.');

      // 4. PUT /bots/:id — updates disk docs and attributes phone:<device-id>
      const putRes = await tailnet.inject({
        method: 'PUT',
        url: `/bots/${created.id}`,
        headers,
        payload: {
          tagline: 'Weekend trip specialist',
          personalityMd: '# Travel Planner\nUpbeat and practical.\n',
        },
      });
      expect(putRes.statusCode).toBe(200);
      expect(putRes.json().tagline).toBe('Weekend trip specialist');
      expect(putRes.json().personalityMd).toContain('Upbeat and practical.');
      const updateAudit = store.listAudit(10).find((a) => a.botId === created.id && a.resultSummary?.includes('bot updated'));
      expect(updateAudit?.actor).toBe(`phone:${device.id}`);

      // 5-7. Wizard routes: POST /bots/wizard/questions, /draft, /mascot (400 validation proves admission without network/CLI).
      const qRes = await tailnet.inject({
        method: 'POST',
        url: '/bots/wizard/questions',
        headers,
        payload: { pitch: '' },
      });
      expect(qRes.statusCode).toBe(400);

      const dRes = await tailnet.inject({
        method: 'POST',
        url: '/bots/wizard/draft',
        headers,
        payload: { pitch: '' },
      });
      expect(dRes.statusCode).toBe(400);

      const mRes = await tailnet.inject({
        method: 'POST',
        url: '/bots/wizard/mascot',
        headers,
        payload: { name: '' },
      });
      expect(mRes.statusCode).toBe(400);

      // 8. GET /bots/wizard/mascot/:jobId (valid 16-32 hex id admitted -> 200 image/png).
      const basePng = readFileSync(resolveBaseMascotPath());
      writeFileSync(previewFile, basePng);
      const previewRes = await tailnet.inject({
        method: 'GET',
        url: `/bots/wizard/mascot/${previewJobId}`,
        headers,
      });
      expect(previewRes.statusCode).toBe(200);
      expect(previewRes.headers['content-type']).toContain('image/png');
      expect(previewRes.rawPayload.subarray(0, 8).equals(basePng.subarray(0, 8))).toBe(true);

      // 9. GET /bots/:id/avatar (404 when absent, 200 image/png when present).
      const noAvatar = await tailnet.inject({ method: 'GET', url: `/bots/${created.id}/avatar`, headers });
      expect(noAvatar.statusCode).toBe(404);
      writeFileSync(path.join(created.workspace_path, 'avatar.png'), basePng);
      const hasAvatar = await tailnet.inject({ method: 'GET', url: `/bots/${created.id}/avatar`, headers });
      expect(hasAvatar.statusCode).toBe(200);
      expect(hasAvatar.headers['content-type']).toContain('image/png');

      // 10. POST /bots/:id/avatar/generate (400 on bad model proves admission without spawning runner).
      const genAvatar = await tailnet.inject({
        method: 'POST',
        url: `/bots/${created.id}/avatar/generate`,
        headers,
        payload: { model: 'not-a-valid-ref' },
      });
      expect(genAvatar.statusCode).toBe(400);

      // 11-14. Workspace files: POST / GET / download / DELETE /bots/:id/files.
      const mp = multipartFile('itinerary.txt', 'Day 1: Helsinki');
      const uploadRes = await tailnet.inject({
        method: 'POST',
        url: `/bots/${created.id}/files`,
        headers: { ...headers, 'content-type': mp.contentType },
        payload: mp.payload,
      });
      expect(uploadRes.statusCode).toBe(200);
      expect(uploadRes.json().ok).toBe(true);
      expect(uploadRes.json().files).toEqual([{ name: 'itinerary.txt', size: 15, folder: 'files' }]);

      const listFiles = await tailnet.inject({ method: 'GET', url: `/bots/${created.id}/files`, headers });
      expect(listFiles.statusCode).toBe(200);
      expect((listFiles.json().files as any[]).some((f) => f.folder === 'files' && f.name === 'itinerary.txt')).toBe(true);

      const dlRes = await tailnet.inject({
        method: 'GET',
        url: `/bots/${created.id}/files/download?folder=files&name=itinerary.txt`,
        headers,
      });
      expect(dlRes.statusCode).toBe(200);
      expect(dlRes.body).toBe('Day 1: Helsinki');

      const delFileRes = await tailnet.inject({
        method: 'DELETE',
        url: `/bots/${created.id}/files?folder=files&name=itinerary.txt`,
        headers,
      });
      expect(delFileRes.statusCode).toBe(200);
      expect(delFileRes.json()).toEqual({ ok: true });

      // 15. DELETE /bots/:id — deletes DB rows + workspace folder, attributes phone:<device-id>.
      const delRes = await tailnet.inject({ method: 'DELETE', url: `/bots/${created.id}`, headers });
      expect(delRes.statusCode).toBe(200);
      expect(delRes.json()).toEqual({ ok: true, deletedId: created.id });
      expect(existsSync(created.workspace_path)).toBe(false);
      const deleteAudit = store.listAudit(10).find((a) => a.botId === created.id && a.resultSummary?.includes('bot deleted'));
      expect(deleteAudit?.actor).toBe(`phone:${device.id}`);

      // Clean up the second bot through the route too.
      expect((await tailnet.inject({ method: 'DELETE', url: `/bots/${createdNh.id}`, headers })).statusCode).toBe(200);
    } finally {
      rmSync(previewFile, { force: true });
      for (const dir of createdPaths) {
        if (dir && existsSync(dir)) rmSync(dir, { recursive: true, force: true });
      }
      await server.app.close();
      await tailnet.close();
      store.close();
    }
  });

  it('refuses desktop-only open-folder and every multi-bot near-miss at the allowlist (403)', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const bot = store.createBot({ slug: 'near-miss-bot', name: 'Helper', workspacePath: 'C:\\tmp\\near-miss' });

    const refused: Array<[string, string]> = [
      ['POST', `/bots/${bot.id}/open-folder`],
      ['DELETE', '/bots'],
      ['PUT', '/bots'],
      ['GET', '/bots/wizard/mascot/not-hex'],
      ['GET', '/bots/wizard/mascot/deadbeef'], // too short (<16 hex chars)
      ['GET', '/bots/wizard/mascot/0123456789abcdef0123/extra'],
      ['GET', '/bots/wizard/questions'],
      ['GET', '/bots/wizard/draft'],
      ['GET', `/bots/${bot.id}/files/extra`],
      ['POST', `/bots/${bot.id}/avatar/extra`],
      ['DELETE', `/bots/${bot.id}/avatar`],
      ['PUT', `/bots/${bot.id}/files`],
    ];
    for (const [method, url] of refused) {
      const res = await tailnet.inject({
        method,
        url,
        headers,
        payload: method === 'GET' || method === 'DELETE' ? undefined : {},
      });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
    }

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

// Approval rules (owner-review list 2026-12-14, docs/APPROVAL_POLICY_PLAN.md §4):
// GET/POST/DELETE /rules for the phone's Hub ▸ Approval rules screen.
describe('approval rules device routes (D-AP-11)', () => {
  it('admits GET/POST/DELETE /rules, attributes phone:<device-id>, and keeps near-misses at 403', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = tailnetOf(server, store);
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const bot = store.createBot({
      slug: 'rules-phone-bot',
      name: 'Phone Rules Bot',
      workspacePath: 'C:\tmp\rules-phone',
    });

    // GET /rules — empty array.
    const getRes = await tailnet.inject({ method: 'GET', url: '/rules', headers });
    expect(getRes.statusCode).toBe(200);
    expect(getRes.json()).toEqual([]);

    // POST /rules via the phone — audited as phone:<device-id>.
    const postRes = await tailnet.inject({
      method: 'POST',
      url: '/rules',
      headers,
      payload: {
        scope: 'bot',
        botId: bot.id,
        effect: 'allow',
        match: { tool: 'Bash', recipient: 'a@x.com' },
        label: 'Allow Bash to a@x.com',
      },
    });
    expect(postRes.statusCode).toBe(200);
    const created = postRes.json();
    expect(created.botId).toBe(bot.id);
    expect(created.botName).toBe('Phone Rules Bot');
    expect(created.label).toBe('Allow Bash to a@x.com');
    expect(created.match).toEqual({ tool: 'Bash', recipient: 'a@x.com' });
    expect(created.source).toBe('user');
    const addAudit = store.listAudit(10).find((row) => row.resultSummary === 'rule added: Allow Bash to a@x.com');
    expect(addAudit?.actor).toBe(`phone:${device.id}`);

    // GET /rules shows the created rule.
    const listRes = await tailnet.inject({ method: 'GET', url: '/rules', headers });
    expect(listRes.statusCode).toBe(200);
    expect((listRes.json() as any[]).some((row) => row.id === created.id)).toBe(true);

    // DELETE /rules/:id via the phone — audited as phone:<device-id>.
    const delRes = await tailnet.inject({ method: 'DELETE', url: `/rules/${created.id}`, headers });
    expect(delRes.statusCode).toBe(200);
    expect(delRes.json()).toEqual({ ok: true });
    const delAudit = store.listAudit(10).find((row) => row.resultSummary === 'rule deleted: Allow Bash to a@x.com');
    expect(delAudit?.actor).toBe(`phone:${device.id}`);

    // Desktop bearer on loopback stays 'owner' for the same routes.
    const ownerPost = await server.app.inject({
      method: 'POST',
      url: '/rules',
      headers: DESKTOP,
      payload: { scope: 'global', effect: 'ask', match: { tool: 'Write' } },
    });
    expect(ownerPost.statusCode).toBe(200);
    const ownerAudit = store.listAudit(10).find((row) => row.resultSummary === 'rule added: Ask first: tool Write');
    expect(ownerAudit?.actor).toBe('owner');

    // Near-misses die at the allowlist (403), never at a handler.
    const refused: Array<[string, string]> = [
      ['PUT', '/rules'],
      ['PATCH', '/rules'],
      ['GET', '/rules/x'],
      ['GET', '/rules/extra/path'],
      ['POST', `/rules/${created.id}`],
      ['DELETE', '/rules/a/b'],
      ['PUT', `/rules/${created.id}`],
    ];
    for (const [method, url] of refused) {
      const res = await tailnet.inject({
        method,
        url,
        headers,
        payload: method === 'GET' || method === 'DELETE' ? undefined : {},
      });
      expect(res.statusCode, `${method} ${url}`).toBe(403);
    }

    // /internal/* remains hard-404 for device tokens.
    const internalProbes: Array<[string, string]> = [
      ['GET', '/internal/hooks/status'],
      ['POST', '/internal/hooks/pretooluse'],
      ['GET', '/internal/rules'],
    ];
    for (const [method, url] of internalProbes) {
      const res = await tailnet.inject({
        method,
        url,
        headers,
        payload: method === 'POST' ? {} : undefined,
      });
      expect(res.statusCode, `${method} ${url}`).toBe(404);
    }

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});
