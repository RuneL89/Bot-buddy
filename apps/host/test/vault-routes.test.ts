import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { describe, expect, it } from 'vitest';
import { ApprovalManager } from '../src/approvals.js';
import { hashToken } from '../src/devices.js';
import { PolicyEngine } from '../src/policy.js';
import { buildSpawnArgs } from '../src/runner.js';
import { HostServer } from '../src/server.js';
import { Store } from '../src/store.js';
import { buildTailnetApp } from '../src/tailnet.js';
import type { GoogleConnector } from '../src/google.js';
import type { Vault } from '../src/vault.js';
import type { ZcodeRunner } from '../src/runner.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-vault-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

/**
 * Map-backed stand-in for the DPAPI Vault: proves the ref discipline (put/get/delete per
 * item) without spawning PowerShell. Values here are obviously-fake test strings only.
 */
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

/** A HostServer against a temp store with inert runner/google (nothing executes). */
function tempServer(store: Store, vault: Vault): HostServer {
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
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

/** One device client with its tailnet listener, for D-V14 attribution tests. */
async function deviceClient(store: Store, server: HostServer) {
  const tailnet = tailnetOf(server, store);
  const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
  const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };
  return { tailnet, device, headers };
}

async function addItem(server: HostServer, body: Record<string, unknown>): Promise<any> {
  const res = await server.app.inject({ method: 'POST', url: '/vault/items', headers: DESKTOP, payload: body });
  expect(res.statusCode, JSON.stringify(res.json())).toBe(201);
  return res.json();
}

// Fake fixtures — never real credentials.
const LOGIN = { kind: 'login', site: 'Amazon.com', username: 'owner@example.com', password: 'test-password-1234' };
const CARD = { kind: 'card', number: '4111111111111111', expMonth: 12, expYear: 2028, cvv: '999', holder: 'Test Owner', brand: 'visa' };
const PERSONAL = { kind: 'personal', label: 'Passport details', fields: { name: 'Test Owner', phone: '555-0100' } };
const NOTE = { kind: 'note', label: 'Wifi box', text: 'the secret note text' };
const ID = { kind: 'id', label: 'Driver licence', idType: 'licence', number: 'ID-999-XYZ', expires: '2031-04-01' };

describe('migration v5 (HW-9)', () => {
  it('boots fresh, adds the three columns, and round-trips new kinds', () => {
    const store = tempStore();
    const cols = (table: string): string[] =>
      (store.db.prepare(`SELECT name FROM pragma_table_info('${table}')`).all() as any[]).map((row) => row.name);
    expect(cols('vault_items')).toContain('label');
    expect(cols('vault_items')).toContain('fields_json');
    expect(cols('bots')).toContain('disabled_tools_json');

    const personal = store.addVaultItem({
      kind: 'personal',
      label: 'Passport details',
      fieldsJson: '{"name":"Test Owner"}',
      credentialRef: 'personal/abc',
    });
    expect(personal.label).toBe('Passport details');
    expect(JSON.parse(personal.fields_json)).toEqual({ name: 'Test Owner' });

    const note = store.addVaultItem({ kind: 'note', label: 'Wifi box', credentialRef: 'note/def' });
    const id = store.addVaultItem({ kind: 'id', label: 'Driver licence', fieldsJson: '{"id_type":"licence"}', credentialRef: 'id/ghi' });
    expect(store.listVaultItems('note').map((row) => row.id)).toEqual([note.id]);
    expect(store.getVaultItem(id.id).kind).toBe('id');

    const patched = store.updateVaultItem(personal.id, { label: 'Passport (renewed)', fieldsJson: '{"name":"T. Owner"}' });
    expect(patched.label).toBe('Passport (renewed)');
    expect(JSON.parse(patched.fields_json)).toEqual({ name: 'T. Owner' });
    // Login hints patch too, without touching the DPAPI ref.
    const login = store.addVaultItem({ kind: 'login', site: 'example.com', usernameHint: 'a@b.c', credentialRef: 'login/x' });
    const relabeled = store.updateVaultItem(login.id, { site: 'other.com', usernameHint: 'd@e.f' });
    expect(relabeled.site).toBe('other.com');
    expect(relabeled.username_hint).toBe('d@e.f');
    expect(relabeled.credential_ref).toBe('login/x');
    expect(store.updateVaultItem('vlt_missing', { label: 'x' })).toBeNull();

    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });
    expect(store.getBotDisabledTools(bot.id)).toEqual([]);
    store.setBotDisabledTools(bot.id, ['botbuddy-vault__read_entry']);
    expect(store.getBotDisabledTools(bot.id)).toEqual(['botbuddy-vault__read_entry']);
    expect(store.getBotDisabledTools('bot_missing')).toEqual([]);
    store.close();
  });

  it('re-runs on a pre-v5 database (v4 → v5 upgrade)', () => {
    const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-vault-upg-'));
    const file = path.join(dir, 'upgrade.sqlite');
    {
      const store = new Store(file);
      store.addVaultItem({ kind: 'login', site: 'example.com', usernameHint: 'a@b.c', credentialRef: 'login/legacy' });
      // Roll the schema back to v4 so the constructor must migrate again.
      store.db.prepare('DELETE FROM schema_migrations WHERE version = 5').run();
      store.db.exec('ALTER TABLE vault_items DROP COLUMN label');
      store.db.exec('ALTER TABLE vault_items DROP COLUMN fields_json');
      store.db.exec('ALTER TABLE bots DROP COLUMN disabled_tools_json');
      store.close();
    }
    const reopened = new Store(file);
    const cols = (table: string): string[] =>
      (reopened.db.prepare(`SELECT name FROM pragma_table_info('${table}')`).all() as any[]).map((row) => row.name);
    expect(cols('vault_items')).toContain('label');
    expect(cols('vault_items')).toContain('fields_json');
    expect(cols('bots')).toContain('disabled_tools_json');
    // The legacy row survives the upgrade and can be patched with the new columns.
    const legacy = reopened.listVaultItems('login')[0];
    expect(legacy.site).toBe('example.com');
    expect(reopened.updateVaultItem(legacy.id, { label: 'kept' }).label).toBe('kept');
    reopened.close();
  });
});

