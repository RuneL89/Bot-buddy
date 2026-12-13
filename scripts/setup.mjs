import { execFileSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
const zcodeCli = 'C:/Program Files/ZCode/resources/glm/zcode.cjs';
const nodeExe = 'C:/Users/atavi/AppData/Local/zcode-tools/node-v24.22.1-win-x64/node.exe';
const configPath = 'C:/Users/atavi/.zcode/cli/config.json';
const hostFile = 'C:/Users/atavi/AppData/Local/Bot Buddy/run/host.json';
const office = 'C:\\Users\\atavi\\Documents\\Bot Buddy\\Office';

function run(args) {
  try {
    const output = execFileSync(nodeExe, args, { encoding: 'utf8', windowsHide: true, timeout: 120000 });
    return output.trim();
  } catch (error) {
    return `(skipped) ${String(error).slice(0, 300)}`;
  }
}

mkdirSync(office, { recursive: true });
mkdirSync(path.join(root, '.state', 'backups'), { recursive: true });

// 1. Local plugin marketplace + approval hook plugin
console.log('marketplace:', run([zcodeCli, 'plugins', 'marketplace', 'add', path.join(root, 'plugins'), '--scope', 'user']));
console.log('plugin:', run([zcodeCli, 'plugins', 'install', 'botbuddy-hooks@botbuddy-local', '-s', 'user']));
console.log('enable:', run([zcodeCli, 'plugins', 'enable', 'botbuddy-hooks@botbuddy-local', '-s', 'user']));

// 2. MCP servers (backs up the config first)
if (existsSync(configPath)) {
  const backup = path.join(
    root,
    '.state',
    'backups',
    `zcode-cli-config-${new Date().toISOString().replace(/[:.]/g, '-')}.json`,
  );
  copyFileSync(configPath, backup);
  const config = JSON.parse(readFileSync(configPath, 'utf8'));
  config.mcp ??= {};
  config.mcp.servers ??= {};
  const env = { BOTBUDDY_HOST_FILE: hostFile };
  for (const name of ['tasks', 'memory', 'desktop', 'browser', 'gmail', 'calendar', 'vault']) {
    config.mcp.servers[`botbuddy-${name}`] = {
      command: nodeExe,
      args: [path.join(root, 'servers', name, 'index.js')],
      env,
    };
  }
  config.mcp.servers.rea = {
    command: nodeExe,
    args: [
      'C:/Users/atavi/AppData/Local/zcode-tools/node-v24.22.1-win-x64/node_modules/npm/bin/npx-cli.js',
      '-y',
      'rea-agents@6.10.1',
      'mcp',
    ],
    env,
  };
  for (const name of ['pdfcraft', 'photocraft', 'wordcraft', 'deckcraft', 'gridcraft']) {
    const server = config.mcp.servers[name];
    if (!server) continue;
    server.args = server.args.map((arg) =>
      String(arg).includes('ArtCraftWorkspace') || String(arg).includes('Bot BuddyOffice') ? office : arg,
    );
  }
  writeFileSync(configPath, `${JSON.stringify(config, null, 2)}\n`);
  console.log('mcp: registered botbuddy-* + rea; ArtCraft roots ->', office);
}

console.log('\nDone. Start with: pnpm --filter @botbuddy/desktop start');
