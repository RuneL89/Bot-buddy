import { EventEmitter } from 'node:events';
import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { ApprovalManager, approvalTitle } from '../src/approvals.js';
import { PolicyEngine } from '../src/policy.js';
import { Store } from '../src/store.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-approvals-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

describe('approval titles (HW-7)', () => {
  it('humanises tool names the same way the phone does', () => {
    expect(approvalTitle('mcp__botbuddy-shell__run_command')).toBe('Run command');
    expect(approvalTitle('mcp__botbuddy-browser__read_page')).toBe('Read page');
    expect(approvalTitle('mcp__botbuddy-fs__delete_file')).toBe('Delete file');
    expect(approvalTitle('Bash')).toBe('Bash');
    expect(approvalTitle('write_file.v2')).toBe('Write file v2');
    expect(approvalTitle('')).toBe('Tool');
  });

  it('approval.created carries a non-empty title', async () => {
    const store = tempStore();
    const events = new EventEmitter();
    const approvals = new ApprovalManager(store, new PolicyEngine(store), events);

    let seen: any = null;
    events.on('approval.created', (approval) => {
      seen = approval;
      // Decide inside the handler so authorize() resolves without waiting out the hook window.
      approvals.decide(approval.id, 'allow', 'once', 'test');
    });

    const result = await approvals.authorize({
      toolName: 'mcp__botbuddy-shell__run_command',
      input: { command: 'rm temp.txt' },
      botId: 'bot_title',
      origin: 'chat',
    });
    expect(result.decision).toBe('allow');
    expect(typeof seen?.title).toBe('string');
    expect(seen.title.length).toBeGreaterThan(0);
    expect(seen.title).toBe('Run command');
    store.close();
  });

  it('GET-list rows can be titled without touching the schema', () => {
    // The /approvals route maps approvalTitle over listApprovals rows; the row itself
    // keeps snake_case columns. Pin the pure part.
    expect(approvalTitle('mcp__botbuddy-gmail__send')).toBe('Send');
    expect(approvalTitle('  ')).toBe('Tool');
  });
});
