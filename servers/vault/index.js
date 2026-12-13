import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { context, fail, hostRequest, text } from '../tasks/host-client.js';

// docs/VAULT_PLAN.md §6.1 — botbuddy-vault: the agent's side of dynamic in-task vault
// capture. request_entry opens an owner-facing wait (A0); read_entry returns decrypted
// content of note/id items only (A3-carded, D-V11). No tool here ever returns a login
// password or a card number: passwords flow only through autofill_login, card numbers
// only through the payment-grant release.

const server = new McpServer({ name: 'botbuddy-vault', version: '0.1.0' });

server.tool(
  'request_entry',
  'Ask the owner to save missing vault information (login, card, personal detail, note, ID or address) for the site you are working on. Creates a capture request, the task waits, and Bot Buddy resumes you once the owner answers — end your turn after calling this.',
  {
    kind: z.enum(['login', 'card', 'personal', 'note', 'id', 'address']),
    title: z.string().describe('Human phrase shown to the owner, e.g. "Log in to Amazon"'),
    site: z.string().optional().describe('Site or domain the entry is for, e.g. "amazon.com"'),
    fields: z
      .union([z.array(z.string()), z.record(z.boolean())])
      .describe('Wanted field NAMES only, e.g. ["username","password"] — never values'),
  },
  async ({ kind, title, site, fields }) => {
    const ctx = context();
    if (!ctx.runId) return fail('No Bot Buddy run context.');
    // `label` names the entry itself (the capture sheet's label input) — not a field.
    const names = Array.isArray(fields) ? fields : fields && typeof fields === 'object' ? Object.keys(fields) : [];
    if (names.map(String).includes('label')) {
      return fail(
        'label is not a requestable field — it names the entry itself; put the entry name in title (or site) and request the real fields (e.g. username, password, number).',
      );
    }
    const result = await hostRequest('/internal/vault/request', 'POST', {
      kind,
      title,
      ...(site ? { site } : {}),
      fields: fields ?? [],
      runId: ctx.runId,
      botId: ctx.botId,
    });
    // The task now parks on the vault_request wait — end the turn; the resume prompt
    // arrives when the owner fulfills, denies, or (background tasks) the wait expires.
    return text({ status: 'waiting', ...result });
  },
);

server.tool(
  'read_entry',
  'Read a saved secure note or ID/document entry by id, or by kind + site/label match. Login and card entries are refused: use autofill_login for logins and the payment flow (pay_with_saved_card) for cards.',
  {
    id: z.string().optional().describe('Vault item id (vlt-…), from list results or your own notes'),
    kind: z.enum(['note', 'id']).optional().describe('Only note and id entries are readable'),
    site: z.string().optional().describe('Site match for id entries stored with a site hint'),
    label: z.string().optional().describe('Label match, e.g. "Wifi box"'),
  },
  async ({ id, kind, site, label }) => {
    const items = await hostRequest(kind ? `/vault/items?kind=${encodeURIComponent(kind)}` : '/vault/items');
    const list = Array.isArray(items) ? items : [];
    let entry;
    if (id) {
      entry = list.find((item) => item.id === id);
      if (!entry) return fail(`No vault entry with id ${id}.`);
    } else if (kind && (site || label)) {
      const needle = String(site ?? label ?? '').toLowerCase();
      entry = list.find(
        (item) =>
          String(item.site ?? '').toLowerCase() === needle ||
          String(item.label ?? '').toLowerCase() === needle,
      );
      if (!entry) return fail(`No saved ${kind} entry matching "${needle}".`);
    } else {
      return fail('Provide an id, or kind plus site/label to match.');
    }
    // D-V11: notes and IDs only. Everything else routes to its fill-only tool.
    if (entry.kind === 'login' || entry.kind === 'card' || entry.kind === 'personal') {
      return fail(
        entry.kind === 'login'
          ? 'Login credentials are never returned. Use botbuddy-browser autofill_login to fill them; if none is saved, call botbuddy-vault request_entry instead.'
          : entry.kind === 'card'
            ? 'Card numbers are never returned. Use the payment flow (botbuddy-browser pay_with_saved_card) to use a saved card.'
            : 'Personal info has no secret content; use its list fields directly.',
      );
    }
    if (entry.kind !== 'note' && entry.kind !== 'id') {
      return fail(`Entries of kind ${entry.kind} are not readable here.`);
    }
    // Carded by default (classifier A3); the decrypted content is the contracted exception
    // to "no secrets in the transcript" (D-V7/D-V11). Approval args are redacted upstream.
    const revealed = await hostRequest(`/vault/items/${encodeURIComponent(entry.id)}/reveal`, 'POST', {});
    return text({ id: entry.id, kind: entry.kind, label: entry.label ?? entry.site, ...revealed });
  },
);

await server.connect(new StdioServerTransport());
