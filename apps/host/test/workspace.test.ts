import { mkdtempSync } from 'node:fs';
import { readFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { composePrompt, ensureBotWorkspace } from '../src/workspace.js';

describe('composePrompt', () => {
  it('injects the addresses block on new sessions', () => {
    const prompt = composePrompt({
      botName: 'Buddy',
      userText: 'how fast is delivery to me?',
      memoryDigest: '- prefers concise replies',
      addressesDigest: '- Home: Mannerheimintie 12, 00100, Helsinki, Finland',
      isNewSession: true,
    });
    expect(prompt).toContain('Owner addresses (use for delivery/shipping questions):');
    expect(prompt).toContain('- Home: Mannerheimintie 12');
    expect(prompt).toContain('Known owner context (from memory):');
    expect(prompt).toContain('how fast is delivery to me?');
  });

  it('always carries the add-address rule, with or without saved addresses', () => {
    const fresh = composePrompt({ botName: 'Buddy', userText: 'hi', isNewSession: true });
    expect(fresh).toContain('Owner addresses: none saved yet.');
    expect(fresh).toContain('When the owner asks you to add an address');
    expect(fresh).toContain('Google Maps');
    expect(fresh).toContain('bb-widget');
    expect(fresh).toContain('order-status');
    expect(fresh).toContain('image is REQUIRED');
    expect(fresh).toContain('Never guess a value');
    expect(fresh).toContain('do NOT probe APIs');

    const withAddresses = composePrompt({
      botName: 'Buddy',
      userText: 'hi',
      addressesDigest: '- Home: somewhere',
      isNewSession: true,
    });
    expect(withAddresses).toContain('Owner addresses (use for delivery/shipping questions):');
    expect(withAddresses).not.toContain('none saved yet');
    expect(withAddresses).toContain('mcp__botbuddy-memory__add_owner_address');
  });

  it('skips context on resumed turns', () => {
    const resumed = composePrompt({
      botName: 'Buddy',
      userText: 'and to my work?',
      addressesDigest: '- Home: somewhere',
      isNewSession: false,
    });
    expect(resumed).toBe('and to my work?');
  });

  it('carries the vault-capture doctrine on new sessions (HW-18, docs/VAULT_PLAN.md §6.4)', () => {
    const prompt = composePrompt({ botName: 'Buddy', userText: 'buy this', isNewSession: true });
    expect(prompt).toContain('call botbuddy-vault/request_entry with the exact kind, site and wanted field names');
    expect(prompt).toContain('Never ask the owner for credentials or secrets in chat text');
    expect(prompt).toContain('never print secret values');
    expect(prompt).toContain('the values themselves are never shown to you');
  });

  it('writes the vault doctrine into the per-bot AGENTS.md', () => {
    const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-ws-'));
    const ws = ensureBotWorkspace({ name: 'Buddy', slug: 'buddy', workspacePath: dir } as any);
    const agents = readFileSync(path.join(ws, 'AGENTS.md'), 'utf8');
    expect(agents).toContain('botbuddy-vault/request_entry');
    expect(agents).toContain('Never ask the owner for credentials or secrets in chat text');
  });
});
