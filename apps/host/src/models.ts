import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { runDir } from './paths.js';
import { log } from './logger.js';

/**
 * ZCode model inventory + spawn-time default-model application.
 *
 * The headless ZCode CLI has no --model flag. The supported slot is
 * `defaultModelSelection` ({providerId, modelId, options.reasoningLevel?}) inside
 * `config.defaultModelSelection` of provider_config.json. Bot Buddy never mutates the
 * user's file: it writes a per-run copy and points the child at it with
 * `ZCODE_PERSONAL_PROVIDER_CONFIG_FILE`, so the selection survives ZCode's slow start.
 *
 * Secret rule: apiKey/token fields from the ZCode config files are never copied into any
 * returned object (inventory records are built field-by-field) and per-run copies live in
 * the owner-only run directory and are removed when the run ends.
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

// ---- Effort levels inherited from ZCode's model catalog ----
//
// ZCode validates `reasoningLevel` against the effective model config and rejects
// anything outside its `optionSpecs.reasoningLevel.values` ("reasoningLevel is not
// supported by the model"). Those values come from the built-in catalog's ordered rule
// list (`modelRules` -> `modelApiRules` -> `providerSiteRules` -> `templateModelRules`
// -> `builtinProviderModelRules`) plus exact user rules in provider_config.json
// (`providerModelRules` then `manualProviderModelRules`). We mirror that order for the
// values only, so the phone offers exactly what ZCode accepts per model.

interface ProviderRuntimeMeta {
  apiType?: string;
  baseUrl?: string;
  templateId?: string;
}

interface EffortRule {
  modelMatch?: string;
  apiTypeMatch?: string;
  baseUrlMatch?: string;
  templateId?: string;
  modelId?: string;
  providerId?: string;
  values?: string[];
}

interface BuiltinEffortRules {
  model: EffortRule[];
  modelApi: EffortRule[];
  providerSite: EffortRule[];
  template: EffortRule[];
  providerModel: EffortRule[];
}

const EMPTY_BUILTIN_RULES: BuiltinEffortRules = { model: [], modelApi: [], providerSite: [], template: [], providerModel: [] };

function effortValues(config: any): string[] | undefined {
  const raw = config?.optionSpecs?.reasoningLevel?.values;
  if (!Array.isArray(raw)) return undefined;
  const values = raw.filter((v: unknown): v is string => typeof v === 'string' && v.length > 0);
  return values.length ? values : undefined;
}

function regexMatches(pattern: string | undefined, value: string | undefined, caseInsensitive = false): boolean {
  if (pattern === undefined) return true;
  if (value === undefined) return false;
  try {
    return new RegExp(`^(?:${pattern})$`, caseInsensitive ? 'i' : undefined).test(value);
  } catch {
    return false;
  }
}

/** ZCode's rule matcher normalizes base URLs by dropping trailing slashes before matching. */
function normalizedBaseUrl(url: string | undefined): string | undefined {
  if (!url) return undefined;
  try {
    const parsed = new URL(url);
    const tail = `${parsed.search}${parsed.hash}`;
    const full = parsed.toString();
    const base = (tail ? full.slice(0, -tail.length) : full).replace(/\/+$/, '');
    return `${base}${tail}`;
  } catch {
    return url.replace(/\/+$/, '');
  }
}

function builtinFileCandidates(): Array<{ file: string; mtimeMs: number }> {
  const files: Array<{ file: string; mtimeMs: number }> = [];
  const add = (file: string) => {
    try {
      if (existsSync(file)) files.push({ file, mtimeMs: statSync(file).mtimeMs });
    } catch {
      /* ignore unreadable candidate */
    }
  };
  const override = process.env.BOTBUDDY_ZCODE_BUILTIN?.trim();
  if (override) {
    add(override);
    return files;
  }
  const runtimeRoot = path.join(zcodeDir(), 'v2', 'runtime', 'provider');
  const scan = (dir: string, depth: number) => {
    if (depth > 4) return;
    let entries: string[] = [];
    try {
      entries = readdirSync(dir);
    } catch {
      return;
    }
    for (const entry of entries) {
      const full = path.join(dir, entry);
      let stat: ReturnType<typeof statSync> | null = null;
      try {
        stat = statSync(full);
      } catch {
        continue;
      }
      if (stat.isDirectory()) scan(full, depth + 1);
      else if (entry.toLowerCase() === 'zcode-builtin.json') add(full);
    }
  };
  scan(runtimeRoot, 0);
  const programFiles = process.env.ProgramFiles ?? process.env.ProgramW6432 ?? 'C:\\Program Files';
  add(path.join(programFiles, 'ZCode', 'resources', 'config', 'provider', 'zcode-builtin.json'));
  return files.sort((a, b) => b.mtimeMs - a.mtimeMs);
}

