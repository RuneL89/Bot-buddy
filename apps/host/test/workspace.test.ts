import { describe, expect, it } from 'vitest';
import { composePrompt } from '../src/workspace.js';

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
});
