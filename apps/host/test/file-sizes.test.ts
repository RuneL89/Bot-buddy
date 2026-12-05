import { EventEmitter } from 'node:events';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import { artifactsHome } from '../src/paths.js';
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

/**
 * F-09: the deliverables card's size lookups — one POST for the whole card, root-bounded
 * exactly like /files/read; unknown or refused paths read as size 0 so the phone can
 * omit the size instead of failing the row.
 */
describe('F-09 POST /files/sizes', () => {
  let store: Store;
  let server: HostServer;
  let workspace: string;
  let filePath: string;

  beforeEach(() => {
    store = tempStore();
    server = tempServer(store);
    workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-sizes-'));
    mkdirSync(artifactsHome, { recursive: true });
    filePath = path.join(artifactsHome, 'botbuddy-size-test.txt');
    writeFileSync(filePath, 'x'.repeat(1234));
  });

  afterEach(() => {
    rmSync(filePath, { force: true });
    rmSync(workspace, { recursive: true, force: true });
  });

  it('returns the byte size for a file inside the readable roots', async () => {
    const res = await server.app.inject({
      method: 'POST',
      url: '/files/sizes',
      headers: DESKTOP,
      payload: { paths: [filePath] },
    });
    expect(res.statusCode).toBe(200);
    const sizes = res.json().sizes as Array<{ path: string; size: number }>;
    expect(sizes).toHaveLength(1);
    expect(sizes[0].size).toBe(1234);
  });

  it('refused and unknown paths read as size 0', async () => {
    const res = await server.app.inject({
      method: 'POST',
      url: '/files/sizes',
      headers: DESKTOP,
      payload: { paths: [path.join(os.tmpdir(), 'outside-root.txt'), filePath, 'C:\\definitely\\missing.docx'] },
    });
    const sizes = res.json().sizes as Array<{ path: string; size: number }>;
    expect(sizes[0].size).toBe(0); // outside the roots
    expect(sizes[1].size).toBe(1234);
    expect(sizes[2].size).toBe(0); // missing
  });

  it('caps the batch and tolerates a body without paths', async () => {
    const many = Array.from({ length: 30 }, () => filePath);
    const capped = await server.app.inject({ method: 'POST', url: '/files/sizes', headers: DESKTOP, payload: { paths: many } });
    expect((capped.json().sizes as unknown[]).length).toBe(20);
    const empty = await server.app.inject({ method: 'POST', url: '/files/sizes', headers: DESKTOP, payload: {} });
    expect(empty.json().sizes).toEqual([]);
  });
});
