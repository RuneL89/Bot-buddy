import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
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

/**
 * HW-8: the desktop app reports its window focus to a loopback-only internal route;
 * GET /state exposes the flag for the phone's notification rules (approval de-dup).
 */

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-dfg-'));
  return new Store(path.join(dir, 'test.sqlite'));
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

const DESKTOP = { authorization: 'Bearer desktop-token', 'content-type': 'application/json' };

describe('desktop foreground signal (HW-8)', () => {
  it('defaults to false in /state and flips through the internal route', async () => {
    const store = tempStore();
    const server = tempServer(store);

    const initial = await server.app.inject({ method: 'GET', url: '/state', headers: DESKTOP });
    expect(initial.statusCode).toBe(200);
    expect(initial.json().desktopForeground).toBe(false);

    const show = await server.app.inject({
      method: 'POST',
      url: '/internal/desktop-foreground',
      headers: DESKTOP,
      payload: { value: true },
    });
    expect(show.statusCode).toBe(200);
    expect(show.json()).toMatchObject({ ok: true, desktopForeground: true });

    const after = await server.app.inject({ method: 'GET', url: '/state', headers: DESKTOP });
    expect(after.json().desktopForeground).toBe(true);

    const hide = await server.app.inject({
      method: 'POST',
      url: '/internal/desktop-foreground',
      headers: DESKTOP,
      payload: { value: false },
    });
    expect(hide.json().desktopForeground).toBe(false);

    await server.app.close();
    store.close();
  });

  it('stays desktop-bearer-only on the loopback listener', async () => {
    const store = tempStore();
    const server = tempServer(store);

    const noAuth = await server.app.inject({ method: 'POST', url: '/internal/desktop-foreground', payload: { value: true } });
    expect(noAuth.statusCode).toBe(401);
    const wrongToken = await server.app.inject({
      method: 'POST',
      url: '/internal/desktop-foreground',
      headers: { authorization: 'Bearer nope' },
      payload: { value: true },
    });
    expect(wrongToken.statusCode).toBe(401);

    await server.app.close();
    store.close();
  });

  it('never answers the route to device clients on the tailnet listener', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = buildTailnetApp({ store, registerApi: (api) => (server as any).registerApiRoutes(api) });

    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
    const res = await tailnet.inject({
      method: 'POST',
      url: '/internal/desktop-foreground',
      headers,
      payload: { value: true },
    });
    // The internal surface is 404 (not 403) for devices — it must not even be discoverable.
    expect(res.statusCode).toBe(404);

    // And the flag really did not change through the blocked attempt.
    const state = await server.app.inject({ method: 'GET', url: '/state', headers: DESKTOP });
    expect(state.json().desktopForeground).toBe(false);

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});
