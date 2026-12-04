import { createHash, randomBytes } from 'node:crypto';
import type { Store } from './store.js';
import { log } from './logger.js';

/** SHA-256 of a bearer token — the only form stored at rest. */
export function hashToken(token: string): string {
  return createHash('sha256').update(token).digest('hex');
}

const CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'; // no I/L/O/0/1
const CODE_TTL_MS = 5 * 60_000;
const MAX_ATTEMPTS = 10;

export interface PairingOffer {
  code: string;
  expiresAt: string;
}

/**
 * One-time pairing codes for phone clients. Codes live in memory for 5 minutes and
 * burn after too many wrong attempts; a successful claim exchanges the code for a
 * long-lived device token stored hashed in the devices table.
 */
export class PairingBroker {
  private offers = new Map<string, { expiresAt: number; attempts: number; name: string }>();

  constructor(private readonly store: Store) {}

  mint(deviceName: string): PairingOffer {
    this.sweep();
    const bytes = randomBytes(8);
    let raw = '';
    for (let i = 0; i < 8; i += 1) raw += CODE_ALPHABET[bytes[i] % CODE_ALPHABET.length];
    const code = `${raw.slice(0, 4)}-${raw.slice(4)}`;
    this.offers.set(hashToken(code), {
      expiresAt: Date.now() + CODE_TTL_MS,
      attempts: 0,
      name: deviceName,
    });
    return { code, expiresAt: new Date(Date.now() + CODE_TTL_MS).toISOString() };
  }

  /** Exchange a pairing code for a device token. Throws when the code is unknown, stale or burned. */
  claim(code: string, requestedName?: string): { device: any; token: string } {
    const key = hashToken(String(code ?? '').trim().toUpperCase());
    const offer = this.offers.get(key);
    if (!offer) throw new Error('unknown pairing code');
    if (Date.now() > offer.expiresAt) {
      this.offers.delete(key);
      throw new Error('pairing code expired');
    }
    offer.attempts += 1;
    if (offer.attempts > MAX_ATTEMPTS) {
      this.offers.delete(key);
      throw new Error('pairing code burned after too many attempts');
    }
    this.offers.delete(key);
    const token = randomBytes(32).toString('hex');
    const name = (requestedName ?? offer.name ?? 'Phone').slice(0, 60);
    const device = this.store.createDevice({ name, tokenHash: hashToken(token) });
    this.store.appendAudit({ actor: 'owner', decision: 'allow', resultSummary: `device paired: ${name}` });
    log.info({ deviceId: device.id, name }, 'device paired');
    return { device, token };
  }

  private sweep(): void {
    const now = Date.now();
    for (const [key, offer] of this.offers) {
      if (now > offer.expiresAt) this.offers.delete(key);
    }
  }
}
