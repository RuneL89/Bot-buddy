import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { backupsDir } from './paths.js';
import { log } from './logger.js';
import { resolveNode, resolveZcodeSpawnEntry } from './runner.js';
import { zcodeDir } from './models.js';

/**
 * Safe read/edit access to the ZCode CLI config (~/.zcode/cli/config.json) and plugin
 * registry, so Settings can show and manage everything Bot Buddy's runs can use.
 * Every write: backup to the Bot Buddy backups dir first, then atomic tmp+rename.
 * Env VALUES of MCP servers are never returned to callers — key names only.
 */

export interface McpServerInfo {
  name: string;
  command: string;
  args: string[];
  envKeys: string[];
  botbuddy: boolean;
}

export interface PluginInfo {
  id: string;
  name: string;
  marketplace: string;
  version: string;
  enabled: boolean;
}

export interface MarketplaceInfo {
  id: string;
  name: string;
  pluginCount: number;
  source: string;
}

export interface AvailablePlugin {
  marketplace: string;
  name: string;
  description: string;
  version: string;
  installed: boolean;
}

export function cliConfigPath(): string {
  return path.join(zcodeDir(), 'cli', 'config.json');
}

function pluginsRoot(): string {
  return path.join(zcodeDir(), 'cli', 'plugins');
}

function readCliConfig(): any {
  const file = cliConfigPath();
  if (!existsSync(file)) return { mcp: { servers: {} }, plugins: { enabledPlugins: {} } };
  try {
    return JSON.parse(readFileSync(file, 'utf8'));
  } catch (error) {
    log.error({ error }, 'zcode cli config unreadable');
    throw new Error('ZCode CLI config is unreadable; fix or restore ~/.zcode/cli/config.json');
  }
}

function writeCliConfig(mutate: (config: any) => void): void {
  const file = cliConfigPath();
  const config = readCliConfig();
  try {
    mkdirSync(backupsDir, { recursive: true });
    if (existsSync(file)) {
      const backup = path.join(backupsDir, `zcode-cli-config-${new Date().toISOString().replace(/[:.]/g, '-')}.json`);
      writeFileSync(backup, readFileSync(file));
    }
  } catch (error) {
    log.warn({ error }, 'cli config backup failed');
  }
  mutate(config);
  const tmp = `${file}.botbuddy-tmp`;
  writeFileSync(tmp, `${JSON.stringify(config, null, 2)}\n`, 'utf8');
  renameSync(tmp, file);
}

// ---------- MCP servers ----------

export function listMcpServers(): McpServerInfo[] {
  const config = readCliConfig();
  const servers = config?.mcp?.servers ?? {};
  return Object.entries(servers).map(([name, raw]: [string, any]) => ({
    name,
    command: String(raw?.command ?? ''),
    args: Array.isArray(raw?.args) ? raw.args.map(String) : [],
    envKeys: Object.keys(raw?.env ?? {}),
    botbuddy: name.startsWith('botbuddy-'),
  }));
}

export function addMcpServer(input: { name: string; command: string; args?: string[]; env?: Record<string, string> }): McpServerInfo {
  const name = String(input.name ?? '').trim();
  const command = String(input.command ?? '').trim();
  if (!/^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/.test(name)) {
    throw new Error('server name must be letters/digits/dashes, starting with a letter or digit');
  }
  if (!command) throw new Error('command is required');
  writeCliConfig((config) => {
    config.mcp ??= {};
    config.mcp.servers ??= {};
    if (config.mcp.servers[name]) throw new Error(`server "${name}" already exists`);
    const entry: Record<string, unknown> = { command };
    const args = (input.args ?? []).map((arg) => String(arg)).filter((arg) => arg.length > 0);
    if (args.length) entry.args = args;
    const env = Object.fromEntries(
      Object.entries(input.env ?? {})
        .filter(([key]) => /^[A-Za-z_][A-Za-z0-9_]*$/.test(key))
        .map(([key, value]) => [key, String(value)]),
    );
    if (Object.keys(env).length) entry.env = env;
    config.mcp.servers[name] = entry;
  });
  return { name, command, args: input.args ?? [], envKeys: Object.keys(input.env ?? {}), botbuddy: false };
}

export function removeMcpServer(name: string): void {
  if (name.startsWith('botbuddy-')) {
    throw new Error('Bot Buddy core servers cannot be removed from here');
  }
  writeCliConfig((config) => {
    if (!config?.mcp?.servers?.[name]) throw new Error(`server "${name}" not found`);
    delete config.mcp.servers[name];
  });
}

// ---------- plugins ----------

