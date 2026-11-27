import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const [command, ...args] = process.argv.slice(2);
if (!command) {
  console.error('usage: node scripts/native-mcp-smoke.mjs <command> [args...]');
  process.exit(1);
}
const transport = new StdioClientTransport({ command, args, env: { ...process.env } });
const client = new Client({ name: 'botbuddy-smoke', version: '0.1.0' });
try {
  await client.connect(transport);
  const tools = await client.listTools();
  console.log(`OK ${command}: ${tools.tools.length} tools`);
  console.log(tools.tools.slice(0, 40).map((tool) => tool.name).join(', '));
} catch (error) {
  console.log(`FAIL ${command}: ${String(error)}`);
  process.exitCode = 1;
} finally {
  await client.close().catch(() => undefined);
}
