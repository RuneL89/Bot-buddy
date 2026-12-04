import { mkdtempSync, mkdirSync, rmSync, writeFileSync, existsSync, statSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { findBuiltinProviderConfig, resolveZcodeSpawnEntry } from '../src/runner.js';

let roots: string[] = [];

function sandbox(): string {
  const root = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-climirror-'));
  roots.push(root);
  return root;
}

afterEach(() => {
  for (const root of roots) rmSync(root, { recursive: true, force: true });
  roots = [];
});

describe('zcode cli mirror', () => {
  it('keeps the source entry when the original layout has provider/ beside the cli', () => {
    const root = sandbox();
    const entry = path.join(root, 'glm', 'zcode.cjs');
    mkdirSync(path.join(root, 'glm', 'provider'), { recursive: true });
    writeFileSync(entry, 'cli');
    writeFileSync(path.join(root, 'glm', 'provider', 'zcode-builtin.json'), '{}');
    expect(findBuiltinProviderConfig(entry)).toBe(path.join(root, 'glm', 'provider', 'zcode-builtin.json'));
    expect(resolveZcodeSpawnEntry(entry, path.join(root, 'mirror'))).toBe(entry);
  });

  it('mirrors entry + provider config for the relocated ZCode 2026-12 layout', () => {
    const root = sandbox();
    const entry = path.join(root, 'resources', 'glm', 'zcode.cjs');
    mkdirSync(path.join(root, 'resources', 'glm'), { recursive: true });
    mkdirSync(path.join(root, 'resources', 'config', 'provider'), { recursive: true });
    writeFileSync(entry, 'cli-v2');
    const builtin = path.join(root, 'resources', 'config', 'provider', 'zcode-builtin.json');
    writeFileSync(builtin, '{"providers":[]}');

    const mirrorDir = path.join(root, 'mirror');
    const spawnEntry = resolveZcodeSpawnEntry(entry, mirrorDir);
    expect(spawnEntry).toBe(path.join(mirrorDir, 'zcode.cjs'));
    expect(existsSync(path.join(mirrorDir, 'provider', 'zcode-builtin.json'))).toBe(true);
    expect(statSync(spawnEntry).size).toBe(statSync(entry).size);
  });

  it('re-syncs the mirror when the app update replaces the cli bundle', () => {
    const root = sandbox();
    const entry = path.join(root, 'resources', 'glm', 'zcode.cjs');
    mkdirSync(path.join(root, 'resources', 'glm'), { recursive: true });
    mkdirSync(path.join(root, 'resources', 'config', 'provider'), { recursive: true });
    writeFileSync(entry, 'cli-v2');
    writeFileSync(path.join(root, 'resources', 'config', 'provider', 'zcode-builtin.json'), '{}');
    const mirrorDir = path.join(root, 'mirror');
    resolveZcodeSpawnEntry(entry, mirrorDir);
    writeFileSync(entry, 'cli-v3-with-more-code');
    const spawnEntry = resolveZcodeSpawnEntry(entry, mirrorDir);
    expect(statSync(spawnEntry).size).toBe(statSync(entry).size);
    expect(statSync(spawnEntry).mtimeMs).toBeGreaterThanOrEqual(statSync(entry).mtimeMs);
  });

  it('falls back to the source entry when no builtin config exists anywhere', () => {
    const root = sandbox();
    const entry = path.join(root, 'glm', 'zcode.cjs');
    mkdirSync(path.join(root, 'glm'), { recursive: true });
    writeFileSync(entry, 'cli');
    expect(findBuiltinProviderConfig(entry)).toBeNull();
    expect(resolveZcodeSpawnEntry(entry, path.join(root, 'mirror'))).toBe(entry);
    expect(existsSync(path.join(root, 'mirror'))).toBe(false);
  });
});
