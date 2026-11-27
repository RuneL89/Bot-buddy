import path from 'node:path';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const office = 'C:/Users/atavi/Documents/Bot Buddy/Office';

async function withClient(label, command, args, run) {
  const transport = new StdioClientTransport({ command, args, env: { ...process.env } });
  const client = new Client({ name: 'office-smoke', version: '0.1.0' });
  try {
    await client.connect(transport);
    await run(client);
    console.log(`OK ${label}`);
  } catch (error) {
    console.log(`FAIL ${label}: ${String(error)}`);
    process.exitCode = 1;
  } finally {
    await client.close().catch(() => undefined);
  }
}

await withClient(
  'gridcraft xlsx',
  'C:/Program Files/GridCraft/gridcraft-cli.exe',
  ['mcp'],
  async (client) => {
    await client.callTool({ name: 'new_workbook', arguments: {} });
    await client.callTool({ name: 'set_cell', arguments: { cell: 'A1', input: 10 } });
    await client.callTool({ name: 'set_cell', arguments: { cell: 'A2', input: 20 } });
    await client.callTool({ name: 'set_cell', arguments: { cell: 'A3', input: '=SUM(A1:A2)' } });
    const value = await client.callTool({ name: 'get_cell', arguments: { cell: 'A3' } });
    console.log('  A3 =', JSON.stringify(value).slice(0, 160));
    await client.callTool({
      name: 'save_workbook',
      arguments: { path: path.join(office, 'p7-smoke.xlsx') },
    });
  },
);

await withClient(
  'deckcraft pptx',
  'C:/Program Files/DeckCraft/deckcraft-cli.exe',
  ['mcp', '--automation-read-root', office, '--automation-write-root', office],
  async (client) => {
    await client.callTool({ name: 'new_presentation', arguments: {} });
    await client.callTool({
      name: 'add_slide',
      arguments: { layout: 'titleAndContent', title: 'P7 Deck', body: 'Office smoke' },
    });
    await client.callTool({
      name: 'save_presentation',
      arguments: { path: path.join(office, 'p7-smoke.pptx') },
    });
  },
);

await withClient(
  'pdfcraft pdf',
  'C:/Program Files/PdfCraft/pdfcraft-cli.exe',
  ['mcp', '--root', office, '--compact'],
  async (client) => {
    await client.callTool({
      name: 'doc_create',
      arguments: { from: 'text', text: 'P7 PDF OK', name: 'p7-smoke' },
    });
    await client.callTool({ name: 'doc_save', arguments: { path: path.join(office, 'p7-smoke.pdf') } });
  },
);

await withClient(
  'photocraft png',
  'C:/Program Files/PhotoCraft/photocraft-cli.exe',
  ['mcp', '--automation-read-root', office, '--automation-write-root', office],
  async (client) => {
    await client.callTool({ name: 'doc_new', arguments: { width: 128, height: 128, background: '#4fd1c5' } });
    await client.callTool({ name: 'doc_save', arguments: { path: path.join(office, 'p7-smoke.png') } });
  },
);