describe('unified vault items (HW-10)', () => {
  it('creates all five kinds with the contracted 201 mask summaries', async () => {
    const store = tempStore();
    const server = tempServer(store, mapVault());

    const login = await addItem(server, LOGIN);
    expect(Object.keys(login).sort()).toEqual(['id', 'site']);
    expect(login.site).toBe('amazon.com'); // stored lowercased host-ish

    const card = await addItem(server, CARD);
    expect(Object.keys(card).sort()).toEqual(['id', 'last4']);
    expect(card.last4).toBe('1111');

    const personal = await addItem(server, PERSONAL);
    const note = await addItem(server, NOTE);
    const id = await addItem(server, ID);
    expect(Object.keys(personal).sort()).toEqual(['id', 'label']);
    expect(Object.keys(note).sort()).toEqual(['id', 'label']);
    expect(Object.keys(id).sort()).toEqual(['id', 'label']);
    expect(personal.label).toBe('Passport details');

    await server.app.close();
    store.close();
  });

  it('validates per kind and refuses address kind (D-V12)', async () => {
    const store = tempStore();
    const server = tempServer(store, mapVault());

    const bad = async (payload: Record<string, unknown>, message: string): Promise<void> => {
      const res = await server.app.inject({ method: 'POST', url: '/vault/items', headers: DESKTOP, payload });
      expect(res.statusCode, message).toBe(400);
      expect(res.json().error).toBeTruthy();
    };
    await bad({ kind: 'login', site: 'x.com', username: 'u' }, 'login needs password');
    await bad({ kind: 'card', number: '411', expMonth: 12, expYear: 2028, cvv: '9' }, 'card number too short');
    await bad({ kind: 'card', number: '4111111111111111', expMonth: 13, expYear: 2028, cvv: '9' }, 'card month');
    await bad({ kind: 'card', number: '4111111111111111', expMonth: 12, cvv: '9' }, 'card year missing');
    await bad({ kind: 'card', number: '4111111111111111', expMonth: 12, expYear: 2028 }, 'card cvv missing');
    await bad({ kind: 'personal', fields: {} }, 'personal needs label');
    await bad({ kind: 'personal', label: 'L', fields: 'nope' }, 'personal fields must be an object');
    await bad({ kind: 'note', label: 'L' }, 'note needs text');
    await bad({ kind: 'id', label: 'L', idType: 'licence' }, 'id needs number');
    await bad({ label: 'no kind' }, 'kind missing');
    await bad({ kind: 'bogus' }, 'unknown kind');
    await bad({ kind: 'address', label: 'Home' }, 'address refused here');

    const getAddress = await server.app.inject({ method: 'GET', url: '/vault/items?kind=address', headers: DESKTOP });
    expect(getAddress.statusCode).toBe(400);
    const getBogus = await server.app.inject({ method: 'GET', url: '/vault/items?kind=bogus', headers: DESKTOP });
    expect(getBogus.statusCode).toBe(400);

    // Addresses keep flowing through /addresses.
    const address = await server.app.inject({ method: 'POST', url: '/addresses', headers: DESKTOP, payload: { label: 'Home' } });
    expect(address.statusCode).toBe(200);

    await server.app.close();
    store.close();
  });

  it('lists masked metadata per kind and never a secret value (AC-1)', async () => {
    const store = tempStore();
    const server = tempServer(store, mapVault());
    await addItem(server, LOGIN);
    await addItem(server, CARD);
    await addItem(server, PERSONAL);
    await addItem(server, NOTE);
    await addItem(server, ID);

    const all = await server.app.inject({ method: 'GET', url: '/vault/items', headers: DESKTOP });
    expect(all.statusCode).toBe(200);
    const rows = all.json();
    expect(rows.map((row: any) => row.kind).sort()).toEqual(['card', 'id', 'login', 'note', 'personal']);

    const byKind = new Map(rows.map((row: any) => [row.kind, row]));
    // No label was provided for the login, so the optional label key is absent.
    expect(Object.keys(byKind.get('login')).sort()).toEqual(['createdAt', 'id', 'kind', 'lastUsedAt', 'site', 'username']);
    expect(byKind.get('login').username).toBe('owner@example.com');
    expect(Object.keys(byKind.get('card')).sort()).toEqual([
      'brand', 'createdAt', 'expMonth', 'expYear', 'holder', 'id', 'kind', 'last4', 'lastUsedAt',
    ]);
    expect(Object.keys(byKind.get('personal')).sort()).toEqual(['createdAt', 'fields', 'id', 'kind', 'label', 'lastUsedAt']);
    expect(byKind.get('personal').fields).toEqual({ name: 'Test Owner', phone: '555-0100' });
    expect(Object.keys(byKind.get('note')).sort()).toEqual(['createdAt', 'id', 'kind', 'label', 'lastUsedAt']);
    expect(Object.keys(byKind.get('id')).sort()).toEqual(['createdAt', 'expires', 'id', 'idType', 'kind', 'label', 'lastUsedAt']);
    expect(byKind.get('id').idType).toBe('licence');
    expect(byKind.get('id').expires).toBe('2031-04-01');

    // AC-1: no secret value anywhere in the list payload.
    const body = all.payload;
    expect(body).not.toContain('test-password-1234');
    expect(body).not.toContain('4111111111111111');
    expect(body).not.toContain('"999"');
    expect(body).not.toContain('the secret note text');
    expect(body).not.toContain('ID-999-XYZ');

    const logins = await server.app.inject({ method: 'GET', url: '/vault/items?kind=login', headers: DESKTOP });
    expect(logins.json()).toHaveLength(1);
    expect(logins.json()[0].kind).toBe('login');

    await server.app.close();
    store.close();
  });

  it('re-collects the full card on edit and keeps blobs for omitted secrets', async () => {
    const store = tempStore();
    const vault = mapVault();
    const server = tempServer(store, vault);
    const card = await addItem(server, CARD);
    const login = await addItem(server, LOGIN);
    const note = await addItem(server, NOTE);
    const id = await addItem(server, ID);
    const personal = await addItem(server, PERSONAL);

    // Card edit without the full re-collection → 400.
    const partial = await server.app.inject({
      method: 'PUT', url: `/vault/items/${card.id}`, headers: DESKTOP, payload: { number: '4222222222222' },
    });
    expect(partial.statusCode).toBe(400);

    const edit = await server.app.inject({
      method: 'PUT',
      url: `/vault/items/${card.id}`,
      headers: DESKTOP,
      payload: { number: '4222222222222222', expMonth: 11, expYear: 2029, cvv: '888' },
    });
    expect(edit.statusCode).toBe(200);
    expect(edit.json().last4).toBe('2222');
    const cardRef = store.getVaultItem(card.id).credential_ref;
    const blob = JSON.parse(vault.map.get(cardRef)!);
    expect(blob.number).toBe('4222222222222222'); // re-put
    expect(blob.holder).toBe('Test Owner'); // holder omitted → kept

    // Login edit without password: blob survives, hints move.
    const loginRef = store.getVaultItem(login.id).credential_ref;
    const before = vault.map.get(loginRef);
    const loginEdit = await server.app.inject({
      method: 'PUT', url: `/vault/items/${login.id}`, headers: DESKTOP, payload: { label: 'Shopping', site: 'Www.Amazon.com' },
    });
    expect(loginEdit.statusCode).toBe(200);
    expect(loginEdit.json().site).toBe('www.amazon.com');
    expect(loginEdit.json().label).toBe('Shopping');
    expect(vault.map.get(loginRef)).toBe(before);

    // Login edit WITH password re-puts.
    const loginEdit2 = await server.app.inject({
      method: 'PUT', url: `/vault/items/${login.id}`, headers: DESKTOP, payload: { password: 'replaced-password-5678' },
    });
    expect(loginEdit2.statusCode).toBe(200);
    expect(JSON.parse(vault.map.get(loginRef)!).password).toBe('replaced-password-5678');

    // Personal fields replace verbatim; note/id secrets re-put on demand.
    const personalEdit = await server.app.inject({
      method: 'PUT', url: `/vault/items/${personal.id}`, headers: DESKTOP, payload: { fields: { name: 'T. Owner' } },
    });
    expect(personalEdit.json().fields).toEqual({ name: 'T. Owner' });
    const noteEdit = await server.app.inject({
      method: 'PUT', url: `/vault/items/${note.id}`, headers: DESKTOP, payload: { text: 'the new note text' },
    });
    expect(noteEdit.statusCode).toBe(200);
    const noteRef = store.getVaultItem(note.id).credential_ref;
    expect(JSON.parse(vault.map.get(noteRef)!).text).toBe('the new note text');
    const idEdit = await server.app.inject({
      method: 'PUT', url: `/vault/items/${id.id}`, headers: DESKTOP, payload: { idType: 'passport', expires: '2032-01-01' },
    });
    expect(idEdit.json().idType).toBe('passport');
    expect(idEdit.json().expires).toBe('2032-01-01');

    const missing = await server.app.inject({ method: 'PUT', url: '/vault/items/vlt_missing', headers: DESKTOP, payload: { label: 'x' } });
    expect(missing.statusCode).toBe(404);

    const updates = store.listAudit().filter((row) => row.decision === 'vault_update');
    expect(updates.length).toBe(6); // card + login×2 + personal + note + id edits
    expect(updates.every((row) => row.actor === 'owner')).toBe(true);
    expect(updates.some((row) => row.resultSummary === 'updated card ••2222')).toBe(true);
    expect(updates.some((row) => row.resultSummary === 'updated login for amazon.com')).toBe(true);

    await server.app.close();
    store.close();
  });

  it('reveals decrypted fields per kind, refuses personal, and audits every call', async () => {
    const store = tempStore();
    const vault = mapVault();
    const server = tempServer(store, vault);
    const login = await addItem(server, LOGIN);
    const card = await addItem(server, CARD);
    const note = await addItem(server, NOTE);
    const id = await addItem(server, ID);
    const personal = await addItem(server, PERSONAL);

    const reveal = async (itemId: string): Promise<{ status: number; body: any }> => {
      const res = await server.app.inject({ method: 'POST', url: `/vault/items/${itemId}/reveal`, headers: DESKTOP });
      return { status: res.statusCode, body: res.json() };
    };

    const loginReveal = await reveal(login.id);
    expect(loginReveal.status).toBe(200);
    expect(loginReveal.body).toEqual({ username: 'owner@example.com', password: 'test-password-1234' });

    const cardReveal = await reveal(card.id);
    expect(cardReveal.status).toBe(200);
    expect(cardReveal.body).toEqual({ number: '4111111111111111', expMonth: 12, expYear: 2028, cvv: '999', holder: 'Test Owner' });

    const noteReveal = await reveal(note.id);
    expect(noteReveal.body).toEqual({ text: 'the secret note text' });
    const idReveal = await reveal(id.id);
    expect(idReveal.body).toEqual({ number: 'ID-999-XYZ' });

    const personalReveal = await reveal(personal.id);
    expect(personalReveal.status).toBe(400);
    expect(personalReveal.body.error).toBe('nothing to reveal');

    const unknown = await reveal('vlt_missing');
    expect(unknown.status).toBe(404);

    // Missing DPAPI blob mirrors the legacy 404 wording.
    vault.map.delete(store.getVaultItem(login.id).credential_ref);
    const blobless = await reveal(login.id);
    expect(blobless.status).toBe(404);
    expect(blobless.body.error).toBe('login secret missing');

    const reveals = store.listAudit().filter((row) => row.decision === 'vault_reveal');
    expect(reveals).toHaveLength(4); // personal + unknown + blobless are refusals, not reveals
    expect(reveals.every((row) => row.actor === 'owner'));
    expect(reveals.some((row) => row.resultSummary === 'reveal login for amazon.com'));
    expect(reveals.some((row) => row.resultSummary === 'reveal card ••1111'));
    expect(reveals.every((row) => !row.resultSummary?.includes('test-password')));

    await server.app.close();
    store.close();
  });

  it('deletes rows plus their DPAPI refs and audits vault_delete', async () => {
    const store = tempStore();
    const vault = mapVault();
    const server = tempServer(store, vault);
    const note = await addItem(server, NOTE);

    const gone = await server.app.inject({ method: 'DELETE', url: `/vault/${note.id}`, headers: DESKTOP });
    expect(gone.statusCode).toBe(200);
    expect(gone.json()).toEqual({ ok: true });
    expect(store.getVaultItem(note.id)).toBeUndefined();
    expect(vault.map.size).toBe(0);

    const deletion = store.listAudit().find((row) => row.decision === 'vault_delete');
    expect(deletion?.decision).toBe('vault_delete');
    expect(deletion?.resultSummary).toBe('deleted note Wifi box');
    expect(deletion?.actor).toBe('owner');

    // Unknown id stays a no-op (the device allowlist can route stray paths here).
    const noop = await server.app.inject({ method: 'DELETE', url: '/vault/vlt_missing', headers: DESKTOP });
    expect(noop.json()).toEqual({ ok: true });

    await server.app.close();
    store.close();
  });

  it('attributes vault writes to the paired phone per D-V14', async () => {
    const store = tempStore();
    const vault = mapVault();
    const server = tempServer(store, vault);
    const { tailnet, device, headers } = await deviceClient(store, server);

    const created = await tailnet.inject({
      method: 'POST', url: '/vault/items', headers, payload: { kind: 'note', label: 'From the phone', text: 'phone note text' },
    });
    expect(created.statusCode).toBe(201);
    const noteId = created.json().id as string;

    const revealed = await tailnet.inject({ method: 'POST', url: `/vault/items/${noteId}/reveal`, headers });
    expect(revealed.statusCode).toBe(200);
    expect(revealed.json()).toEqual({ text: 'phone note text' });

    const patched = await tailnet.inject({ method: 'PUT', url: `/vault/items/${noteId}`, headers, payload: { label: 'Renamed' } });
    expect(patched.statusCode).toBe(200);

    const deleted = await tailnet.inject({ method: 'DELETE', url: `/vault/${noteId}`, headers });
    expect(deleted.statusCode).toBe(200);

    const phone = `phone:${device.id}`;
    const decisions = store.listAudit(50).filter((row) => row.actor === phone).map((row) => row.decision);
    expect(decisions.sort()).toEqual(['vault_add', 'vault_delete', 'vault_reveal', 'vault_update']);

    await server.app.close();
    await tailnet.close();
    store.close();
  });
});

