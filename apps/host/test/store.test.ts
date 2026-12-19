import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { describe, expect, it } from 'vitest';
import { Store } from '../src/store.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-audit-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

describe('audit chain', () => {
  it('verifies an intact chain', () => {
    const store = tempStore();
    for (let i = 0; i < 25; i += 1) {
      store.appendAudit({ actor: 'bot', decision: 'allow', resultSummary: `entry ${i}` });
    }
    expect(store.verifyAudit()).toEqual({ ok: true, checked: 25 });
    store.close();
  });

  it('detects tampering', () => {
    const store = tempStore();
    store.appendAudit({ actor: 'bot', decision: 'allow', resultSummary: 'one' });
    store.appendAudit({ actor: 'bot', decision: 'deny', resultSummary: 'two' });
    store.db.prepare("UPDATE audit_log SET body_json = '{\"tampered\":true}' WHERE rowid = 1").run();
    const result = store.verifyAudit();
    expect(result.ok).toBe(false);
    expect(result.brokenAt).toBeTruthy();
    store.close();
  });
});

describe('memory', () => {
  it('stores and recalls', () => {
    const store = tempStore();
    store.remember({ botId: 'bot_x', kind: 'preference', content: 'prefers concise replies' });
    const found = store.recall('bot_x', 'concise');
    expect(found.length).toBeGreaterThan(0);
    expect(found[0].content).toContain('concise');
    store.close();
  });
});

describe('owner addresses', () => {
  it('adds, lists, updates and deletes', () => {
    const store = tempStore();
    const home = store.addOwnerAddress({
      label: 'Home',
      street: 'Mannerheimintie',
      number: '12',
      postalCode: '00100',
      city: 'Helsinki',
      country: 'Finland',
    });
    const work = store.addOwnerAddress({ label: 'Work', postalCode: '33100', country: 'Finland' });

    const rows = store.listOwnerAddresses();
    expect(rows).toHaveLength(2);
    expect(rows[0].label).toBe('Home'); // insertion order
    expect(rows[0].postal_code).toBe('00100');
    expect(work.id).toMatch(/^adr_/);

    const updated = store.updateOwnerAddress(home.id, { postalCode: '00101', city: 'Espoo' });
    expect(updated.postal_code).toBe('00101');
    expect(updated.city).toBe('Espoo');
    expect(updated.street).toBe('Mannerheimintie'); // untouched fields survive the patch

    store.deleteOwnerAddress(work.id);
    expect(store.listOwnerAddresses()).toHaveLength(1);
    expect(store.getOwnerAddress(work.id)).toBeUndefined();

    store.close();
  });

  it('feeds the prompt digest', () => {
    const store = tempStore();
    expect(store.addressesDigest()).toBe('');
    store.addOwnerAddress({
      label: 'Home',
      street: 'Mannerheimintie',
      number: '12',
      postalCode: '00100',
      city: 'Helsinki',
      country: 'Finland',
    });
    store.addOwnerAddress({ label: 'Gym' }); // no address fields — skipped
    const digest = store.addressesDigest();
    expect(digest).toContain('- Home: Mannerheimintie 12, 00100, Helsinki, Finland');
    expect(digest).not.toContain('Gym');
    store.close();
  });

  it('keeps label when patching other fields and survives unknown ids', () => {
    const store = tempStore();
    const row = store.addOwnerAddress({ label: 'Cottage', country: 'Finland' });
    expect(store.updateOwnerAddress('adr_missing', { label: 'X' })).toBeNull();
    const patched = store.updateOwnerAddress(row.id, { country: 'Sweden' });
    expect(patched.label).toBe('Cottage');
    expect(patched.country).toBe('Sweden');
    store.close();
  });
});

describe('rules', () => {
  it('caps at 20, dedupes, and truncates labels', () => {
    const store = tempStore();
    const ids: string[] = [];
    for (let i = 0; i < 25; i += 1) {
      ids.push(
        store.insertRule({
          scope: 'bot',
          botId: 'bot_rules',
          effect: 'allow',
          matchJson: JSON.stringify({ tool: `tool_${i}` }),
          label: `rule ${i} ${'x'.repeat(1200)}`,
        }),
      );
    }
    const rows = store.db
      .prepare("SELECT id, label FROM rules WHERE effect = 'allow' ORDER BY created_at")
      .all() as any[];
    expect(rows).toHaveLength(20);
    expect(rows[0].id).toBe(ids[5]);
    expect(rows[0].label.length).toBe(1000);

    const duplicate = store.insertRule({
      scope: 'bot',
      botId: 'bot_rules',
      effect: 'allow',
      matchJson: JSON.stringify({ tool: 'tool_24' }),
      label: 'duplicate',
    });
    expect(duplicate).toBe(ids[24]);
    store.close();
  });

  it('creates and resolves webhook routines', () => {
    const store = tempStore();
    const { routine, token } = store.createWebhookRoutine({
      botId: 'bot_hook',
      name: 'webhook test',
      instructions: 'do the thing',
    });
    expect(store.findRoutineByToken(token)?.id).toBe(routine.id);
    expect(store.findRoutineByToken('wrong-token')).toBeUndefined();
    store.close();
  });
});

