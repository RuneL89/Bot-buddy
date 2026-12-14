import { execFile } from 'node:child_process';
import Fastify, { type FastifyInstance } from 'fastify';
import type { Store } from './store.js';
import { hashToken } from './devices.js';

/**
 * Tailnet device listener: a second Fastify app sharing the loopback API's route table
 * but authenticating PAIRED DEVICE tokens (not the desktop bearer) and enforcing a
 * strict route allowlist. Everything not allow-listed — /internal/*, /hooks/*, vault,
 * Google tokens, settings, ZCode config — is refused for device clients.
 */

const CGNAT_RE = /\b100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.(\d{1,3})\.(\d{1,3})\b/;
const TAILSCALE_CLI_CANDIDATES = ['tailscale', 'C:\\Program Files\\Tailscale\\tailscale.exe'];

function run(command: string, args: string[], timeoutMs = 4000): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(command, args, { windowsHide: true, timeout: timeoutMs }, (error, stdout) => {
      if (error) reject(error);
      else resolve(String(stdout ?? ''));
    });
  });
}

/** The laptop's Tailscale IPv4 (100.64/10): via the CLI, else parsed from ipconfig. */
export async function detectTailnetIpv4(): Promise<string | null> {
  for (const cli of TAILSCALE_CLI_CANDIDATES) {
    try {
      const out = await run(cli, ['ip', '-4']);
      const ip = out.split(/\r?\n/).map((line) => line.trim()).find((line) => CGNAT_RE.test(line));
      if (ip) return ip;
    } catch {
      /* CLI missing — try the next candidate */
    }
  }
  try {
    const out = await run('ipconfig', []);
    const match = out.match(CGNAT_RE);
    if (match) return match[0];
  } catch {
    /* ignore */
  }
  return null;
}

// ---- device route policy ----------------------------------------------------

const AUTH_EXEMPT: Array<{ m: string; re: RegExp }> = [
  { m: 'GET', re: /^\/health$/ },
  { m: 'POST', re: /^\/devices\/claim$/ },
];

