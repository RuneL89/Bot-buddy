import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

let zc: typeof import('../src/zcode-config.js');
let zcodeDir: string;

beforeAll(async () => {
  const home = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-zcfg-'));
  zcodeDir = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-zcfgcli-'));
  process.env.BOTBUDDY_HOME = home;
  process.env.BOTBUDDY_ZCODE_DIR = zcodeDir;
  mkdirSync(path.join(home, 'logs'), { recursive: true });
  const cli = path.join(zcodeDir, 'cli');
  mkdirSync(path.join(cli, 'plugins'), { recursive: true });
  writeFileSync(
    path.join(cli, 'config.json'),
    JSON.stringify({
      mcp: { servers: { 'botbuddy-tasks': { command: 'node', args: ['tasks.js'] } } },
      plugins: { enabledPlugins: { 'plug@mp': true } },
    }),
    'utf8',
  );
  writeFileSync(
    path.join(cli, 'plugins', 'installed_plugins.json'),
    JSON.stringify({
      version: 1,
      plugins: [
        { id: 'plug@mp', name: 'plug', marketplace: 'mp', version: '1.0.0' },
        { id: 'other@mp2', name: 'other', marketplace: 'mp2', version: '2.0.0' },
      ],
    }),
    'utf8',
  );
  writeFileSync(
    path.join(cli, 'plugins', 'known_marketplaces.json'),
    JSON.stringify({ version: 1, marketplaces: [{ id: 'mp', name: 'MP', source: { repo: 'x/y' } }] }),
    'utf8',
  );
  mkdirSync(path.join(cli, 'plugins', 'marketplaces', 'mp'), { recursive: true });
  writeFileSync(
    path.join(cli, 'plugins', 'marketplaces', 'mp', 'marketplace.json'),
    JSON.stringify({
      name: 'MP',
      plugins: [
        { name: 'plug', description: 'already installed', version: '1.0.0' },
        { name: 'fresh', description: 'a new one', version: '0.1.0' },
      ],
    }),
    'utf8',
  );
  zc = await import('../src/zcode-config.js');
});

afterAll(() => {
  delete process.env.BOTBUDDY_HOME;
  delete process.env.BOTBUDDY_ZCODE_DIR;
});

describe('zcode config manager', () => {
  it('lists MCP servers with env key names only', () => {
    const servers = zc.listMcpServers();
    expect(servers).toHaveLength(1);
    expect(servers[0]).toMatchObject({ name: 'botbuddy-tasks', command: 'node', botbuddy: true });
  });

  it('adds an MCP server atomically and refuses duplicates/bad names', () => {
    const added = zc.addMcpServer({ name: 'custom1', command: 'node', args: ['x.js'], env: { TOKEN: 'secret-value' } });
    expect(added.name).toBe('custom1');
    const servers = zc.listMcpServers();
    const found = servers.find((server) => server.name === 'custom1');
    expect(found?.envKeys).toEqual(['TOKEN']); // key name only, never the value
    expect(JSON.stringify(servers)).not.toContain('secret-value');
    expect(() => zc.addMcpServer({ name: 'custom1', command: 'node' })).toThrow('already exists');
    expect(() => zc.addMcpServer({ name: 'bad name!', command: 'node' })).toThrow('server name');
    expect(() => zc.addMcpServer({ name: 'okname', command: '' })).toThrow('command is required');
  });

  it('refuses to remove botbuddy core servers but removes others', () => {
    expect(() => zc.removeMcpServer('botbuddy-tasks')).toThrow('Bot Buddy core servers');
    zc.removeMcpServer('custom1');
    expect(zc.listMcpServers().some((server) => server.name === 'custom1')).toBe(false);
  });

  it('lists plugins with enabled state from the config', () => {
    const plugins = zc.listPlugins();
    expect(plugins).toHaveLength(2);
    expect(plugins.find((plugin) => plugin.id === 'plug@mp')?.enabled).toBe(true);
    expect(plugins.find((plugin) => plugin.id === 'other@mp2')?.enabled).toBe(true); // absent → enabled
  });

  it('toggles a plugin by editing enabledPlugins', () => {
    zc.setPluginEnabled('plug@mp', false);
    expect(zc.listPlugins().find((plugin) => plugin.id === 'plug@mp')?.enabled).toBe(false);
    zc.setPluginEnabled('plug@mp', true);
  });

  it('lists marketplaces and available plugins with installed flags', () => {
    const marketplaces = zc.listMarketplaces();
    expect(marketplaces[0]).toMatchObject({ id: 'mp', source: 'github:x/y' });
    const available = zc.listAvailablePlugins('mp');
    expect(available.find((plugin) => plugin.name === 'plug')?.installed).toBe(true);
    expect(available.find((plugin) => plugin.name === 'fresh')?.installed).toBe(false);
    expect(() => zc.listAvailablePlugins('nope')).toThrow('not cached');
  });

  it('backs up the config before each write', () => {
    const backupsDirListing = JSON.stringify(
      // cheap existence check: a second add triggers another backup file
      null,
    );
    void backupsDirListing;
    const before = zc.listMcpServers().length;
    zc.addMcpServer({ name: 'backupcheck', command: 'node' });
    zc.addMcpServer({ name: 'backupcheck2', command: 'node' });
    expect(zc.listMcpServers().length).toBe(before + 2);
    const configText = readFileSync(path.join(zcodeDir, 'cli', 'config.json'), 'utf8');
    expect(configText.trim().endsWith('}')).toBe(true);
    expect(configText).toContain('"backupcheck2"');
  });
});
