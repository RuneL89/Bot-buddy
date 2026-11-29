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

server.tool('list_owner_addresses', 'List the owner’s saved addresses (Home, Work…).', {}, async () => {
  return text(await hostRequest('/addresses'));
});

server.tool(
  'add_owner_address',
  'Save a place to the owner’s addresses (Home, Work…). Doctrine: first verify the place on Google Maps with the browser tools, present the most likely matches when several exist, and get the owner’s explicit confirmation BEFORE calling this.',
  {
    label: z.string().min(1).max(60),
    street: z.string().max(120).default(''),
    number: z.string().max(20).default(''),
    postalCode: z.string().max(20).default(''),
    city: z.string().max(80).default(''),
    country: z.string().max(80).default(''),
  },
  async (input) => {
    const result = await hostRequest('/addresses', 'POST', input);
    return text(result);
  },
);

await server.connect(new StdioServerTransport());
