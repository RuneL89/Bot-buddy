import { execFileSync, spawn, type ChildProcessByStdio } from 'node:child_process';
import { existsSync, mkdirSync } from 'node:fs';
import path from 'node:path';
import { log } from './logger.js';

export interface RemoteFrame {
  w: number;
  h: number;
  jpeg: string;
}

/**
 * HW-5/R4-01 pure input math, split out of the routes so the unit tests can pin the exact
 * argv the helper receives without ever spawning bbremote.exe.
 */

/**
 * `/remote/move` body → `move` argv. The phone sends fractions of the frame (it knows the
 * frame size only as w×h), the laptop needs whole pixels. Clamped to one screen per call.
 */
export function moveArgs(frame: RemoteFrame, dxPct: number, dyPct: number): string[] {
  const dx = Math.round(sanitizePct(dxPct) * frame.w);
  const dy = Math.round(sanitizePct(dyPct) * frame.h);
  return ['move', String(dx), String(dy)];
}

/**
 * `/remote/click` body → `click` argv. With fractions the click pre-moves to that absolute
 * point (direct mode). WITHOUT fractions it clicks at the cursor's current spot (`cur`) —
 * trackpad mode: the pointer has already been moved by drag, and a tap must not teleport it.
 */
export function clickArgs(
  body: { xPct?: number; yPct?: number; button?: string },
  frame: RemoteFrame,
): string[] {
  const button = body.button === 'right' ? 'right' : 'left';
  const hasPoint = body.xPct !== undefined && body.yPct !== undefined;
  if (!hasPoint) return ['click', 'cur', button];
  const x = Math.round(sanitizeUnit(body.xPct) * frame.w);
  const y = Math.round(sanitizeUnit(body.yPct) * frame.h);
  return ['click', String(x), String(y), button];
}

function sanitizePct(v: number | undefined): number {
  const n = Number(v ?? 0) || 0;
  return Math.min(1, Math.max(-1, n));
}

function sanitizeUnit(v: number | undefined): number {
  const n = Number(v ?? 0) || 0;
  return Math.min(1, Math.max(0, n));
}

const HELPER_DIR = path.join(import.meta.dirname ?? '.', '..', 'native', 'build');
const HELPER_SRC = path.join(import.meta.dirname ?? '.', '..', 'native', 'bbremote.cs');
const HELPER_EXE = path.join(HELPER_DIR, 'bbremote.exe');
const CSC_CANDIDATES = [
  'C:\\Windows\\Microsoft.NET\\Framework64\\v4.0.30319\\csc.exe',
  'C:\\Windows\\Microsoft.NET\\Framework\\v4.0.30319\\csc.exe',
];

/**
 * Screen capture + input injection via the small csc-built helper. One long-lived
 * `bbremote screen` child streams JSON frame lines; input commands spawn short-lived
 * children. The laptop keeps its real screen coordinates — clients only send fractions.
 */
export class RemoteControl {
  private capture: ChildProcessByStdio<null, import('node:stream').Readable, import('node:stream').Readable> | null = null;
  private captureKey = '';
  private latest: RemoteFrame | null = null;
  private lastAuditAt = 0;

  helperPath(): string {
    if (existsSync(HELPER_EXE)) return HELPER_EXE;
    return this.build();
  }

  /** Compile once with the system csc — no extra toolchain on stock Windows. */
  private build(): string {
    const csc = CSC_CANDIDATES.find((candidate) => existsSync(candidate));
    if (!csc || !existsSync(HELPER_SRC)) {
      log.warn('bbremote.exe missing and no csc to build it; remote control unavailable');
      return '';
    }
    try {
      mkdirSync(HELPER_DIR, { recursive: true });
      execFileSync(csc, [
        '-nologo', '-target:exe', `-out:${HELPER_EXE}`,
        '-r:System.Drawing.dll', '-r:System.Windows.Forms.dll',
        HELPER_SRC,
      ], { windowsHide: true, timeout: 60_000 });
      log.info({ helper: HELPER_EXE }, 'bbremote.exe built');
      return HELPER_EXE;
    } catch (error) {
      log.warn({ error }, 'bbremote build failed; remote control unavailable');
      return '';
    }
  }

  /** Latest frame, starting (or restarting with new params) the stream child as needed. */
  async screen(quality = 55, scale = 1.0, fps = 2): Promise<RemoteFrame | null> {
    const key = `${quality}|${scale}|${fps}`;
    if (!this.capture || this.captureKey !== key) this.startStream(quality, scale, fps);
    return this.latest;
  }

  /** The cached frame without (re)starting anything — the SSE/NDJSON stream route reads this. */
  current(): RemoteFrame | null {
    return this.latest;
  }

  private startStream(quality: number, scale: number, fps: number): void {
    const helper = this.helperPath();
    if (!helper) return;
    this.stopStream();
    this.captureKey = `${quality}|${scale}|${fps}`;
    try {
      const child = spawn(helper, ['screen', String(fps), String(quality), String(scale)], {
        windowsHide: true,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      child.stdout.setEncoding('utf8');
      let pending = '';
      child.stdout.on('data', (chunk: string) => {
        pending += chunk;
        let index: number;
        while ((index = pending.indexOf('\n')) >= 0) {
          const line = pending.slice(0, index).trim();
          pending = pending.slice(index + 1);
          if (!line) continue;
          try {
            this.latest = JSON.parse(line) as RemoteFrame;
            if (Date.now() - this.lastAuditAt > 5 * 60_000) {
              this.lastAuditAt = Date.now();
              // Capture activity is audited sparsely; input commands stay local to the session.
              log.info({ w: this.latest.w, h: this.latest.h }, 'remote screen stream active');
            }
          } catch {
            /* partial line */
          }
        }
      });
      child.stderr.on('data', () => { /* helper chatter */ });
      child.on('exit', () => {
        if (this.capture === child) this.capture = null;
      });
      this.capture = child;
    } catch (error) {
      log.warn({ error }, 'failed to start bbremote screen stream');
      this.capture = null;
    }
  }

  /** One-shot input command: click/type/key/scroll with absolute screen coordinates. */
  input(args: string[]): Promise<boolean> {
    const helper = this.helperPath();
    if (!helper) return Promise.resolve(false);
    return new Promise((resolve) => {
      try {
        const child = spawn(helper, args, { windowsHide: true, stdio: 'ignore' });
        child.on('exit', (code) => resolve(code === 0));
        child.on('error', () => resolve(false));
      } catch {
        resolve(false);
      }
    });
  }

  stop(): void {
    this.stopStream();
  }

  private stopStream(): void {
    if (this.capture) {
      try {
        this.capture.kill();
      } catch {
        /* ignore */
      }
      this.capture = null;
    }
  }
}
