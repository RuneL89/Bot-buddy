import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { secretsDir } from './paths.js';

function runPowerShell(script: string, input: string): string {
  return execFileSync(
    'powershell.exe',
    ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', script],
    { input, encoding: 'utf8', windowsHide: true, timeout: 30000 },
  ).trim();
}

const ENCRYPT_SCRIPT =
  '$s=[Console]::In.ReadToEnd(); $sec=ConvertTo-SecureString -String $s -AsPlainText -Force; ConvertFrom-SecureString -SecureString $sec';

const DECRYPT_SCRIPT =
  '$e=[Console]::In.ReadToEnd(); $sec=ConvertTo-SecureString -String $e.Trim(); $b=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec); [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b)';

function secretPath(id: string): string {
  const safe = id.replace(/[^A-Za-z0-9._-]/g, '_');
  return path.join(secretsDir, `${safe}.dpapi`);
}

export class Vault {
  constructor() {
    mkdirSync(secretsDir, { recursive: true });
  }

  /** Store a secret encrypted with the current Windows user's DPAPI key. */
  put(id: string, value: string): string {
    const encrypted = runPowerShell(ENCRYPT_SCRIPT, value);
    writeFileSync(secretPath(id), encrypted, { encoding: 'utf8', mode: 0o600 });
    return secretPath(id);
  }

  get(id: string): string | undefined {
    const file = secretPath(id);
    if (!existsSync(file)) return undefined;
    const encrypted = readFileSync(file, 'utf8');
    return runPowerShell(DECRYPT_SCRIPT, encrypted);
  }

  delete(id: string): void {
    rmSync(secretPath(id), { force: true });
  }

  has(id: string): boolean {
    return existsSync(secretPath(id));
  }
}
