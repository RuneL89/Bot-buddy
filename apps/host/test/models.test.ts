import { createHash } from 'node:crypto';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync, mkdirSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

// models.ts reads env at import time (paths.js + zcodeDir), so import dynamically.
let models: typeof import('../src/models.js');
let homeDir: string;
let zcodeDir: string;

beforeAll(async () => {
  homeDir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-home-'));
  zcodeDir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-zcode-'));
  process.env.BOTBUDDY_HOME = homeDir;
  process.env.BOTBUDDY_ZCODE_DIR = zcodeDir;
  mkdirSync(path.join(homeDir, 'logs'), { recursive: true }); // logger opens host.log at import
  mkdirSync(path.join(zcodeDir, 'v2'), { recursive: true });
  writeFileSync(
    path.join(zcodeDir, 'v2', 'provider_config.json'),
    JSON.stringify({
      schemaVersion: 1,
      apiKey: 'sk-FAKE-KEY-DO-NOT-LEAK',
      defaultModelSelection: { providerId: 'prov-a', modelId: 'm1', options: { reasoningLevel: 'high' } },
      config: {
        providerOrder: ['prov-a', 'prov-b', 'account:test-plan'],
        providerConfigRules: {
          providerRules: [
            { providerId: 'prov-a', providerName: 'Alpha', config: { modelOrder: ['m1', 'm2'] } },
            { providerId: 'prov-b', providerName: 'Beta', config: { modelOrder: [] } },
            { providerId: 'account:test-plan', config: { modelOrder: ['TM-1', 'TM-2'] } },
          ],
        },
        modelConfigRules: {
          providerModelRules: [{ providerId: 'prov-a', modelId: 'm2', config: { enabled: false } }],
          manualProviderModelRules: [],
        },
      },
    }),
    'utf8',
  );
  writeFileSync(
    path.join(zcodeDir, 'v2', 'config.json'),
    JSON.stringify({ provider: { 'prov-a': { enabled: true } } }),
    'utf8',
  );
  models = await import('../src/models.js');
});

afterAll(() => {
  delete process.env.BOTBUDDY_HOME;
  delete process.env.BOTBUDDY_ZCODE_DIR;
  rmSync(homeDir, { recursive: true, force: true });
  rmSync(zcodeDir, { recursive: true, force: true });
});

describe('zcode model inventory', () => {
  it('lists providers with disabled models filtered, without leaking key material', () => {
    const inventory = models.listModels();
    const alpha = inventory.providers.find((p) => p.id === 'prov-a');
    const beta = inventory.providers.find((p) => p.id === 'prov-b');
    const account = inventory.providers.find((p) => p.id === 'account:test-plan');
    expect(alpha?.models.map((m) => m.id)).toEqual(['m1']); // m2 disabled by model rule
    expect(alpha?.enabled).toBe(true);
    expect(beta).toBeUndefined(); // empty modelOrder → not listed
    expect(account?.source).toBe('account');
    expect(account?.label).toBe('Test Plan');
    expect(account?.models.map((m) => m.id)).toEqual(['TM-1', 'TM-2']);
    expect(inventory.providers.map((p) => p.id)).toEqual(['prov-a', 'account:test-plan']); // providerOrder respected
    expect(inventory.currentDefault).toBe('prov-a/m1$high');
    const serialized = JSON.stringify(inventory);
    expect(serialized).not.toContain('sk-FAKE-KEY-DO-NOT-LEAK');
  });

  it('parses model refs strictly', () => {
    expect(models.parseModelRef('prov-a/m1')).toEqual({ providerId: 'prov-a', modelId: 'm1' });
    expect(models.parseModelRef('prov-a/m1$high')).toEqual({
      providerId: 'prov-a',
      modelId: 'm1',
      reasoningLevel: 'high',
    });
    expect(models.parseModelRef('nomodel')).toBeNull();
    expect(models.parseModelRef('prov-a/')).toBeNull();
    expect(models.parseModelRef('prov-a/$')).toBeNull();
  });
});

describe('applyModelForSpawn', () => {
  it('writes the default, then restores the original bytes', () => {
    const file = path.join(zcodeDir, 'v2', 'provider_config.json');
    const original = readFileSync(file);
    const originalHash = createHash('sha256').update(original).digest('hex');

    const restore = models.applyModelForSpawn({ providerId: 'prov-a', modelId: 'm9' });
    const applied = JSON.parse(readFileSync(file, 'utf8'));
    expect(applied.defaultModelSelection).toEqual({ providerId: 'prov-a', modelId: 'm9' });
    expect(applied.config.defaultModelSelection).toEqual({ providerId: 'prov-a', modelId: 'm9' });
    expect(applied.config.providerConfigRules.providerRules).toHaveLength(3); // untouched payload
    expect(existsSync(path.join(homeDir, 'backups', 'provider_config.original.json'))).toBe(true);

    restore();
    expect(createHash('sha256').update(readFileSync(file)).digest('hex')).toBe(originalHash);
  });

  it('is a safe no-op when provider_config.json is missing', () => {
    const file = path.join(zcodeDir, 'v2', 'provider_config.json');
    const original = readFileSync(file);
    rmSync(file);
    const restore = models.applyModelForSpawn({ providerId: 'x', modelId: 'y' });
    expect(() => restore()).not.toThrow();
    writeFileSync(file, original);
  });
});
