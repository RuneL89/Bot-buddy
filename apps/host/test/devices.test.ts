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

/** A HostServer against a temp store with inert runner/google/vault (nothing executes). */
function tempServer(store: Store): HostServer {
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
