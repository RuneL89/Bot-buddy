import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { backupsDir } from './paths.js';
import { log } from './logger.js';

/**
 * ZCode model inventory + spawn-time default-model application.
 *
 * The headless ZCode CLI has no --model flag and no model env var. The supported slot is
 * `defaultModelSelection` ({providerId, modelId, options.reasoningLevel?}) inside
 * `~/.zcode/v2/provider_config.json`. Bot Buddy never persists a choice there: for a run
 * with an explicit model it writes the key, spawns, and restores the original bytes once
 * the child has started (the CLI reads the file once, before its first output).
 *
 * Secret rule: apiKey/token fields from the ZCode config files are never copied into any
 * returned object. Inventory records are built field-by-field.
 */

export interface ModelOption {
  id: string;
  label?: string;
  reasoningLevels?: string[];
}

export interface ModelProvider {
  id: string;
  label: string;
  source: 'personal' | 'account';
  enabled: boolean;
  models: ModelOption[];
}

export interface ModelInventory {
  providers: ModelProvider[];
  /** The default currently visible to plain `zcode --prompt` runs (null = CLI fallback). */
  currentDefault: string | null;
}

interface ModelRef {
  providerId: string;
  modelId: string;
  reasoningLevel?: string;
}

export function zcodeDir(): string {
  return process.env.BOTBUDDY_ZCODE_DIR ?? path.join(os.homedir(), '.zcode');
}

function providerConfigPath(): string {
  return path.join(zcodeDir(), 'v2', 'provider_config.json');
}

function desktopConfigPath(): string {
  return path.join(zcodeDir(), 'v2', 'config.json');
}

/** `provider/model` or `provider/model$level`; null when malformed. */
export function parseModelRef(ref: string): ModelRef | null {
  const trimmed = String(ref ?? '').trim();
  const slash = trimmed.indexOf('/');
  if (slash <= 0 || slash === trimmed.length - 1) return null;
  const providerId = trimmed.slice(0, slash);
  const rest = trimmed.slice(slash + 1);
  const dollar = rest.indexOf('$');
  if (dollar < 0) return { providerId, modelId: rest };
  const modelId = rest.slice(0, dollar);
  const reasoningLevel = rest.slice(dollar + 1);
  if (!modelId || !reasoningLevel) return null;
  return { providerId, modelId, reasoningLevel };
}

export function formatModelRef(ref: ModelRef): string {
  return ref.reasoningLevel ? `${ref.providerId}/${ref.modelId}$${ref.reasoningLevel}` : `${ref.providerId}/${ref.modelId}`;
}

/**
 * Provider catalog from provider_config.json. Real shape (2026-11, CLI 4.0.0):
 * config.providerOrder = [providerId…]; config.providerConfigRules.providerRules =
 * [{providerId, providerName, config:{modelOrder,…}}]; config.modelConfigRules holds
 * per-model enable flags (providerModelRules) and manual additions (manualProviderModelRules).
 * Account (Z.AI coding-plan) providers live in the same rules with `account:` ids.
 */
function readConfigProviders(): { providers: ModelProvider[]; currentDefault: string | null } {
  const file = providerConfigPath();
  if (!existsSync(file)) return { providers: [], currentDefault: null };
  let parsed: any;
  try {
    parsed = JSON.parse(readFileSync(file, 'utf8'));
  } catch (error) {
    log.warn({ error }, 'provider_config.json unreadable');
    return { providers: [], currentDefault: null };
  }
  const config = parsed?.config ?? parsed;
  const providerRules: any[] = Array.isArray(config?.providerConfigRules?.providerRules)
    ? config.providerConfigRules.providerRules
    : [];
  const modelRules: any[] = Array.isArray(config?.modelConfigRules?.providerModelRules)
    ? config.modelConfigRules.providerModelRules
    : [];
  const manualRules: any[] = Array.isArray(config?.modelConfigRules?.manualProviderModelRules)
    ? config.modelConfigRules.manualProviderModelRules
    : [];
  const order: string[] = Array.isArray(config?.providerOrder)
    ? config.providerOrder.filter((id: unknown) => typeof id === 'string')
    : [];

  const disabledModels = new Set<string>();
  const manualModels = new Map<string, string[]>();
  for (const rule of [...modelRules, ...manualRules]) {
    const providerId = rule?.providerId;
    const modelId = rule?.modelId;
    if (typeof providerId !== 'string' || typeof modelId !== 'string') continue;
    if (rule?.config && typeof rule.config === 'object' && rule.config.enabled === false) {
      disabledModels.add(`${providerId}|${modelId}`);
    }
  }
  for (const rule of manualRules) {
    const providerId = rule?.providerId;
    const modelId = rule?.modelId;
    if (typeof providerId !== 'string' || typeof modelId !== 'string') continue;
    const list = manualModels.get(providerId) ?? [];
    if (!list.includes(modelId)) list.push(modelId);
    manualModels.set(providerId, list);
  }

  const byId = new Map<string, ModelProvider>();
  for (const rule of providerRules) {
    const id = rule?.providerId;
    if (typeof id !== 'string' || !id || byId.has(id)) continue;
    const cfg = rule?.config ?? {};
    const modelIds: string[] = Array.isArray(cfg.modelOrder)
      ? cfg.modelOrder.filter((m: unknown) => typeof m === 'string' && m)
      : [];
    for (const extra of manualModels.get(id) ?? []) {
      if (!modelIds.includes(extra)) modelIds.push(extra);
    }
    const models: ModelOption[] = modelIds
      .filter((mid) => !disabledModels.has(`${id}|${mid}`))
      .map((mid) => ({ id: mid }));
    if (!models.length) continue;
    const label =
      typeof rule.providerName === 'string' && rule.providerName
        ? rule.providerName
        : id.startsWith('account:')
          ? id
              .replace(/^account:/, '')
              .split('-')
              .map((part) => (part ? part[0].toUpperCase() + part.slice(1) : part))
              .join(' ')
          : id;
    byId.set(id, {
      id,
      label,
      source: id.startsWith('account:') ? 'account' : 'personal',
      enabled: true,
      models,
    });
  }

  const providers: ModelProvider[] = [];
  const seen = new Set<string>();
  for (const id of [...order, ...byId.keys()]) {
    const provider = byId.get(id);
    if (provider && !seen.has(id)) {
      seen.add(id);
      providers.push(provider);
    }
  }

  const sel = parsed?.defaultModelSelection ?? config?.defaultModelSelection ?? null;
  const currentDefault =
    sel && typeof sel.providerId === 'string' && typeof sel.modelId === 'string'
      ? formatModelRef({
          providerId: sel.providerId,
          modelId: sel.modelId,
          reasoningLevel: sel.options?.reasoningLevel,
        })
      : null;
  return { providers, currentDefault };
}