function readBuiltinEffortRules(): BuiltinEffortRules {
  const file = builtinFileCandidates()[0]?.file;
  if (!file) return EMPTY_BUILTIN_RULES;
  let parsed: any;
  try {
    parsed = JSON.parse(readFileSync(file, 'utf8'));
  } catch {
    return EMPTY_BUILTIN_RULES;
  }
  const rules = parsed?.config?.modelConfigRules ?? parsed?.modelConfigRules ?? {};
  const many = (list: any): EffortRule[] => {
    if (!Array.isArray(list)) return [];
    const out: EffortRule[] = [];
    for (const row of list) {
      const values = effortValues(row?.config);
      if (!values) continue;
      out.push({
        modelMatch: typeof row?.modelMatch === 'string' ? row.modelMatch : undefined,
        apiTypeMatch: typeof row?.apiTypeMatch === 'string' ? row.apiTypeMatch : undefined,
        baseUrlMatch: typeof row?.baseUrlMatch === 'string' ? row.baseUrlMatch : undefined,
        templateId: typeof row?.templateId === 'string' ? row.templateId : undefined,
        modelId: typeof row?.modelId === 'string' ? row.modelId : undefined,
        providerId: typeof row?.providerId === 'string' ? row.providerId : undefined,
        values,
      });
    }
    return out;
  };
  return {
    model: many(rules.modelRules),
    modelApi: many(rules.modelApiRules),
    providerSite: many(rules.providerSiteRules),
    template: many(rules.templateModelRules),
    providerModel: many(rules.builtinProviderModelRules),
  };
}