describe('migration v8 (D-AP-9)', () => {
  it('fresh DB stamps v8', () => {
    const store = tempStore();
    const v8 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 8').get() as
      | { version: number }
      | undefined;
    expect(v8?.version).toBe(8);
    store.close();
  });

  it('upgrade removes only auto rules, keeps user rules, and stamps v8', () => {
    const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-v7-upgrade-'));
    const file = path.join(dir, 'legacy.sqlite');
    const raw = new DatabaseSync(file);
    raw.exec(`
      CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL);
      INSERT INTO schema_migrations (version, applied_at) VALUES
        (1, '2026-01-01T00:00:00Z'), (2, '2026-01-01T00:00:00Z'), (3, '2026-01-01T00:00:00Z'),
        (4, '2026-01-01T00:00:00Z'), (5, '2026-01-01T00:00:00Z'), (6, '2026-01-01T00:00:00Z'),
        (7, '2026-01-01T00:00:00Z');
      CREATE TABLE rules (
        id TEXT PRIMARY KEY, scope TEXT NOT NULL, bot_id TEXT, task_id TEXT, effect TEXT NOT NULL,
        match_json TEXT NOT NULL, label TEXT NOT NULL, source TEXT NOT NULL,
        created_at TEXT NOT NULL, expires_at TEXT
      );
      INSERT INTO rules (id, scope, bot_id, effect, match_json, label, source, created_at) VALUES
        ('rule_auto', 'bot', 'bot_p', 'allow', '{"tool":"Bash"}', 'Always allow Bash', 'auto', '2026-11-29T00:00:00Z'),
        ('rule_user', 'global', NULL, 'ask', '{"tool":"Bash"}', 'Ask Bash', 'user', '2026-12-01T00:00:00Z');
    `);
    raw.close();

    const store = new Store(file);
    const rows = store.db.prepare('SELECT id, source FROM rules ORDER BY id').all() as any[];
    expect(rows).toEqual([{ id: 'rule_user', source: 'user' }]);
    const v8 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 8').get() as
      | { version: number }
      | undefined;
    expect(v8?.version).toBe(8);
    store.close();
  });
});

describe('migration v9 (queued elevation)', () => {
  it('fresh DB stamps v9 and defaults message elevation off', () => {
    const store = tempStore();
    const v9 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 9').get() as
      | { version: number }
      | undefined;
    expect(v9?.version).toBe(9);
    const session = store.createSession('bot_v9', 'v9');
    const message = store.insertMessage({ sessionId: session.id, role: 'user', content: 'hi', queued: true });
    const row = store.db.prepare('SELECT elevated FROM messages WHERE id = ?').get(message.id) as
      | { elevated: number }
      | undefined;
    expect(row?.elevated).toBe(0);
    store.close();
  });

  it('upgrade adds elevated to an existing messages table and stamps v9', () => {
    const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-v8-upgrade-'));
    const file = path.join(dir, 'legacy.sqlite');
    const raw = new DatabaseSync(file);
    raw.exec(`
      CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL);
      INSERT INTO schema_migrations (version, applied_at) VALUES
        (1, '2026-01-01T00:00:00Z'), (2, '2026-01-01T00:00:00Z'), (3, '2026-01-01T00:00:00Z'),
        (4, '2026-01-01T00:00:00Z'), (5, '2026-01-01T00:00:00Z'), (6, '2026-01-01T00:00:00Z'),
        (7, '2026-01-01T00:00:00Z'), (8, '2026-01-01T00:00:00Z');
      CREATE TABLE messages (
        id TEXT PRIMARY KEY, session_id TEXT NOT NULL, role TEXT NOT NULL,
        content TEXT NOT NULL, created_at TEXT NOT NULL, run_id TEXT,
        pending INTEGER NOT NULL DEFAULT 0, queued INTEGER NOT NULL DEFAULT 0
      );
      INSERT INTO messages (id, session_id, role, content, created_at, queued)
        VALUES ('msg_old', 'sess_old', 'user', 'queued before v9', '2026-12-01T00:00:00Z', 1);
    `);
    raw.close();

    const store = new Store(file);
    const row = store.db.prepare("SELECT elevated FROM messages WHERE id = 'msg_old'").get() as
      | { elevated: number }
      | undefined;
    expect(row?.elevated).toBe(0);
    const v9 = store.db.prepare('SELECT version FROM schema_migrations WHERE version = 9').get() as
      | { version: number }
      | undefined;
    expect(v9?.version).toBe(9);
    store.close();
  });
});

describe('message flags (HW-7)', () => {
  it('marks the sentinel row as placeholder and keeps queued on parked user rows', () => {
    const store = tempStore();
    const session = store.createSession('bot_m', 'flags');
    const placeholder = store.insertMessage({
      sessionId: session.id,
      role: 'assistant',
      content: 'Working on it…',
      pending: true,
    });
    const queued = store.insertMessage({
      sessionId: session.id,
      role: 'user',
      content: 'buy the blue one',
      queued: true,
    });
    const normal = store.insertMessage({
      sessionId: session.id,
      role: 'assistant',
      content: 'Done — the order is placed.',
    });

    const rows = store.listMessages(session.id);
    const byId = new Map(rows.map((row) => [row.id, row]));
    // Placeholder is computed at read time; the stored text stays verbatim for the
    // desktop renderer's string match.
    expect(byId.get(placeholder.id)?.placeholder).toBe(true);
    expect(byId.get(placeholder.id)?.content).toBe('Working on it…');
    expect(byId.get(placeholder.id)?.pending).toBe(true);
    expect(byId.get(queued.id)?.queued).toBe(true);
    expect(byId.get(queued.id)?.placeholder).toBe(false);
    expect(byId.get(normal.id)?.queued).toBe(false);
    expect(byId.get(normal.id)?.placeholder).toBe(false);
    store.close();
  });

  it('does not flag similar but real content as placeholder', () => {
    const store = tempStore();
    const session = store.createSession('bot_m', 'near');
    const row = store.insertMessage({
      sessionId: session.id,
      role: 'assistant',
      content: 'Working on it… and here is what I found:',
      pending: true,
    });
    expect(store.listMessages(session.id).find((m) => m.id === row.id)?.placeholder).toBe(false);
    store.close();
  });
});