function readEnabledMap(): Record<string, boolean> {
  const file = desktopConfigPath();
  if (!existsSync(file)) return {};
  try {
    const parsed = JSON.parse(readFileSync(file, 'utf8'));
    const providerMap = parsed?.provider ?? {};
    const out: Record<string, boolean> = {};
    for (const [key, value] of Object.entries(providerMap ?? {})) {
      if (value && typeof value === 'object' && typeof (value as any).enabled === 'boolean') {
        out[key] = (value as any).enabled;
      }
    }
    return out;
  } catch {
    return {};
  }
}

export function listModels(): ModelInventory {
  const configured = readConfigProviders();
  const enabledMap = readEnabledMap();
  for (const provider of configured.providers) {
    if (provider.id in enabledMap) provider.enabled = enabledMap[provider.id];
  }
  return { providers: configured.providers, currentDefault: configured.currentDefault };
}

const providerConfigBackup = path.join(backupsDir, 'provider_config.original.json');

/**
 * Point the CLI's configured default at `ref` for the next spawn and return a restore
 * function that puts the original bytes back. The caller must invoke restore once the
 * child has produced its first output (config is read before any stdout).
 */
export function applyModelForSpawn(ref: ModelRef): () => void {
  const file = providerConfigPath();
  if (!existsSync(file)) {
    log.warn({ ref: formatModelRef(ref) }, 'provider_config.json missing; model selection skipped');
    return () => {};
  }
  const original = readFileSync(file);
  try {
    mkdirSync(backupsDir, { recursive: true });
    if (!existsSync(providerConfigBackup)) copyFileSync(file, providerConfigBackup);
  } catch (error) {
    log.warn({ error }, 'provider_config backup failed');
  }
  const parsed = JSON.parse(original.toString('utf8'));
  const selection: Record<string, unknown> = { providerId: ref.providerId, modelId: ref.modelId };
  if (ref.reasoningLevel) selection.options = { reasoningLevel: ref.reasoningLevel };
  // The CLI reads `.defaultModelSelection` from this file; write it at both levels so the
  // slot is present regardless of which shape this build's repository reads.
  parsed.defaultModelSelection = selection;
  if (parsed?.config && typeof parsed.config === 'object') parsed.config.defaultModelSelection = selection;
  const tmp = `${file}.botbuddy-tmp`;
  writeFileSync(tmp, JSON.stringify(parsed, null, 2), 'utf8');
  renameSync(tmp, file);
  const originalHash = createHash('sha256').update(original).digest('hex');
  // The bytes WE wrote — used to detect whether someone else (the desktop app, the CLI)
  // rewrote the file after us. Restoring over a newer legitimate write would clobber it.
  const dirtyHash = createHash('sha256').update(readFileSync(file)).digest('hex');
  let restored = false;
  const restoreOnce = (): boolean => {
    let currentHash: string;
    try {
      currentHash = createHash('sha256').update(readFileSync(file)).digest('hex');
    } catch {
      return false;
    }
    if (currentHash === originalHash) return true;
    // A different writer replaced our temporary selection — leave their bytes alone.
    if (currentHash !== dirtyHash) return true;
    // rename(tmp -> file) can hit EPERM while another process holds the destination open
    // (observed 2026-12-04 and 2026-12-14); a direct truncating write usually succeeds.
    try {
      writeFileSync(tmp, original);
      renameSync(tmp, file);
      return true;
    } catch {
      try {
        writeFileSync(file, original);
        return true;
      } catch {
        return false;
      }
    }
  };
  return () => {
    if (restored) return;
    restored = true;
    if (restoreOnce()) return;
    // Transient lock: retry in the background instead of leaving the temporary
    // defaultModelSelection in the user's provider config.
    let attempts = 0;
    const retry = setInterval(() => {
      attempts += 1;
      const ok = restoreOnce();
      if (ok || attempts >= 20) {
        clearInterval(retry);
        if (!ok) {
          log.error({ ref: formatModelRef(ref) }, 'provider_config restore failed after retries; original kept in backups');
        }
      }
    }, 300);
    retry.unref?.();
  };
}
