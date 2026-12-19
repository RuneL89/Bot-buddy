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
  const builtinFile = path.join(zcodeDir, 'builtin.json');
  process.env.BOTBUDDY_ZCODE_BUILTIN = builtinFile;
  mkdirSync(path.join(homeDir, 'logs'), { recursive: true }); // logger opens host.log at import
  mkdirSync(path.join(zcodeDir, 'v2'), { recursive: true });
  writeFileSync(
    builtinFile,
    JSON.stringify({
      config: {
        modelConfigRules: {
          modelRules: [
            {
              modelMatch: '.*',
              config: { optionSpecs: { reasoningLevel: { values: ['disabled', 'enabled'] } } },
            },
            {
              modelMatch: '.*deepseek-flash.*',
              config: { optionSpecs: { reasoningLevel: { values: ['disabled', 'low', 'high', 'max'] } } },
            },
            {
              modelMatch: '(?:.*/)?glm[^/]*',
              config: { optionSpecs: { reasoningLevel: { values: ['low', 'high', 'max'] } } },
            },
          ],
          modelApiRules: [
            {
              modelMatch: '.*',
              apiTypeMatch: 'anthropic-messages',
              config: { optionSpecs: { reasoningLevel: { map: '{"thinking":{"type":"adaptive"}}' } } },
            },
          ],
          providerSiteRules: [],
          templateModelRules: [],
          builtinProviderModelRules: [],
        },
      },
    }),
    'utf8',
  );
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
            {
              providerId: 'prov-a',
              providerName: 'Alpha',
              config: {
                api: { type: 'anthropic-messages', baseUrl: 'https://example.test/v1' },
                modelOrder: ['m1', 'deepseek-flash', 'glm-5.3', 'meta-model', 'm2'],
              },
            },
            { providerId: 'prov-b', providerName: 'Beta', config: { modelOrder: [] } },
            { providerId: 'account:test-plan', config: { modelOrder: ['TM-1', 'TM-2'] } },
          ],
        },
        modelConfigRules: {
          providerModelRules: [
            { providerId: 'prov-a', modelId: 'm2', config: { enabled: false } },
            {
              providerId: 'prov-a',
              modelId: 'meta-model',
              config: {
                enabled: true,
                optionSpecs: {
                  reasoningLevel: { values: ['minimal', 'low', 'medium', 'high', 'xhigh'] },
                },
              },
            },
          ],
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
  delete process.env.BOTBUDDY_ZCODE_BUILTIN;
  rmSync(homeDir, { recursive: true, force: true });
  rmSync(zcodeDir, { recursive: true, force: true });
});

describe('zcode model inventory', () => {
  it('lists providers with disabled models filtered, without leaking key material', () => {
    const inventory = models.listModels();
    const alpha = inventory.providers.find((p) => p.id === 'prov-a');
    const beta = inventory.providers.find((p) => p.id === 'prov-b');
    const account = inventory.providers.find((p) => p.id === 'account:test-plan');
    expect(alpha?.models.map((m) => m.id)).toEqual(['m1', 'deepseek-flash', 'glm-5.3', 'meta-model']); // m2 disabled by model rule
    expect(alpha?.enabled).toBe(true);
    expect(beta).toBeUndefined(); // empty modelOrder → not listed
    expect(account?.source).toBe('account');
    expect(account?.label).toBe('Test Plan');
    expect(account?.models.map((m) => m.id)).toEqual(['TM-1', 'TM-2']);
    expect(inventory.providers.map((p) => p.id)).toEqual(['prov-a', 'account:test-plan']); // providerOrder respected
    expect(inventory.currentDefault).toBe('prov-a/m1$high');
    const levels = new Map(alpha?.models.map((m) => [m.id, m.reasoningLevels]));
    expect(levels.get('m1')).toEqual(['disabled', 'enabled']);
    expect(levels.get('deepseek-flash')).toEqual(['disabled', 'low', 'high', 'max']);
    // Case-insensitive modelMatch (GLM-5.3 matches glm rule) and user exact rule overrides builtin.
    expect(levels.get('glm-5.3')).toEqual(['low', 'high', 'max']);
    expect(levels.get('meta-model')).toEqual(['minimal', 'low', 'medium', 'high', 'xhigh']);
    // modelApiRules with only a `map` (no `values`) do not erase the supported values.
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

describe('createModelConfigForSpawn', () => {
  it('writes a per-run copy with config.defaultModelSelection and never mutates the user file', () => {
    const file = path.join(zcodeDir, 'v2', 'provider_config.json');
    const original = readFileSync(file);
    const originalHash = createHash('sha256').update(original).digest('hex');

    const prepared = models.createModelConfigForSpawn({
      providerId: 'prov-a',
      modelId: 'm9',
      reasoningLevel: 'low',
    });
    expect(prepared).not.toBeNull();
    const applied = JSON.parse(readFileSync(prepared!.file, 'utf8'));
    // Top-level defaultModelSelection violates ZCode's strict schema — only config is set.
    expect('defaultModelSelection' in applied).toBe(false);
    expect(applied.config.defaultModelSelection).toEqual({
      providerId: 'prov-a',
      modelId: 'm9',
      options: { reasoningLevel: 'low' },
    });
    expect(applied.config.providerConfigRules.providerRules).toHaveLength(3); // untouched payload
    // The owner's live provider config stays byte-identical.
    expect(createHash('sha256').update(readFileSync(file)).digest('hex')).toBe(originalHash);

    prepared!.cleanup();
    expect(existsSync(prepared!.file)).toBe(false);
  });

  it('is a safe no-op when provider_config.json is missing', () => {
    const file = path.join(zcodeDir, 'v2', 'provider_config.json');
    const original = readFileSync(file);
    rmSync(file);
    expect(models.createModelConfigForSpawn({ providerId: 'x', modelId: 'y' })).toBeNull();
    writeFileSync(file, original);
  });
});
