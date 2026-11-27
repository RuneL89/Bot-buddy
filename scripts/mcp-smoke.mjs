import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const node = process.execPath;
const servers = process.argv.slice(2);
if (!servers.length) {
  console.error('usage: node scripts/mcp-smoke.mjs <server-dir>...');
  process.exit(1);
}

for (const dir of servers) {
  const entry = path.resolve(dir, 'index.js');
  const transport = new StdioClientTransport({
    command: node,
    args: [entry],
    env: { ...process.env },
    cwd: path.resolve(dir),
  });
  const client = new Client({ name: 'botbuddy-smoke', version: '0.1.0' });
  try {
    await client.connect(transport);
    const tools = await client.listTools();
    console.log(`OK ${dir}: ${tools.tools.map((tool) => tool.name).join(', ')}`);
  } catch (error) {
    console.log(`FAIL ${dir}: ${String(error)}`);
    process.exitCode = 1;
  } finally {
    await client.close().catch(() => undefined);
  }
}
