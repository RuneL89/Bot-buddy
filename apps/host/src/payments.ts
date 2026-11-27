import { randomBytes } from 'node:crypto';

/**
 * One-time payment grants. A grant is minted only after the owner allowed an A5
 * (payment) approval card for that run; it binds run + declared merchant/amount + card,
 * expires in 120 s, and is consumed by the single card redemption. Card secrets are
 * never returned to any caller without a live grant.
 */

export interface PaymentGrant {
  token: string;
  runId: string;
  merchant: string;
  amountText: string;
  cardId?: string;
  expiresAt: number;
  consumed: boolean;
}

const TTL_MS = 120_000;
const GC_MS = 600_000;

export class PaymentTokenVault {
  private readonly grants = new Map<string, PaymentGrant>();

  mint(input: {
    runId: string;
    merchant: string;
    amountText: string;
    cardId?: string;
    approvalOk: boolean;
  }): PaymentGrant {
    if (!input.approvalOk) {
      throw new Error('payment approval has not been granted for this run');
    }
    if (!input.merchant.trim() || !input.amountText.trim()) {
      throw new Error('merchant and amountText are required');
    }
    for (const [key, grant] of this.grants) {
      if (grant.consumed || Date.now() > grant.expiresAt + GC_MS) this.grants.delete(key);
    }
    const grant: PaymentGrant = {
      token: randomBytes(24).toString('hex'),
      runId: input.runId,
      merchant: input.merchant.trim().slice(0, 200),
      amountText: input.amountText.trim().slice(0, 100),
      cardId: input.cardId,
      expiresAt: Date.now() + TTL_MS,
      consumed: false,
    };
    this.grants.set(grant.token, grant);
    return grant;
  }

  consume(token: string, expected?: { runId?: string }): PaymentGrant {
    const grant = this.grants.get(String(token ?? ''));
    if (!grant) throw new Error('invalid payment token');
    if (grant.consumed) throw new Error('payment token already used');
    if (Date.now() > grant.expiresAt) throw new Error('payment token expired');
    if (expected?.runId && grant.runId !== expected.runId) {
      throw new Error('payment token bound to another run');
    }
    grant.consumed = true;
    return grant;
  }
}
