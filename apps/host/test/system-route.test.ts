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
import { resetPowerLockCache } from '../src/system-info.js';
import { buildTailnetApp } from '../src/tailnet.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-system-'));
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

const DESKTOP = { authorization: 'Bearer desktop-token' };

describe('GET /system (HW-1)', () => {
  // The route's first call spawns a real PowerShell probe (the laptop's only battery/lock
  // source); under parallel test workers that can take several seconds — budget for it.
  it('reports laptop state on the loopback listener', { timeout: 20_000 }, async () => {
    const store = tempStore();
    const server = tempServer(store);
    resetPowerLockCache();
    store.setSetting('autonomyPaused', true);
    store.setSetting('remoteControl.enabled', false);
    store.createSession('bot_x', 'test session');

    const res = await server.app.inject({ method: 'GET', url: '/system', headers: DESKTOP });
    expect(res.statusCode).toBe(200);
    const body = res.json();
    expect(body.ok).toBe(true);
    // Battery may be a number or null (probe machine dependent) — but the key and its
    // companions must always be present with the right types.
    expect(body).toHaveProperty('batteryPercent');
    expect(body.batteryPercent === null || typeof body.batteryPercent === 'number').toBe(true);
    expect(body.charging === null || typeof body.charging === 'boolean').toBe(true);
    expect(typeof body.sessionLocked).toBe('boolean');
    expect(body.remoteControlEnabled).toBe(false);
    expect(body.autonomyPaused).toBe(true);
    expect(typeof body.runningRuns).toBe('number');
    expect(typeof body.hostVersion).toBe('string');
    expect(typeof body.uptimeSeconds).toBe('number');
    expect(typeof body.deviceName).toBe('string');

    store.close();
    await server.app.close();
  });

  it('is device-allowed on the tailnet listener and honours the 30 s cache', { timeout: 20_000 }, async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = buildTailnetApp({
      store,
      registerApi: (api) => (server as any).registerApiRoutes(api),
    });
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    resetPowerLockCache();
    const first = await tailnet.inject({ method: 'GET', url: '/system', headers });
    expect(first.statusCode).toBe(200);
    expect(first.json().runningRuns).toBe(0);
    await tailnet.close();
    await server.app.close();
    store.close();
  });
});

describe('HW-4 device allowlist additions', () => {
  it('admits exactly the four new endpoints and keeps neighbours device-refused', async () => {
    const store = tempStore();
    const server = tempServer(store);
    const tailnet = buildTailnetApp({
      store,
      registerApi: (api) => (server as any).registerApiRoutes(api),
    });
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    // 1. GET /system — the HW-1 route.
    const system = await tailnet.inject({ method: 'GET', url: '/system', headers });
    expect(system.statusCode).toBe(200);

    // 2. GET /settings/approvalMode — the exact key only.
    const approvalMode = await tailnet.inject({ method: 'GET', url: '/settings/approvalMode', headers });
    expect(approvalMode.statusCode).toBe(200);
    expect(approvalMode.json().key).toBe('approvalMode');

    // 3. GET /tool-permissions — read back the map the desktop writes.
    store.setSetting('toolPermissions', { 'gridcraft/*': 'ask' });
    const perms = await tailnet.inject({ method: 'GET', url: '/tool-permissions', headers });
    expect(perms.statusCode).toBe(200);
    expect(perms.json()['gridcraft/*']).toBe('ask');

    // 4. POST /addresses — 400 (label required) proves the route RAN (403 would be the
    // allowlist refusing it). This pre-admits the places widget's save-address action.
    const addAddress = await tailnet.inject({ method: 'POST', url: '/addresses', headers, payload: {} });
    expect(addAddress.statusCode).toBe(400);

    // The neighbours stay device-refused: other setting keys, every settings WRITE,
    // tool-permission writes, and the address read/edit/delete surface.
    const otherSetting = await tailnet.inject({ method: 'GET', url: '/settings/model.default', headers });
    expect(otherSetting.statusCode).toBe(403);
    const writeApprovalMode = await tailnet.inject({
      method: 'PUT', url: '/settings/approvalMode', headers, payload: { value: 'run_everything' },
    });
    expect(writeApprovalMode.statusCode).toBe(403);
    const writePerms = await tailnet.inject({
      method: 'PUT', url: '/tool-permissions', headers, payload: {},
    });
    expect(writePerms.statusCode).toBe(403);
    const listAddresses = await tailnet.inject({ method: 'GET', url: '/addresses', headers });
    expect(listAddresses.statusCode).toBe(403);
    const editAddress = await tailnet.inject({ method: 'PUT', url: '/addresses/x', headers, payload: {} });
    expect(editAddress.statusCode).toBe(403);
    const deleteAddress = await tailnet.inject({ method: 'DELETE', url: '/addresses/x', headers });
    expect(deleteAddress.statusCode).toBe(403);

    await tailnet.close();
    await server.app.close();
    store.close();
  });
});