describe('/internal/vault/login hardening (HW-11, D-V6)', () => {
  it('matches exact and subdomain hosts only at the dot boundary', async () => {
    const store = tempStore();
    const vault = mapVault();
    const server = tempServer(store, vault);
    await addItem(server, LOGIN); // stored as amazon.com

    const statusFor = async (domain: string): Promise<number> => {
      const res = await server.app.inject({
        method: 'GET', url: `/internal/vault/login?domain=${encodeURIComponent(domain)}`, headers: DESKTOP,
      });
      return res.statusCode;
    };
    expect(await statusFor('amazon.com')).toBe(200);
    expect(await statusFor('www.amazon.com')).toBe(200);
    expect(await statusFor('checkout.amazon.com')).toBe(200);
    expect(await statusFor('HTTPS://WWW.Amazon.com/signin')).toBe(200);
    expect(await statusFor('amazon.com:8443')).toBe(200);
    // The named negative: a substring hit must not release credentials.
    expect(await statusFor('evil-amazon.com')).toBe(404);
    expect(await statusFor('notamazon.com')).toBe(404);
    expect(await statusFor('')).toBe(404);

    const release = await server.app.inject({
      method: 'GET', url: '/internal/vault/login?domain=www.amazon.com&run=run_abc', headers: DESKTOP,
    });
    expect(release.statusCode).toBe(200);
    expect(release.json().site).toBe('amazon.com');
    expect(release.json().username).toBe('owner@example.com');
    // last_used_at touched.
    expect(store.getVaultItem(store.listVaultItems('login')[0].id).last_used_at).toBeTruthy();

    const releases = store.listAudit().filter((row) => row.decision === 'allow' && row.resultSummary?.includes('released to run'));
    expect(releases.length).toBeGreaterThanOrEqual(3); // one per successful release above
    expect(releases[0].actor).toBe('system');
    expect(releases[0].runId).toBe('run_abc');
    expect(releases[0].resultSummary).toBe('login for amazon.com released to run run_abc');
    expect(releases.every((row) => !row.resultSummary?.includes('test-password')));

    await server.app.close();
    store.close();
  });
});

