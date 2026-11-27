import { describe, expect, it } from 'vitest';
import { PaymentTokenVault } from '../src/payments.js';

describe('payment token vault', () => {
  it('refuses to mint without an allowed A5 approval', () => {
    const vault = new PaymentTokenVault();
    expect(() =>
      vault.mint({ runId: 'run_1', merchant: 'ACME', amountText: '9.99', approvalOk: false }),
    ).toThrow('payment approval has not been granted');
  });

  it('mints with approval, consumes once, then rejects', () => {
    const vault = new PaymentTokenVault();
    const grant = vault.mint({ runId: 'run_1', merchant: 'ACME', amountText: '9.99', approvalOk: true });
    expect(grant.token).toHaveLength(48);
    expect(grant.consumed).toBe(false);

    const used = vault.consume(grant.token, { runId: 'run_1' });
    expect(used.merchant).toBe('ACME');
    expect(used.amountText).toBe('9.99');
    expect(used.consumed).toBe(true);

    expect(() => vault.consume(grant.token)).toThrow('already used');
  });

  it('rejects unknown tokens and other-run tokens', () => {
    const vault = new PaymentTokenVault();
    expect(() => vault.consume('deadbeef')).toThrow('invalid payment token');
    const grant = vault.mint({ runId: 'run_1', merchant: 'ACME', amountText: '1.00', approvalOk: true });
    expect(() => vault.consume(grant.token, { runId: 'run_other' })).toThrow('bound to another run');
  });

  it('expires grants after the TTL', () => {
    const vault = new PaymentTokenVault();
    const grant = vault.mint({ runId: 'run_1', merchant: 'ACME', amountText: '1.00', approvalOk: true });
    // simulate expiry without sleeping: consume the clock by shifting expiresAt
    (vault as unknown as { grants: Map<string, { expiresAt: number }> }).grants.get(grant.token)!.expiresAt =
      Date.now() - 1;
    expect(() => vault.consume(grant.token)).toThrow('expired');
  });

  it('requires merchant and amount', () => {
    const vault = new PaymentTokenVault();
    expect(() => vault.mint({ runId: 'r', merchant: '  ', amountText: '1', approvalOk: true })).toThrow(
      'merchant and amountText',
    );
  });
});
