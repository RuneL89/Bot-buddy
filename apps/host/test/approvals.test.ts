import { EventEmitter } from 'node:events';
import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { ApprovalManager, alwaysAllowMatch, approvalTitle } from '../src/approvals.js';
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

describe('narrow always-allow (D-AP-10)', () => {
  it('derives a target-scoped match and human label for each tool family', () => {
    const gmail = alwaysAllowMatch('mcp__botbuddy-gmail__send', { to: 'a@x.com', subject: 'hi' });
    expect(gmail.match).toEqual({ tool: 'mcp__botbuddy-gmail__send', recipient: 'a@x.com' });
    expect(gmail.label).toBe('Always allow Gmail send: to a@x.com');

    const gmailNamed = alwaysAllowMatch('mcp__botbuddy-gmail__reply', { to: 'Bob <bob@x.com>' });
    expect(gmailNamed.match).toEqual({ tool: 'mcp__botbuddy-gmail__reply', recipient: 'bob@x.com' });

    const calendar = alwaysAllowMatch('mcp__botbuddy-calendar__create_event', {
      attendees: ['a@x.com', 'b@x.com'],
    });
    expect(calendar.match).toEqual({ tool: 'mcp__botbuddy-calendar__create_event', recipient: 'a@x.com' });
    expect(calendar.label).toContain('a@x.com');

    const browser = alwaysAllowMatch('mcp__botbuddy-browser__upload_file', {
      url: 'https://shop.example/cart',
      path: 'C:\\tmp\\a.txt',
    });
    expect(browser.match).toEqual({ tool: 'mcp__botbuddy-browser__upload_file', domain: 'shop.example' });
    expect(browser.label).toContain('shop.example');

    const write = alwaysAllowMatch('Write', { file_path: 'C:\\Users\\owner\\notes\\a.txt' });
    expect(write.match).toEqual({ tool: 'Write', pathPrefix: 'C:\\Users\\owner\\notes\\a.txt' });
    expect(write.label).toContain('C:\\Users\\owner\\notes\\a.txt');

    const bash = alwaysAllowMatch('Bash', { command: 'rm temp.txt' });
    expect(bash.match).toEqual({ tool: 'Bash', commandPattern: '^rm temp\\.txt$' });
    expect(bash.label).toBe('Always allow Bash: rm temp.txt');

    const fallback = alwaysAllowMatch('mcp__mystery__do_thing', { foo: 'bar' });
    expect(fallback.match).toEqual({ tool: 'mcp__mystery__do_thing' });
    expect(fallback.label).toBe('Always allow Mystery do thing');
  });

  it('approving with scope always writes a narrow rule; same target allows, other target asks', () => {
    const store = tempStore();
    const policy = new PolicyEngine(store);
    const approvals = new ApprovalManager(store, policy, new EventEmitter());
    const approval = store.createApproval({
      toolName: 'mcp__botbuddy-gmail__send',
      actionClass: 'A3',
      argsRedactedJson: JSON.stringify({ to: 'a@x.com', subject: 'hello' }),
      argsHash: 'hash_1',
      riskSummary: 'send: send email — a@x.com',
      origin: 'chat',
    });
    approvals.decide(approval.id, 'allow', 'always', 'test');

    const rules = store.listAllRules() as any[];
    expect(rules).toHaveLength(1);
    expect(rules[0].source).toBe('auto');
    expect(rules[0].scope).toBe('bot');
    expect(JSON.parse(rules[0].match_json)).toEqual({
      tool: 'mcp__botbuddy-gmail__send',
      recipient: 'a@x.com',
    });
    expect(rules[0].label).toContain('a@x.com');

    const sameTarget = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__send',
      input: { to: 'a@x.com', subject: 'again' },
      botId: 'primary',
      origin: 'chat',
    });
    expect(sameTarget.decision).toBe('allow');
    expect(sameTarget.reason).toContain('allow rule');

    const otherTarget = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__send',
      input: { to: 'b@x.com', subject: 'elsewhere' },
      botId: 'primary',
      origin: 'chat',
    });
    expect(otherTarget.decision).toBe('ask');
    expect(otherTarget.actionClass).toBe('A3');
    store.close();
  });

  it('anchors the auto-derived Bash commandPattern: exact command allows, compound prefix asks', () => {
    const store = tempStore();
    const policy = new PolicyEngine(store);
    const approvals = new ApprovalManager(store, policy, new EventEmitter());
    const approval = store.createApproval({
      toolName: 'Bash',
      actionClass: 'A4',
      argsRedactedJson: JSON.stringify({ command: 'rm temp.txt' }),
      argsHash: 'hash_bash',
      riskSummary: 'Bash: delete — rm temp.txt',
      origin: 'chat',
    });
    approvals.decide(approval.id, 'allow', 'always', 'test');

    const rule = (store.listAllRules() as any[])[0];
    expect(JSON.parse(rule.match_json)).toEqual({
      tool: 'Bash',
      commandPattern: '^rm temp\\.txt$',
    });

    const exact = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'rm temp.txt' },
      botId: 'primary',
      origin: 'chat',
    });
    expect(exact.decision).toBe('allow');
    expect(exact.reason).toContain('allow rule');

    const compound = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'rm temp.txt && del C:\\Users\\owner\\Desktop\\important.txt' },
      botId: 'primary',
      origin: 'chat',
    });
    expect(compound.decision).toBe('ask');
    expect(compound.actionClass).toBe('A4');
    store.close();
  });
});
