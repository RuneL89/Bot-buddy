import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { context, fail, hostRequest, text } from './host-client.js';

const server = new McpServer({ name: 'botbuddy-tasks', version: '0.1.0' });

server.tool(
  'wait_until',
  'Pause this task until a date/time. Ends your turn; Bot Buddy resumes you then.',
  { at: z.string().describe('ISO-8601 date-time'), reason: z.string().optional() },
  async ({ at, reason }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    const result = await hostRequest('/internal/waits', 'POST', {
      kind: 'timer',
      spec: { at },
      expiresAt: new Date(Date.parse(at) + 60 * 60 * 1000).toISOString(),
      reason: reason ?? at,
      runId: ctx.runId,
      botId: ctx.botId,
    });
    return text({ status: 'waiting', until: at, ...result });
  },
);

server.tool(
  'wait_for_email_reply',
  'Pause this task until a reply arrives on a Gmail thread (or the timeout expires).',
  {
    thread_id: z.string(),
    timeout_hours: z.number().min(1).max(24 * 30).default(72),
    reason: z.string().optional(),
  },
  async ({ thread_id, timeout_hours, reason }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    const expiresAt = new Date(Date.now() + timeout_hours * 3600_000).toISOString();
    const result = await hostRequest('/internal/waits', 'POST', {
      kind: 'email_reply',
      spec: { thread_id, timeout_hours },
      expiresAt,
      reason: reason ?? `reply on ${thread_id}`,
      runId: ctx.runId,
      botId: ctx.botId,
    });
    return text({ status: 'waiting', thread_id, expiresAt, ...result });
  },
);

server.tool(
  'watch_page',
  'Pause this task until a browser page reaches a state (for example an order confirmation).',
  {
    url: z.string().optional(),
    predicate: z.string().describe('Human-readable condition, e.g. "text Order confirmed appears"'),
    timeout_minutes: z.number().min(1).max(1440).default(30),
  },
  async ({ url, predicate, timeout_minutes }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    const result = await hostRequest('/internal/waits', 'POST', {
      kind: 'page',
      spec: { url, predicate },
      expiresAt: new Date(Date.now() + timeout_minutes * 60_000).toISOString(),
      reason: predicate,
      runId: ctx.runId,
      botId: ctx.botId,
    });
    return text({ status: 'waiting', predicate, ...result });
  },
);

server.tool(
  'wait_for_file',
  'Pause this task until a file appears.',
  {
    path: z.string(),
    timeout_minutes: z.number().min(1).max(1440).default(60),
  },
  async ({ path, timeout_minutes }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    const result = await hostRequest('/internal/waits', 'POST', {
      kind: 'file',
      spec: { path },
      expiresAt: new Date(Date.now() + timeout_minutes * 60_000).toISOString(),
      reason: `file ${path}`,
      runId: ctx.runId,
      botId: ctx.botId,
    });
    return text({ status: 'waiting', path, ...result });
  },
);

server.tool(
  'wait_for_owner',
  'Pause this task until the owner confirms a step (handoff, 2FA, bank verification).',
  { reason: z.string(), timeout_hours: z.number().min(1).max(168).default(24) },
  async ({ reason, timeout_hours }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    const result = await hostRequest('/internal/waits', 'POST', {
      kind: 'owner',
      spec: { reason },
      expiresAt: new Date(Date.now() + timeout_hours * 3600_000).toISOString(),
      reason,
      runId: ctx.runId,
      botId: ctx.botId,
    });
    return text({ status: 'waiting', ...result });
  },
);

server.tool(
  'notify_owner',
  'Send the owner a short notification without ending the task.',
  { message: z.string(), level: z.enum(['info', 'warn', 'success']).default('info') },
  async ({ message, level }) => {
    await hostRequest('/internal/notify', 'POST', { message, level });
    return text({ notified: true });
  },
);

server.tool(
  'report_outcome',
  'Mark this task done or failed and summarize what happened.',
  {
    status: z.enum(['done', 'failed']),
    summary: z.string(),
  },
  async ({ status, summary }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    const result = await hostRequest('/internal/tasks/outcome', 'POST', {
      status,
      summary,
      runId: ctx.runId,
    });
    return text(result);
  },
);

server.tool(
  'save_playbook',
  'Save this successful workflow as a reusable playbook.',
  {
    name: z.string(),
    description: z.string().optional(),
    steps: z.array(z.object({ kind: z.string(), instruction: z.string() })),
  },
  async ({ name, description, steps }) => {
    const ctx = context();
    const result = await hostRequest('/internal/playbooks', 'POST', {
      name,
      description,
      steps,
      runId: ctx.runId,
      botId: ctx.botId,
    });
    return text(result);
  },
);

server.tool('current_task', 'Show the durable task associated with this run.', {}, async () => {
  const ctx = context();
  if (!ctx.runId) return text(null);
  const task = await hostRequest(`/internal/tasks/current?runId=${encodeURIComponent(ctx.runId)}`);
  return text(task ?? { note: 'No durable task yet.' });
});

await server.connect(new StdioServerTransport());