export function listPlugins(): PluginInfo[] {
  const registryFile = path.join(pluginsRoot(), 'installed_plugins.json');
  const config = readCliConfig();
  const enabled: Record<string, boolean> = config?.plugins?.enabledPlugins ?? {};
  if (!existsSync(registryFile)) return [];
  try {
    const parsed = JSON.parse(readFileSync(registryFile, 'utf8'));
    const plugins: any[] = Array.isArray(parsed?.plugins) ? parsed.plugins : [];
    return plugins.map((raw) => ({
      id: String(raw.id ?? `${raw.name}@${raw.marketplace}`),
      name: String(raw.name ?? ''),
      marketplace: String(raw.marketplace ?? ''),
      version: String(raw.version ?? ''),
      enabled: enabled[String(raw.id ?? `${raw.name}@${raw.marketplace}`)] !== false,
    }));
  } catch (error) {
    log.warn({ error }, 'installed_plugins.json unreadable');
    return [];
  }
}

export function listMarketplaces(): MarketplaceInfo[] {
  const file = path.join(pluginsRoot(), 'known_marketplaces.json');
  if (!existsSync(file)) return [];
  try {
    const parsed = JSON.parse(readFileSync(file, 'utf8'));
    const marketplaces: any[] = Array.isArray(parsed?.marketplaces) ? parsed.marketplaces : [];
    return marketplaces.map((raw) => {
      const source = raw.source ?? {};
      const sourceText =
        typeof source === 'string'
          ? source
          : source.repo
            ? `github:${source.repo}`
            : source.url
              ? String(source.url)
              : typeof source.source === 'string'
                ? source.source
                : 'local';
      return {
        id: String(raw.id ?? raw.name ?? ''),
        name: String(raw.name ?? raw.id ?? ''),
        pluginCount: Number(raw.pluginCount ?? 0) || marketplacePluginCount(String(raw.id ?? raw.name ?? '')),
        source: sourceText,
      };
    });
  } catch (error) {
    log.warn({ error }, 'known_marketplaces.json unreadable');
    return [];
  }
}

function marketplacePluginCount(marketplaceId: string): number {
  try {
    const file = path.join(pluginsRoot(), 'marketplaces', marketplaceId, 'marketplace.json');
    if (!existsSync(file)) return 0;
    const parsed = JSON.parse(readFileSync(file, 'utf8'));
    return Array.isArray(parsed?.plugins) ? parsed.plugins.length : 0;
  } catch {
    return 0;
  }
}

export function listAvailablePlugins(marketplaceId: string): AvailablePlugin[] {
  const file = path.join(pluginsRoot(), 'marketplaces', marketplaceId, 'marketplace.json');
  if (!existsSync(file)) throw new Error(`marketplace "${marketplaceId}" is not cached locally`);
  const parsed = JSON.parse(readFileSync(file, 'utf8'));
  const installed = new Set(listPlugins().map((plugin) => plugin.id));
  const plugins: any[] = Array.isArray(parsed?.plugins) ? parsed.plugins : [];
  return plugins.map((raw) => ({
    marketplace: marketplaceId,
    name: String(raw.name ?? ''),
    description: String(raw.description ?? '').slice(0, 200),
    version: String(raw.version ?? ''),
    installed: installed.has(`${raw.name}@${marketplaceId}`),
  }));
}

function runZcodeCli(args: string[], timeoutMs = 180_000): string {
  const output = execFileSync(resolveNode(), [resolveZcodeSpawnEntry(), ...args], {
    encoding: 'utf8',
    windowsHide: true,
    timeout: timeoutMs,
  });
  return output.trim();
}

export function addMarketplace(source: string): string {
  const trimmed = String(source ?? '').trim();
  if (!trimmed) throw new Error('marketplace source (path or repo URL) is required');
  return runZcodeCli(['plugins', 'marketplace', 'add', trimmed, '--scope', 'user']);
}

export function installPlugin(ref: string): string {
  const id = String(ref ?? '').trim();
  if (!/^[A-Za-z0-9][A-Za-z0-9_.-]*@[A-Za-z0-9][A-Za-z0-9_.-]*$/.test(id)) {
    throw new Error('plugin ref must look like name@marketplace');
  }
  const output = runZcodeCli(['plugins', 'install', id, '-s', 'user']);
  setPluginEnabled(id, true);
  return output;
}

export function setPluginEnabled(id: string, enabled: boolean): void {
  writeCliConfig((config) => {
    config.plugins ??= {};
    config.plugins.enabledPlugins ??= {};
    config.plugins.enabledPlugins[id] = enabled;
  });
}