const ALLOWED: Array<{ m: string; re: RegExp }> = [
  // observation
  { m: 'GET', re: /^\/state$/ },
  { m: 'GET', re: /^\/bots$/ },
  { m: 'GET', re: /^\/models$/ },
  { m: 'GET', re: /^\/sessions$/ },
  // HW-2/HW-3 (sprint 10, owner-review list): the chats drawer's rename/delete, the
  // routines list's delete, and the coding project picker's bounded folder browser.
  // DELETEs are destructive but owner-intentional (a confirm dialog sits in front of
  // each on the phone) and every one appends an audit entry; /folders is read-only and
  // root-bounded server-side (folders.ts rejects every path outside the coding roots).
  { m: 'PATCH', re: /^\/sessions\/[\w-]+$/ },
  { m: 'DELETE', re: /^\/sessions\/[\w-]+$/ },
  { m: 'DELETE', re: /^\/routines\/[\w-]+$/ },
  { m: 'GET', re: /^\/folders$/ },
  { m: 'GET', re: /^\/messages$/ },
  { m: 'GET', re: /^\/runs\/[\w-]+$/ },
  { m: 'GET', re: /^\/approvals$/ },
  { m: 'GET', re: /^\/tasks$/ },
  { m: 'GET', re: /^\/tasks\/[\w-]+\/timeline$/ },
  { m: 'GET', re: /^\/waits$/ },
  { m: 'GET', re: /^\/activity$/ },
  { m: 'GET', re: /^\/screenshots\/[\w.-]+\.(png|jpg)$/ },
  // F-09: the deliverables card's size lookups (same root bounds as /files/read).
  { m: 'POST', re: /^\/files\/sizes$/ },
  { m: 'GET', re: /^\/autonomy$/ },
  // HW-1/HW-4 (sprint 8, owner-review list): laptop state for Hub ▸ Laptop; the approval
  // mode setting is readable via its EXACT key only — /settings/* stays desktop-only, and
  // there is still no device write to any setting. tool-permissions likewise read-only.
  // POST /addresses pre-admits the places widget's "Save address" (it returns later).
  { m: 'GET', re: /^\/system$/ },
  { m: 'GET', re: /^\/settings\/approvalMode$/ },
  { m: 'GET', re: /^\/tool-permissions$/ },
  { m: 'POST', re: /^\/addresses$/ },
  { m: 'GET', re: /^\/audit$/ },
  { m: 'GET', re: /^\/memory$/ },
  { m: 'GET', re: /^\/routines$/ },
  { m: 'GET', re: /^\/routines\/[\w-]+\/runs$/ },
  { m: 'GET', re: /^\/playbooks$/ },
  { m: 'GET', re: /^\/events$/ },
  // actions (same policy engine as the desktop — nothing is pre-approved here)
  { m: 'POST', re: /^\/chat$/ },
  { m: 'POST', re: /^\/runs\/[\w-]+\/cancel$/ },
  { m: 'POST', re: /^\/runs\/cancel-all$/ },
  { m: 'POST', re: /^\/approvals\/[\w-]+\/decide$/ },
  { m: 'POST', re: /^\/tasks\/[\w-]+\/handoff$/ },
  { m: 'POST', re: /^\/waits\/[\w-]+\/fire$/ },
  { m: 'POST', re: /^\/autonomy\/pause$/ },
  { m: 'POST', re: /^\/routines$/ },
  { m: 'POST', re: /^\/routines\/[\w-]+\/run$/ },
  { m: 'POST', re: /^\/routines\/[\w-]+\/opened$/ },
  { m: 'POST', re: /^\/coding\/start$/ },
  { m: 'POST', re: /^\/uploads$/ },
  { m: 'POST', re: /^\/files\/read$/ },
  { m: 'PUT', re: /^\/bots\/[\w-]+\/model$/ },
  { m: 'PATCH', re: /^\/routines\/[\w-]+$/ },
  // Vault manager (owner-review list 2026-12-07, docs/VAULT_PLAN.md §5): the phone's
  // Hub ▸ Vault. List responses are masked server-side — no secret field can appear in
  // them; reveal returns decrypted values only for an explicit user action behind the
  // phone's hold-to-confirm and is audited per call with device attribution; deletes are
  // owner-intentional with a confirm dialog in front of them on the phone. Legacy
  // /vault/cards and /vault/logins stay desktop-only; /internal/* stays hard-404 below.
  { m: 'GET',    re: /^\/vault\/items$/ },
  { m: 'POST',   re: /^\/vault\/items$/ },
  { m: 'PUT',    re: /^\/vault\/items\/[\w-]+$/ },
  { m: 'POST',   re: /^\/vault\/items\/[\w-]+\/reveal$/ },
  { m: 'DELETE', re: /^\/vault\/[\w-]+$/ },
  // Vault capture (same review): pending requests are metadata-only by construction;
  // fulfill/deny are the owner answering the agent mid-task (auto-save is the owner's
  // standing request, docs/VAULT_PLAN.md D-V1).
  { m: 'GET',    re: /^\/vault\/requests$/ },
  { m: 'POST',   re: /^\/vault\/requests\/[\w-]+\/fulfill$/ },
  { m: 'POST',   re: /^\/vault\/requests\/[\w-]+\/deny$/ },
  // Addresses (owner-review list 2026-12-07, docs/VAULT_PLAN.md §5): FULL PHONE PARITY for
  // the Addresses tab of Hub ▸ Vault (orchestrator ruling 2026-12-07 — parity wins over
  // the previous list+add-only option). PUT/DELETE are owner-intentional writes behind
  // confirm dialogs on the phone; every address mutation appends an audit entry
  // (address_add/address_update/address_delete, server.ts:1829/1856/1865). Only
  // POST /addresses was admitted before (HW-4, places-widget "Save address"); these three
  // extend it to read/edit/delete.
  { m: 'GET',    re: /^\/addresses$/ },
  { m: 'PUT',    re: /^\/addresses\/[\w-]+$/ },
  { m: 'DELETE', re: /^\/addresses\/[\w-]+$/ },
  // Skills & plugins (owner-review list 2026-12-13, docs/SKILLS_PHONE_PLAN.md §3): the
  // phone's Hub ▸ Skills & plugins — read-only browse of what the laptop's runs can use
  // (MCP servers, installed plugins with availability/marketplace info, skills) plus the
  // ONE admitted write: PUT /bots/:id/tools, the per-bot disabled-tool list (full-list
  // replace, <=200 entries, audited `permission`). The list only ever SUBTRACTS tools at
  // spawn (--disallowed-tools); payment/A5 tools stay carded by the policy engine no
  // matter what it contains, and the phone renders them non-toggleable too. Plugin
  // install/toggle, marketplace add, MCP add/remove and skills authoring stay desktop
  // only; /internal/* stays hard-404 below.
  { m: 'GET',    re: /^\/skills$/ },
  { m: 'GET',    re: /^\/zcode\/mcp$/ },
  { m: 'GET',    re: /^\/zcode\/plugins$/ },
  { m: 'GET',    re: /^\/zcode\/plugins\/available$/ },
  { m: 'GET',    re: /^\/bots\/[\w-]+\/tools$/ },
  { m: 'PUT',    re: /^\/bots\/[\w-]+\/tools$/ },
  // Final-answer classification (owner-review list 2026-12-13,
  // docs/ANSWER_CLASSIFIER_PLAN.md §4): the phone's per-run answer/progress labels for
  // visibility-first rendering — a cached read keyed by run id. A cache miss triggers ONE
  // small classification model call host-side (chat content goes to the model provider
  // for this feature; labels are cached on the laptop and every later request is free).
  // Read-only, no audit. The existing GET /runs/:id rule above is anchored to the bare
  // id and cannot match this path, and this rule is anchored to /classification exactly —
  // every other /runs/:id/* subpath stays 403; /internal/* stays hard-404 below.
  { m: 'GET', re: /^\/runs\/[\w-]+\/classification$/ },
  // Multi-bot system (owner-review list 2026-12-13, docs/MULTI_BOT_PLAN.md §4): full
  // Desktop + Phone parity for bot inventory, AI setup wizard, ArtCraft PhotoCraft custom
  // mascot previews/regeneration, editing personality.md/purpose.md, browsing/uploading
  // workspace files/outputs, and total deletion (behind confirm dialog, refuses primary
  // bot, verifies .botbuddy-bot marker). Phone POST /bots always derives workspacePath
  // under botsRoot server-side; POST /bots/:id/open-folder stays desktop-only (403 here).
  // Every write is audited with phone:<device-id> attribution; /internal/* stays hard-404.
  { m: 'GET',    re: /^\/bots\/[\w-]+$/ },
  { m: 'POST',   re: /^\/bots$/ },
  { m: 'PUT',    re: /^\/bots\/[\w-]+$/ },
  { m: 'DELETE', re: /^\/bots\/[\w-]+$/ },
  { m: 'POST',   re: /^\/bots\/wizard\/questions$/ },
  { m: 'POST',   re: /^\/bots\/wizard\/draft$/ },
  { m: 'POST',   re: /^\/bots\/wizard\/mascot$/ },
  { m: 'GET',    re: /^\/bots\/wizard\/mascot\/[a-f0-9]{16,32}$/ },
  { m: 'GET',    re: /^\/bots\/[\w-]+\/avatar$/ },
  { m: 'POST',   re: /^\/bots\/[\w-]+\/avatar\/generate$/ },
  { m: 'GET',    re: /^\/bots\/[\w-]+\/files$/ },
  { m: 'POST',   re: /^\/bots\/[\w-]+\/files$/ },
  { m: 'GET',    re: /^\/bots\/[\w-]+\/files\/download$/ },
  { m: 'DELETE', re: /^\/bots\/[\w-]+\/files$/ },
  // Approval rules (owner-review list 2026-12-14, docs/APPROVAL_POLICY_PLAN.md §4): full
  // Desktop + Phone parity for the Rules screen — list standing rules, add a bot/global
  // allow or ask-first rule, and delete one. Match keys are validated server-side
  // ({tool, server, actionClass, pathPrefix, domain, commandPattern, recipient, amountMax});
  // A5 payments stay carded regardless of any allow rule (policy engine), the hard deny
  // list is unbypassable, and every add/delete appends an audit entry attributed to
  // phone:<device-id> (desktop bearer = owner). Method+path-pinned: bare /rules and
  // /rules/:id only; /internal/* stays hard-404 below.
  { m: 'GET',    re: /^\/rules$/ },
  { m: 'POST',   re: /^\/rules$/ },
  { m: 'DELETE', re: /^\/rules\/[\w-]+$/ },
];

