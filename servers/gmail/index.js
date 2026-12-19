import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { fail, hostRequest, text } from '../tasks/host-client.js';

const server = new McpServer({ name: 'botbuddy-gmail', version: '0.1.0' });

// googleapis 190 takes ~12s to import; loading it eagerly blew past the MCP
// handshake timeout and the server was reported as failed to connect.
let googleModule = null;
async function googleLib() {
  googleModule ??= await import('googleapis');
  return googleModule.google;
}

async function gmailFor(account) {
  const google = await googleLib();
  const data = await hostRequest(`/internal/google/token?account=${encodeURIComponent(account ?? '')}`);
  const auth = new google.auth.OAuth2();
  auth.setCredentials({ access_token: data.accessToken });
  return { gmail: google.gmail({ version: 'v1', auth }), email: data.email };
}

function decode(data) {
  if (!data) return '';
  return Buffer.from(data, 'base64url').toString('utf8');
}

function stripHtml(value) {
  return value
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/\s+/g, ' ')
    .trim();
}

function extractBody(payload) {
  if (!payload) return '';
  if (payload.body?.data) {
    const decoded = decode(payload.body.data);
    return payload.mimeType === 'text/html' ? stripHtml(decoded) : decoded;
  }
  let html = '';
  for (const part of payload.parts ?? []) {
    const inner = extractBody(part);
    if (part.mimeType === 'text/plain' && inner) return inner;
    if (part.mimeType === 'text/html' && inner) html = inner;
  }
  return html;
}

function header(payload, name) {
  const found = (payload?.headers ?? []).find((item) => item.name?.toLowerCase() === name.toLowerCase());
  return found?.value ?? '';
}

function rawMessage({ to, subject, body, cc, bcc }) {
  const lines = [
    `To: ${to}`,
    cc ? `Cc: ${cc}` : '',
    bcc ? `Bcc: ${bcc}` : '',
    `Subject: ${subject}`,
    'MIME-Version: 1.0',
    'Content-Type: text/plain; charset="UTF-8"',
    '',
    body,
  ].filter((line, index) => line !== '' || index > 5);
  return Buffer.from(lines.join('\r\n'), 'utf8').toString('base64url');
}

server.tool(
  'search',
  'Search Gmail. Uses Gmail query syntax (e.g. "from:alice is:unread newer_than:7d").',
  {
    query: z.string().describe('Gmail search query'),
    max_results: z.number().min(1).max(50).default(10),
    account: z.string().optional(),
  },
  async ({ query, max_results, account }) => {
    try {
      const { gmail, email } = await gmailFor(account);
      const list = await gmail.users.messages.list({ userId: 'me', q: query, maxResults: max_results });
      const messages = [];
      for (const item of list.data.messages ?? []) {
        const detail = await gmail.users.messages.get({
          userId: 'me',
          id: item.id,
          format: 'metadata',
          metadataHeaders: ['Subject', 'From', 'To', 'Date'],
        });
        messages.push({
          id: item.id,
          threadId: detail.data.threadId,
          subject: header(detail.data.payload, 'Subject'),
          from: header(detail.data.payload, 'From'),
          to: header(detail.data.payload, 'To'),
          date: header(detail.data.payload, 'Date'),
          snippet: detail.data.snippet,
        });
      }
      return text({ account: email, count: messages.length, messages });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'read_thread',
  'Read a Gmail thread with decoded bodies.',
  { thread_id: z.string(), account: z.string().optional() },
  async ({ thread_id, account }) => {
    try {
      const { gmail, email } = await gmailFor(account);
      const thread = await gmail.users.threads.get({ userId: 'me', id: thread_id, format: 'full' });
      const messages = (thread.data.messages ?? []).map((message) => ({
        id: message.id,
        from: header(message.payload, 'From'),
        to: header(message.payload, 'To'),
        date: header(message.payload, 'Date'),
        subject: header(message.payload, 'Subject'),
        body: extractBody(message.payload).slice(0, 12000),
      }));
      return text({ account: email, thread_id, messages });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool('list_labels', 'List Gmail labels.', { account: z.string().optional() }, async ({ account }) => {
  try {
    const { gmail } = await gmailFor(account);
    const labels = await gmail.users.labels.list({ userId: 'me' });
    return text(labels.data.labels ?? []);
  } catch (error) {
    return fail(String(error));
  }
});

server.tool(
  'create_draft',
  'Create a Gmail draft without sending it.',
  {
    to: z.string(),
    subject: z.string(),
    body: z.string(),
    cc: z.string().optional(),
    bcc: z.string().optional(),
    thread_id: z.string().optional(),
    account: z.string().optional(),
  },
  async ({ to, subject, body, cc, bcc, thread_id, account }) => {
    try {
      const { gmail, email } = await gmailFor(account);
      const draft = await gmail.users.drafts.create({
        userId: 'me',
        requestBody: {
          message: {
            raw: rawMessage({ to, subject, body, cc, bcc }),
            threadId: thread_id,
          },
        },
      });
      return text({ account: email, draft_id: draft.data.id, message_id: draft.data.message?.id });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'send',
  'Send an email. This is a sensitive action and requires owner approval.',
  {
    to: z.string(),
    subject: z.string(),
    body: z.string(),
    cc: z.string().optional(),
    bcc: z.string().optional(),
    thread_id: z.string().optional(),
    account: z.string().optional(),
  },
  async ({ to, subject, body, cc, bcc, thread_id, account }) => {
    try {
      const { gmail, email } = await gmailFor(account);
      const sent = await gmail.users.messages.send({
        userId: 'me',
        requestBody: {
          raw: rawMessage({ to, subject, body, cc, bcc }),
          threadId: thread_id,
        },
      });
      return text({ account: email, message_id: sent.data.id, thread_id: sent.data.threadId });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'archive',
  'Archive a message (remove it from the inbox).',
  { message_id: z.string(), account: z.string().optional() },
  async ({ message_id, account }) => {
    try {
      const { gmail } = await gmailFor(account);
      await gmail.users.messages.modify({
        userId: 'me',
        id: message_id,
        requestBody: { removeLabelIds: ['INBOX'] },
      });
      return text({ archived: message_id });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'mark_read',
  'Mark a message as read.',
  { message_id: z.string(), account: z.string().optional() },
  async ({ message_id, account }) => {
    try {
      const { gmail } = await gmailFor(account);
      await gmail.users.messages.modify({
        userId: 'me',
        id: message_id,
        requestBody: { removeLabelIds: ['UNREAD'] },
      });
      return text({ marked_read: message_id });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'trash',
  'Move a message to the trash. Requires approval.',
  { message_id: z.string(), account: z.string().optional() },
  async ({ message_id, account }) => {
    try {
      const { gmail } = await gmailFor(account);
      await gmail.users.messages.trash({ userId: 'me', id: message_id });
      return text({ trashed: message_id });
    } catch (error) {
      return fail(String(error));
    }
  },
);

await server.connect(new StdioServerTransport());