describe('per-bot tool toggles (HW-13)', () => {
  it('stores, returns and audits the disabled list; validates input; 404s unknown bots', async () => {
    const store = tempStore();
    const vault = mapVault();
    const server = tempServer(store, vault);
    const bot = store.createBot({ slug: 'primary', name: 'Buddy', workspacePath: 'C:\\tmp' });

    const initial = await server.app.inject({ method: 'GET', url: `/bots/${bot.id}/tools`, headers: DESKTOP });
    expect(initial.statusCode).toBe(200);
    expect(initial.json()).toEqual({ disabledTools: [] });

    const put = await server.app.inject({
      method: 'PUT',
      url: `/bots/${bot.id}/tools`,
      headers: DESKTOP,
      payload: { disabledTools: ['botbuddy-vault__read_entry', 'mcp__artcraft__deckcraft_make'] },
    });
    expect(put.statusCode).toBe(200);
    expect(put.json().disabledTools).toHaveLength(2);
    expect(store.getBotDisabledTools(bot.id)).toHaveLength(2);

    const reread = await server.app.inject({ method: 'GET', url: `/bots/${bot.id}/tools`, headers: DESKTOP });
    expect(reread.json().disabledTools).toEqual(['botbuddy-vault__read_entry', 'mcp__artcraft__deckcraft_make']);

    const audit = store.listAudit().find((row) => row.decision === 'permission');
    expect(audit?.actor).toBe('owner');
    expect(audit?.resultSummary).toContain(`bot ${bot.id} disable 2 tools:`);
    expect(audit?.resultSummary).toContain('botbuddy-vault__read_entry');

    const badList = await server.app.inject({
      method: 'PUT', url: `/bots/${bot.id}/tools`, headers: DESKTOP, payload: { disabledTools: ['ok', 7] },
    });
    expect(badList.statusCode).toBe(400);
    const tooMany = await server.app.inject({
      method: 'PUT', url: `/bots/${bot.id}/tools`, headers: DESKTOP, payload: { disabledTools: Array.from({ length: 201 }, (_, i) => `tool_${i}`) },
    });
    expect(tooMany.statusCode).toBe(400);

    const missingGet = await server.app.inject({ method: 'GET', url: '/bots/bot_missing/tools', headers: DESKTOP });
    expect(missingGet.statusCode).toBe(404);
    const missingPut = await server.app.inject({ method: 'PUT', url: '/bots/bot_missing/tools', headers: DESKTOP, payload: { disabledTools: [] } });
    expect(missingPut.statusCode).toBe(404);

    await server.app.close();
    store.close();
  });

  it('lands the bot disabled list in the spawn args via --disallowed-tools', () => {
    const args = buildSpawnArgs({
      prompt: 'hello',
      cwd: 'C:\\tmp',
      mode: 'guarded',
      disallowedTools: ['botbuddy-vault__read_entry', 'mcp__x__y'],
    }, 'zcode.cjs');
    const flagAt = args.indexOf('--disallowed-tools');
    expect(flagAt).toBeGreaterThan(0);
    expect(args[flagAt + 1]).toBe('botbuddy-vault__read_entry,mcp__x__y');

    const noList = buildSpawnArgs({ prompt: 'p', cwd: 'c', mode: 'guarded' }, 'zcode.cjs');
    expect(noList).not.toContain('--disallowed-tools');
  });
});