/** Remote GUI + app updates join in later phases; kept explicit here. */
const PLANNED: Array<{ m: string; re: RegExp }> = [
  { m: 'GET', re: /^\/devices\/apk\/latest$/ },
  // HW-5/R4 (sprint 11, owner-review list): the stream is the phone's frame feed (same
  // payload as /remote/screen, one NDJSON line per frame); /remote/move is the trackpad's
  // relative pointer drag — no audit entry per drag delta, clicks stay audited. Both remain
  // behind the device token and the remoteControl.enabled kill switch.
  { m: 'GET', re: /^\/remote\/stream$/ },
  { m: 'POST', re: /^\/remote\/move$/ },
  { m: 'GET', re: /^\/remote\/screen$/ },
  { m: 'POST', re: /^\/remote\/(click|type|key|scroll)$/ },
];

function matches(list: Array<{ m: string; re: RegExp }>, method: string, url: string): boolean {
  const path = url.split('?')[0];
  return list.some((rule) => rule.m === method && rule.re.test(path));
}

const FAIL_WINDOW_MS = 5 * 60_000;
const FAIL_LIMIT = 20;
const CLAIM_LIMIT = 30;

export interface TailnetAuthState {
  devices: Map<string, { lastTouch: number }>;
  failures: Map<string, { count: number; windowStart: number; blockedUntil: number }>;
  claims: Map<string, { count: number; windowStart: number; blockedUntil: number }>;
}

