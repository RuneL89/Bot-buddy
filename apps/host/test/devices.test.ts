import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { PairingBroker, hashToken } from '../src/devices.js';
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

    // Desktop-only surfaces stay desktop-only.
    for (const [method, url] of [
      ['GET', '/vault/cards'],
      ['POST', '/vault/cards'],
      ['GET', '/vault/logins'],
      ['POST', '/vault/logins'],
      ['GET', `/bots/${device.id}/tools`],
      ['PUT', `/bots/${device.id}/tools`],
      ['GET', '/zcode/mcp'],
      ['GET', '/skills'],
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
