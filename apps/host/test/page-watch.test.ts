import { describe, expect, it } from 'vitest';
import { evaluatePredicate, parsePredicate } from '../src/page-watch.js';

function probe(overrides: Partial<{ url: string; text: string; has: boolean }> = {}) {
  return {
    url: () => overrides.url ?? 'https://shop.example/order',
    text: async () => overrides.text ?? '',
    hasSelector: async () => overrides.has ?? false,
  };
}

describe('page wait predicates', () => {
  it('parses text/selector/url conditions', () => {
    expect(parsePredicate({ predicate: 'text Order confirmed appears' })).toEqual({ text: 'Order confirmed' });
    expect(parsePredicate({ predicate: 'selector #done appears' })).toEqual({ selector: '#done' });
    const parsed = parsePredicate({ url: 'shop\\.example', predicate: 'anything at all' });
    expect(parsed.urlMatch).toBeInstanceOf(RegExp);
    expect(parsed.text).toBe('anything at all');
    expect(parsePredicate({})).toEqual({});
  });

  it('matches text predicates case-insensitively', async () => {
    const parsed = parsePredicate({ predicate: 'text ORDER CONFIRMED appears' });
    expect(await evaluatePredicate(parsed, probe({ text: 'Your order confirmed. Thanks!' }))).toBe(true);
    expect(await evaluatePredicate(parsed, probe({ text: 'still processing' }))).toBe(false);
  });

  it('requires the url to match when given', async () => {
    const parsed = parsePredicate({ url: 'example\\.com', predicate: 'text paid appears' });
    expect(await evaluatePredicate(parsed, probe({ url: 'https://other.net/x', text: 'you paid' }))).toBe(false);
    expect(
      await evaluatePredicate(parsed, probe({ url: 'https://shop.example.com/order', text: 'you paid' })),
    ).toBe(true);
  });

  it('never matches an empty predicate', async () => {
    expect(await evaluatePredicate({}, probe({ text: 'anything' }))).toBe(false);
  });

  it('treats probe errors as no-match', async () => {
    const parsed = parsePredicate({ predicate: 'text x appears' });
    const bad = {
      url: () => {
        throw new Error('page closed');
      },
      text: async () => '',
      hasSelector: async () => false,
    };
    expect(await evaluatePredicate(parsed, bad)).toBe(false);
  });
});
