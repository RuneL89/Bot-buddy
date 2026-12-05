import { execFile } from 'node:child_process';

/**
 * HW-1 (sprint 8): the two laptop facts Node itself cannot see — the Windows battery
 * (charge %, plugged-in) and whether the session is locked. `node:os` has no battery API
 * and the lock state lives only in the session process list, so both come from one
 * PowerShell one-shot (spawning a shell is the expensive part; one process for both facts),
 * cached for 30 s — the phone polls this at most once per screen visit.
 */

export interface PowerLockInfo {
  /** 0-100, or null when the machine has no battery (desktop PC / probe failed). */
  batteryPercent: number | null;
  /** On AC power, or null when unknown (no battery / probe failed). */
  charging: boolean | null;
  /** The Windows lock screen (LogonUI process) is showing. */
  sessionLocked: boolean;
}

const CACHE_MS = 30_000;
let cache: { at: number; value: PowerLockInfo } | null = null;

function run(command: string, args: string[], timeoutMs = 4000): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(command, args, { windowsHide: true, timeout: timeoutMs }, (error, stdout) => {
      if (error) reject(error);
      else resolve(String(stdout ?? ''));
    });
  });
}

// Windows PowerShell usually answers in well under 2 s; a missing shell fails instantly
// with ENOENT, so the candidate list costs nothing extra. The 4 s ceiling keeps a wedged
// shell from holding the route (and its callers) hostage.
const POWERSHELL_CANDIDATES = ['powershell.exe', 'pwsh.exe'];

/**
 * One command answers both questions: Win32_Battery for charge % and AC state,
 * the LogonUI process for the lock screen. Output is `charge|charging|locked`;
 * a machine without a battery prints `null|null|…`. BatteryStatus 1 is "Discharging" —
 * every other status means the machine is on AC (2="AC", 3="Fully Charged", …).
 */
const PROBE_SCRIPT =
  "$ErrorActionPreference='SilentlyContinue'; " +
  '$b = Get-CimInstance Win32_Battery | Select-Object -First 1; ' +
  '$locked = (Get-Process -Name LogonUI) -ne $null; ' +
  'if ($b) { "$([int]$b.EstimatedChargeRemaining)|$($b.BatteryStatus -ne 1)|$locked" } ' +
  'else { "null|null|$locked" }';

async function probePowerAndLock(): Promise<PowerLockInfo> {
  for (const shell of POWERSHELL_CANDIDATES) {
    try {
      const out = (await run(shell, ['-NoProfile', '-NonInteractive', '-Command', PROBE_SCRIPT])).trim();
      const [charge, charging, locked] = out.split('|');
      if (charge === undefined) continue;
      return {
        batteryPercent: charge === 'null' ? null : Math.max(0, Math.min(100, Number(charge))),
        charging: charging === 'null' ? null : charging === 'True',
        sessionLocked: locked === 'True',
      };
    } catch {
      /* shell missing or failed — try the next candidate */
    }
  }
  // Probe failed entirely: report no battery knowledge, never claim a lock that isn't there.
  return { batteryPercent: null, charging: null, sessionLocked: false };
}

/** Battery + lock state, cached [CACHE_MS] so route polls don't spawn shells. */
export async function readPowerAndLock(): Promise<PowerLockInfo> {
  const now = Date.now();
  if (cache && now - cache.at < CACHE_MS) return cache.value;
  const value = await probePowerAndLock();
  cache = { at: now, value };
  return value;
}

/** Test hook: drop the cache so a test observes a fresh probe. */
export function resetPowerLockCache(): void {
  cache = null;
}
