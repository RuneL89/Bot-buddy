import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { afterAll, describe, expect, it } from 'vitest';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import { codingRoots, listDirectory, recentCodingProjects, rememberCodingProject, resolveWithinRoots } from '../src/folders.js';
import { ApprovalManager } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-folders-'));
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

const roots: string[] = [];
const stores: Store[] = [];

afterAll(() => {
  for (const store of stores) store.close();
  for (const root of roots) rmSync(root, { recursive: true, force: true });
});

function tempRoot(): string {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-fsroot-'));
  roots.push(dir);
  return dir;
}

describe('resolveWithinRoots (HW-3 traversal guard)', () => {
  it('admits a root itself and paths inside it', () => {
    const root = tempRoot();
    const within = resolveWithinRoots(path.join(root, 'projects', 'demo'), [root]);
    expect(within).toBe(path.resolve(root, 'projects', 'demo'));
    expect(resolveWithinRoots(root, [root])).toBe(path.resolve(root));
  });

  it('rejects .. escapes, outside absolutes and non-absolute config junk', () => {
    const root = tempRoot();
    expect(resolveWithinRoots(path.join(root, '..', 'elsewhere'), [root])).toBeNull();
    expect(resolveWithinRoots(path.join(root, 'sub', '..', '..', '..', 'windows'), [root])).toBeNull();
    expect(resolveWithinRoots('C:\\Windows', [root])).toBeNull();
    expect(resolveWithinRoots('', [root])).toBeNull();
    expect(resolveWithinRoots('   ', [root])).toBeNull();
    expect(resolveWithinRoots('relative/path', [root])).toBeNull();
  });

  it('is not fooled by prefix-shaped sibling names', () => {
    // A sibling whose name merely extends the root's ("Docs" vs "Documents") must fail.
    const root = tempRoot();
    const sibling = root + 'x';
    expect(resolveWithinRoots(sibling, [root])).toBeNull();
  });
});

describe('listDirectory (HW-3 bounded listing)', () => {
  it('lists immediate subdirectories with parents inside the roots', () => {
    const root = tempRoot();
    mkdirSync(path.join(root, 'proj-a'));
    mkdirSync(path.join(root, 'proj-b'));
    writeFileSync(path.join(root, 'file.txt'), 'x');
    const listing = listDirectory(root, [root]);
    expect(listing).not.toBeNull();
    expect(listing!.directories.map((entry) => entry.name)).toEqual(['proj-a', 'proj-b']);
    expect(listing!.parent).toBeNull(); // the root's parent is outside the roots
    const nested = listDirectory(path.join(root, 'proj-a'), [root]);
    expect(nested!.parent).toBe(root);
  });

  it('returns null for anything outside the roots', () => {
    const root = tempRoot();
    expect(listDirectory(os.tmpdir(), [root])).toBeNull();
    expect(listDirectory(path.join(root, '..'), [root])).toBeNull();
    expect(listDirectory(path.join(root, 'missing'), [root])).toBeNull();
  });

  it('caps long listings', () => {
    const root = tempRoot();
    for (let index = 0; index < 240; index += 1) mkdirSync(path.join(root, `d${String(index).padStart(3, '0')}`));
    const listing = listDirectory(root, [root])!;
    expect(listing.directories.length).toBe(200);
    expect(listing.truncated).toBe(true);
  });
});

describe('recent coding projects (HW-3)', () => {
  it('derives projects from coding overlays, deduped, capped at 10', () => {
    const store = tempStore();
    stores.push(store);
    const workspace = tempRoot();
    for (let index = 0; index < 12; index += 1) {
      const overlay = path.join(workspace, 'coding', `demo-${index}`);
      mkdirSync(overlay, { recursive: true });
      writeFileSync(path.join(overlay, 'AGENTS.md'), `You are working on the project at C:\\proj\\p${index}.\n`);
    }
    // Duplicate of p0 with a fresh overlay: dedupe keeps the newest stamp, one entry.
    const overlay = path.join(workspace, 'coding', 'demo-again');
    mkdirSync(overlay, { recursive: true });
    writeFileSync(path.join(overlay, 'AGENTS.md'), 'You are working on the project at C:\\proj\\p0.\n');
    const recent = recentCodingProjects([workspace], store, new Date().toISOString());
    expect(recent.length).toBe(10);
    expect(recent.filter((entry) => entry.path === 'C:\\proj\\p0').length).toBe(1);
    expect(recent.every((entry) => entry.path.startsWith('C:\\proj\\p'))).toBe(true);
  });

  it('orders stored recents (from /coding/start) ahead of derived ones', () => {
    const store = tempStore();
    stores.push(store);
    const workspace = tempRoot();
    const overlay = path.join(workspace, 'coding', 'demo-1');
    mkdirSync(overlay, { recursive: true });
    writeFileSync(path.join(overlay, 'AGENTS.md'), 'You are working on the project at C:\\proj\\old.\n');
    rememberCodingProject(store, 'C:\\proj\\fresh');
    const recent = recentCodingProjects([workspace], store, new Date().toISOString());
    expect(recent[0].path).toBe('C:\\proj\\fresh');
    expect(recent.some((entry) => entry.path === 'C:\\proj\\old')).toBe(true);
  });

  it('codingRoots honours the configured setting and ignores junk', () => {
    const store = tempStore();
    stores.push(store);
    const home = tempRoot();
    expect(codingRoots(store, home)).toEqual([path.resolve(home, 'Documents')]);
    store.setSetting('coding.roots', [path.join(home, 'code'), 'relative/junk']);
    expect(codingRoots(store, home)).toEqual([path.resolve(home, 'code')]);
    store.setSetting('coding.roots', []);
    expect(codingRoots(store, home).length).toBe(1);
  });
});

describe('GET /folders route', () => {
  it('serves roots+recents, bounded listings, and 403s every escape', async () => {
    const store = tempStore();
    stores.push(store);
    const server = tempServer(store);
    const root = tempRoot();
    mkdirSync(path.join(root, 'projects'));
    store.setSetting('coding.roots', [root]);

    const rootListing = await server.app.inject({ method: 'GET', url: '/folders', headers: DESKTOP });
    expect(rootListing.statusCode).toBe(200);
    const rootBody = rootListing.json();
    expect(rootBody.roots[0].path).toBe(path.resolve(root));
    expect(rootBody.recent).toEqual([]);

    const inside = await server.app.inject({
      method: 'GET',
      url: `/folders?path=${encodeURIComponent(path.join(root, 'projects'))}`,
      headers: DESKTOP,
    });
    expect(inside.statusCode).toBe(200);
    expect(inside.json().parent).toBe(path.resolve(root));

    // The traversal attempts a phone could try: .., an outside absolute, junk.
    for (const attempt of [path.join(root, '..', 'x'), 'C:\\Windows', 'relative']) {
      const escape = await server.app.inject({
        method: 'GET',
        url: `/folders?path=${encodeURIComponent(attempt)}`,
        headers: DESKTOP,
      });
      expect(escape.statusCode).toBe(403);
    }

    await server.app.close();
  });
});
