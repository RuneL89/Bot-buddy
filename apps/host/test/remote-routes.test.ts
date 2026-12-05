import { mkdtempSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { hashToken } from '../src/devices.js';
import { Store } from '../src/store.js';
import { buildTailnetApp } from '../src/tailnet.js';
import { clickArgs, moveArgs } from '../src/remote.js';

function tempStore(): Store {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-remote-'));
  return new Store(path.join(dir, 'test.sqlite'));
}

const FRAME = { w: 1920, h: 1080, jpeg: 'x' };

/**
 * Sprint 11 (HW-5/R4): the phone's Remote v2 talks to /remote/stream (frames) and
 * /remote/move (trackpad drag) + /remote/click (tap). The helper is never spawned in
 * tests — the allowlist gate is proven with a stub route table, the input argv math with
 * the pure helpers the routes call.
 */
describe('remote input math', () => {
  it('maps move fractions to whole pixels, clamped to one screen', () => {
    expect(moveArgs(FRAME, 0.1, -0.05)).toEqual(['move', '192', '-54']);
    expect(moveArgs(FRAME, 5, -5)).toEqual(['move', '1920', '-1080']); // clamp ±1
    expect(moveArgs(FRAME, undefined as unknown as number, 0)).toEqual(['move', '0', '0']);
  });

  it('click with coordinates pre-moves (direct mode), without clicks at the cursor', () => {
    expect(clickArgs({ xPct: 0.5, yPct: 0.25, button: 'left' }, FRAME))
      .toEqual(['click', '960', '270', 'left']);
    expect(clickArgs({ xPct: 1.4, yPct: -3, button: 'right' }, FRAME))
      .toEqual(['click', '1920', '0', 'right']); // unit-clamped
    expect(clickArgs({ button: 'right' }, FRAME)).toEqual(['click', 'cur', 'right']);
    expect(clickArgs({}, FRAME)).toEqual(['click', 'cur', 'left']);
    expect(clickArgs({ button: 'right', xPct: 0.5, yPct: 0.5 }, FRAME))
      .toEqual(['click', '960', '540', 'right']);
  });
});

describe('device allowlist for the remote surface', () => {
  it('admits /remote/stream and /remote/move, still blocks strangers', async () => {
    const store = tempStore();
    const device = store.createDevice({ name: 'Test Phone', tokenHash: hashToken('devtoken') });
    const tailnet = buildTailnetApp({
      store,
      // Stub route table: only the allowlist hook is under test — no RemoteControl here.
      registerApi: (api) => {
        api.get('/remote/stream', async () => ({ ok: true }));
        api.post('/remote/move', async () => ({ ok: true }));
      },
    });
    const headers = { authorization: 'Bearer devtoken', 'x-bb-device': device.id };

    const stream = await tailnet.inject({ method: 'GET', url: '/remote/stream?q=55&s=1&f=2', headers });
    expect(stream.statusCode).toBe(200);
    const move = await tailnet.inject({ method: 'POST', url: '/remote/move', headers, payload: { dxPct: 0.01, dyPct: 0 } });
    expect(move.statusCode).toBe(200);

    // Unknown remote verb still refused (the allowlist stays explicit).
    const nope = await tailnet.inject({ method: 'POST', url: '/remote/reboot', headers, payload: {} });
    expect(nope.statusCode).toBe(403);
    // Wrong token still refused.
    const stranger = await tailnet.inject({ method: 'GET', url: '/remote/stream', headers: { authorization: 'Bearer nope', 'x-bb-device': device.id } });
    expect(stranger.statusCode).toBe(401);
    store.close();
  });
});
