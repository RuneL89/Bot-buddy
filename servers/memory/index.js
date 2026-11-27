import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { context, fail, hostRequest, text } from '../tasks/host-client.js';

const server = new McpServer({ name: 'botbuddy-memory', version: '0.1.0' });

const SECRET =
  /(sk-[A-Za-z0-9_-]{16,}|(?:\d[ -]?){13,19}|password\s*[:=]|cvv\s*[:=]|api[_-]?key\s*[:=])/i;

server.tool(
  'remember',
  'Store a durable fact or preference for this bot. Never store secrets.',
  {
    kind: z.enum(['fact', 'preference', 'contact', 'procedure']).default('fact'),
    content: z.string().min(1).max(2000),
  },
  async ({ kind, content }) => {
    if (SECRET.test(content)) return fail('Refused: memory cannot store secrets, card numbers, or keys.');
    const ctx = context();
    const record = await hostRequest('/memory', 'POST', {
      kind,
      content,
      botId: ctx.botId,
    });
    return text(record);
  },
);

server.tool(
  'recall',
  'Search this bot’s memory.',
  { query: z.string().default(''), limit: z.number().min(1).max(20).default(8) },
  async ({ query, limit }) => {
    const ctx = context();
    const all = await hostRequest(`/memory?botId=${encodeURIComponent(ctx.botId ?? '')}`);
    const needle = query.toLowerCase();
    const matches = (Array.isArray(all) ? all : [])
      .filter((item) => !needle || String(item.content).toLowerCase().includes(needle))
      .slice(0, limit);
    return text(matches);
  },
);

server.tool('list_memory', 'List recent memory entries.', {}, async () => {
  const ctx = context();
  const all = await hostRequest(`/memory?botId=${encodeURIComponent(ctx.botId ?? '')}`);
  return text(all);
});

server.tool(
  'forget',
  'Delete one memory entry by id.',
  { id: z.string() },
  async ({ id }) => {
    const result = await hostRequest(`/memory/${encodeURIComponent(id)}`, 'DELETE');
    return text(result);
  },
);

await server.connect(new StdioServerTransport());