function resolveReasoningLevels(
  providerId: string,
  modelId: string,
  meta: ProviderRuntimeMeta,
  builtin: BuiltinEffortRules,
  userRules: EffortRule[],
): string[] | undefined {
  let levels: string[] | undefined;
  const apply = (rule: EffortRule) => {
    if (rule.values) levels = rule.values;
  };
  for (const rule of builtin.model) {
    if (regexMatches(rule.modelMatch, modelId, true)) apply(rule);
  }
  for (const rule of builtin.modelApi) {
    if (regexMatches(rule.modelMatch, modelId, true) && regexMatches(rule.apiTypeMatch, meta.apiType)) apply(rule);
  }
  const baseUrl = normalizedBaseUrl(meta.baseUrl);
  for (const rule of builtin.providerSite) {
    if (
      regexMatches(rule.modelMatch, modelId, true) &&
      regexMatches(rule.apiTypeMatch, meta.apiType) &&
      regexMatches(rule.baseUrlMatch, baseUrl)
    ) {
      apply(rule);
    }
  }
  for (const rule of builtin.template) {
    if (meta.templateId !== undefined && rule.templateId === meta.templateId && rule.modelId === modelId) apply(rule);
  }
  for (const rule of builtin.providerModel) {
    if (rule.providerId === providerId && rule.modelId === modelId) apply(rule);
  }
  for (const rule of userRules) {
    if (rule.providerId === providerId && rule.modelId === modelId) apply(rule);
  }
  return levels;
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
  const userEffortRules: EffortRule[] = [];
  for (const rule of [...modelRules, ...manualRules]) {
    const providerId = rule?.providerId;
    const modelId = rule?.modelId;
    if (typeof providerId !== 'string' || typeof modelId !== 'string') continue;
    if (rule?.config && typeof rule.config === 'object' && rule.config.enabled === false) {
      disabledModels.add(`${providerId}|${modelId}`);
    }
    const values = effortValues(rule?.config);
    if (values) userEffortRules.push({ providerId, modelId, values });
  }
  for (const rule of manualRules) {
    const providerId = rule?.providerId;
    const modelId = rule?.modelId;
    if (typeof providerId !== 'string' || typeof modelId !== 'string') continue;
    const list = manualModels.get(providerId) ?? [];
    if (!list.includes(modelId)) list.push(modelId);
    manualModels.set(providerId, list);
  }

  const builtinEffortRules = readBuiltinEffortRules();
  const byId = new Map<string, ModelProvider>();
  for (const rule of providerRules) {
    const id = rule?.providerId;
    if (typeof id !== 'string' || !id || byId.has(id)) continue;
    const cfg = rule?.config ?? {};
    const meta: ProviderRuntimeMeta = {
      apiType: typeof cfg?.api?.type === 'string' ? cfg.api.type : undefined,
      baseUrl: typeof cfg?.api?.baseUrl === 'string' ? cfg.api.baseUrl : undefined,
      templateId: typeof rule?.templateId === 'string' ? rule.templateId : undefined,
    };
    const modelIds: string[] = Array.isArray(cfg.modelOrder)
      ? cfg.modelOrder.filter((m: unknown) => typeof m === 'string' && m)
      : [];
    for (const extra of manualModels.get(id) ?? []) {
      if (!modelIds.includes(extra)) modelIds.push(extra);
    }
    const models: ModelOption[] = modelIds
      .filter((mid) => !disabledModels.has(`${id}|${mid}`))
      .map((mid) => {
        const levels = resolveReasoningLevels(id, mid, meta, builtinEffortRules, userEffortRules);
        return levels ? { id: mid, reasoningLevels: levels } : { id: mid };
      });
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

export interface PreparedModelConfig {
  file: string;
  cleanup: () => void;
}

/**
 * Build a per-run copy of provider_config.json with `config.defaultModelSelection` set to
 * `ref`, and let the CLI read it via `ZCODE_PERSONAL_PROVIDER_CONFIG_FILE`.
 *
 * Do NOT mutate the user's provider_config: ZCode reads its model selection several
 * seconds after process start (cold start can exceed 20 s), so a write-then-restore timer
 * races the read and silently falls back to the CLI default (DeepSeek max). Also the
 * top-level `defaultModelSelection` is rejected by ZCode's strict schema — only
 * `config.defaultModelSelection` is valid.
 */
export function createModelConfigForSpawn(ref: ModelRef): PreparedModelConfig | null {
  const source = providerConfigPath();
  if (!existsSync(source)) {
    log.warn({ ref: formatModelRef(ref) }, 'provider_config.json missing; model selection skipped');
    return null;
  }
  let parsed: any;
  try {
    parsed = JSON.parse(readFileSync(source, 'utf8'));
  } catch (error) {
    log.warn({ error }, 'provider_config.json unreadable; model selection skipped');
    return null;
  }
  if (!parsed.config || typeof parsed.config !== 'object') parsed.config = {};
  // ZCode's provider_config schema is strict: top-level defaultModelSelection is invalid.
  delete parsed.defaultModelSelection;
  const selection: Record<string, unknown> = { providerId: ref.providerId, modelId: ref.modelId };
  if (ref.reasoningLevel) selection.options = { reasoningLevel: ref.reasoningLevel };
  parsed.config.defaultModelSelection = selection;

  mkdirSync(runDir, { recursive: true });
  // Sweep temp copies left by a crashed host (they contain provider credentials).
  try {
    for (const name of readdirSync(runDir)) {
      if (!/^provider_config\..+\.json$/.test(name)) continue;
      const stale = path.join(runDir, name);
      try {
        if (Date.now() - statSync(stale).mtimeMs > 3600_000) rmSync(stale, { force: true });
      } catch {
        /* ignore one racing cleanup */
      }
    }
  } catch {
    /* runDir listing unavailable */
  }

  const file = path.join(
    runDir,
    `provider_config.${process.pid}.${Date.now()}.${randomBytes(4).toString('hex')}.json`,
  );
  try {
    writeFileSync(file, JSON.stringify(parsed, null, 2), { encoding: 'utf8', mode: 0o600 });
  } catch (error) {
    log.warn({ error }, 'per-run model config write failed; model selection skipped');
    return null;
  }
  let cleaned = false;
  return {
    file,
    cleanup: () => {
      if (cleaned) return;
      cleaned = true;
      try {
        rmSync(file, { force: true });
      } catch {
        /* best effort; stale sweep handles leftovers */
      }
    },
  };
}
