import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { beforeEach, describe, expect, it } from 'vitest';
import { PolicyEngine } from '../src/policy.js';
import { Store } from '../src/store.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-test-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

describe('policy engine', () => {
  let store: Store;
  let policy: PolicyEngine;

  beforeEach(() => {
    store = tempStore();
    policy = new PolicyEngine(store);
  });

  it('defaults A4 to ask and A2 to allow', () => {
    const ask = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'rm x.txt' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(ask.decision).toBe('ask');
    expect(ask.actionClass).toBe('A4');

    const allow = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'mkdir x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(allow.decision).toBe('allow');
  });

  it('hard deny cannot be overridden', () => {
    store.insertRule({
      scope: 'global',
      effect: 'allow',
      matchJson: JSON.stringify({}),
      label: 'allow all',
    });
    const decision = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'format c:' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(decision.decision).toBe('deny');
    expect(decision.hardDenyReason).toBeTruthy();
  });

  it('ask-first beats allow', () => {
    store.insertRule({
      scope: 'global',
      effect: 'allow',
      matchJson: JSON.stringify({ tool: 'Bash' }),
      label: 'allow bash',
    });
    store.insertRule({
      scope: 'global',
      effect: 'ask',
      matchJson: JSON.stringify({ tool: 'Bash' }),
      label: 'ask bash always',
    });
    const decision = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'mkdir x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(decision.decision).toBe('ask');
  });

  it('allow rules auto-approve', () => {
    store.insertRule({
      scope: 'global',
      effect: 'allow',
      matchJson: JSON.stringify({ tool: 'Bash' }),
      label: 'allow bash',
    });
    const decision = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'rm x.txt' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(decision.decision).toBe('allow');
  });

  it('per-task elevation covers sends but never payments or deny', () => {
    const task = store.createTask({
      botId: 'bot_test',
      title: 'test',
      goal: 'test',
      origin: 'chat',
      autonomy: 'elevated',
    });
    const send = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__send',
      input: { to: 'a@b.c' },
      botId: 'bot_test',
      taskId: task.id,
      origin: 'chat',
    });
    expect(send.decision).toBe('allow');

    const pay = policy.evaluate({
      toolName: 'mcp__botbuddy-browser__pay_with_saved_card',
      input: {},
      botId: 'bot_test',
      taskId: task.id,
      origin: 'chat',
    });
    expect(pay.decision).toBe('ask');

    const wipe = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'format c:' },
      botId: 'bot_test',
      taskId: task.id,
      origin: 'chat',
    });
    expect(wipe.decision).toBe('deny');
  });

  it('honors Grok Bot-style tri-state tool permissions', () => {
    store.setToolPermission('botbuddy-gmail', 'send', 'always_allow');
    const allowed = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__send',
      input: { to: 'a@b.c' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(allowed.decision).toBe('allow');

    store.setToolPermission('local', '*', 'blocked');
    const blocked = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'mkdir x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(blocked.decision).toBe('deny');

    store.setToolPermission('botbuddy-gmail', 'search', 'needs_approval');
    const asked = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__search',
      input: { query: 'x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(asked.decision).toBe('ask');

    store.setToolPermission('botbuddy-browser', 'pay_with_saved_card', 'always_allow');
    const payment = policy.evaluate({
      toolName: 'mcp__botbuddy-browser__pay_with_saved_card',
      input: {},
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(payment.decision).toBe('ask');
  });

  it('applies read_only and run_everything modes without bypassing payments or deny', () => {
    store.setSetting('approvalMode', 'read_only');
    const read = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'git status' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(read.decision).toBe('allow');
    const write = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'mkdir x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(write.decision).toBe('deny');

    store.setSetting('approvalMode', 'run_everything');
    const ordinary = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'rm x.txt' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(ordinary.decision).toBe('allow');
    const pay = policy.evaluate({
      toolName: 'mcp__botbuddy-browser__pay_with_saved_card',
      input: {},
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(pay.decision).toBe('ask');
    const wipe = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'format c:' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(wipe.decision).toBe('deny');
  });
});

describe('autonomy pause', () => {
  let store: Store;
  let policy: PolicyEngine;

  beforeEach(() => {
    store = tempStore();
    policy = new PolicyEngine(store);
  });

  it('denies writes but allows reads while paused, and denies nothing harder than the deny list', () => {
    store.setSetting('autonomyPaused', true);

    const read = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'git status' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(read.decision).toBe('allow');

    const write = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'mkdir x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(write.decision).toBe('deny');
    expect(write.reason).toContain('autonomy is paused');

    const send = policy.evaluate({
      toolName: 'mcp__botbuddy-gmail__send',
      input: { to: 'a@b.c' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(send.decision).toBe('deny');

    // resumed → ordinary writes allowed again
    store.setSetting('autonomyPaused', false);
    const resumed = policy.evaluate({
      toolName: 'Bash',
      input: { command: 'mkdir x' },
      botId: 'bot_test',
      origin: 'chat',
    });
    expect(resumed.decision).toBe('allow');
  });
});
