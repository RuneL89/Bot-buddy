import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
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