/**
 * Build the tailnet-facing Fastify app. `registerApi` reuses the HostServer's route
 * table; the hooks below sit in front of it.
 */
export function buildTailnetApp(opts: {
  store: Store;
  registerApi: (api: FastifyInstance) => void;
  bodyLimit?: number;
}): FastifyInstance {
  const { store } = opts;
  const app = Fastify({ logger: false, bodyLimit: opts.bodyLimit ?? 25_000_000 });
  const state: TailnetAuthState = { devices: new Map(), failures: new Map(), claims: new Map() };

  const windowEntry = (
    map: Map<string, { count: number; windowStart: number; blockedUntil: number }>,
    ip: string,
  ): { count: number; windowStart: number; blockedUntil: number } => {
    const now = Date.now();
    const entry = map.get(ip);
    if (!entry || entry.windowStart + FAIL_WINDOW_MS < now) {
      const fresh = { count: 0, windowStart: now, blockedUntil: 0 };
      map.set(ip, fresh);
      return fresh;
    }
    return entry;
  };

  const isBlocked = (
    map: Map<string, { count: number; windowStart: number; blockedUntil: number }>,
    ip: string,
  ): boolean => {
    const entry = map.get(ip);
    if (!entry) return false;
    if (entry.blockedUntil > Date.now()) return true;
    if (entry.windowStart + FAIL_WINDOW_MS < Date.now()) map.delete(ip);
    return false;
  };

  const isFailBlocked = (ip: string): boolean => isBlocked(state.failures, ip);

  const recordFailure = (ip: string): void => {
    const entry = windowEntry(state.failures, ip);
    entry.count += 1;
    if (entry.count >= FAIL_LIMIT) entry.blockedUntil = Date.now() + FAIL_WINDOW_MS;
  };

  /** Every pairing attempt counts — a legit phone only claims a handful of times ever. */
  const recordClaimAttempt = (ip: string): boolean => {
    const entry = windowEntry(state.claims, ip);
    entry.count += 1;
    if (entry.count > CLAIM_LIMIT) {
      entry.blockedUntil = Date.now() + FAIL_WINDOW_MS;
      return false;
    }
    return true;
  };

  app.addHook('onRequest', async (req, reply) => {
    const method = req.method.toUpperCase();
    const ip = req.ip ?? 'unknown';

    // Never reveal the internal surface to network clients, regardless of auth.
    const path = req.url.split('?')[0];
    if (path.startsWith('/internal/') || path.startsWith('/hooks/')) {
      await reply.code(404).send({ error: 'not found' });
      return;
    }
    if (matches(AUTH_EXEMPT, method, req.url)) {
      if (method === 'POST' && path === '/devices/claim') {
        if (isBlocked(state.claims, ip) || !recordClaimAttempt(ip)) {
          await reply.code(429).send({ error: 'too many pairing attempts; wait a few minutes' });
        }
      }
      return;
    }
    if (isFailBlocked(ip)) {
      await reply.code(429).send({ error: 'too many failed attempts; wait a few minutes' });
      return;
    }

    const header = req.headers.authorization ?? '';
    const token = header.startsWith('Bearer ') ? header.slice(7) : '';
    const device = token ? store.findDeviceByTokenHash(hashToken(token)) : undefined;
    if (!device) {
      recordFailure(ip);
      await reply.code(401).send({ error: 'device unauthorized' });
      return;
    }
    if (!matches(ALLOWED, method, req.url) && !matches(PLANNED, method, req.url)) {
      await reply.code(403).send({ error: 'not available to device clients' });
      return;
    }

    (req as any).device = device;
    const last = state.devices.get(device.id)?.lastTouch ?? 0;
    if (Date.now() - last > 60_000) {
      state.devices.set(device.id, { lastTouch: Date.now() });
      store.touchDevice(device.id);
    }
  });

  opts.registerApi(app);
  return app;
}
