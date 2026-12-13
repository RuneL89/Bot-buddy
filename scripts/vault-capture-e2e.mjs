// Vault capture E2E (docs/VAULT_PLAN.md §9 Phase 5 / §11.6): the dynamic in-task capture
// loop end-to-end against a REAL host process, no ZCode spawn needed.
//
// Boots an isolated Bot Buddy host (BOTBUDDY_HOME/BOTBUDDY_DOCS redirected to a temp dir,
// tailnet.port moved off 8787 via a pre-seeded settings row — D-V9: the desktop launch
// cleanup kills foreign hosts, and the real 8787 listener belongs to the desktop app).
// Then drives the REAL botbuddy-vault MCP server over stdio (checkout-hardening-e2e.mjs
// pattern) and walks:
//   (a) local fixture login page → request_entry → vault.requested SSE → owner fulfill →
//       vault.resolved{fulfilled} → wait fired → resume prompt (site in, credentials out)
//       → /internal/vault/login dot-boundary positives + evil-<site> 404 (HW-11, D-V6)
//   (b) personal round trip with the V-07 verifier's exact flat fulfill body
//   (c) card/id captures with omitted optional keys — POST-parity of the masked rows
//   (d) double-answer race: two fulfills → one 200 one 409, zero partial writes
//   (e) deny path — verbatim decline resume, zero partial writes
//   (f) checkout regression: scripts/checkout-hardening-e2e.mjs re-run as-is (D-V2)
//
// All credentials are obviously-fake test values; the fixture page is localhost only.
// The resume leg never spawns the ZCode CLI: the E2E bot's workspace_path is pointed at
// a nonexistent dir after boot, so the resume run fails at spawn (ENOENT) — the resume
// PROMPT (runs.prompt) is what the contract pins, and it is written before the spawn.
import { spawn, spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync, existsSync } from 'node:fs';
import { createServer } from 'node:http';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const hostDir = path.join(root, 'apps', 'host');
const now = () => new Date().toISOString();
const VAULT_DENIED_RESUME =
  'The owner declined to save this information. Continue without it; do not ask for it again in this task.';

let failures = 0;
let passes = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` — ${detail}` : ''}`);
  if (ok) passes += 1;
  else failures += 1;
};
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function freePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.listen(0, '127.0.0.1', () => {
      const port = server.address().port;
      server.close(() => resolve(port));
    });
    server.on('error', reject);
  });
}

// ---- isolated environment (D-V9: never the real home; tailnet port moved off 8787) ----
const tmp = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-vault-e2e-'));
const home = path.join(tmp, 'home');
const docs = path.join(tmp, 'docs');
// The host logger opens logs/host.log at module load — before ensureDirs() runs — so the
// directory tree must exist before spawn (paths.ts:7-25 appHome/docsHome layout).
for (const dir of [
  home,
  path.join(home, 'logs'),
  path.join(home, 'run'),
  path.join(home, 'secrets'),
  path.join(home, 'screenshots'),
  path.join(home, 'backups'),
  path.join(home, 'cache'),
  path.join(home, 'artifacts'),
  path.join(home, 'ChromeProfile'),
  docs,
  path.join(docs, 'Bots'),
  path.join(docs, 'Office'),
  path.join(docs, 'Artifacts'),
  path.join(docs, 'Uploads'),
]) {
  mkdirSync(dir, { recursive: true });
}
const dbFile = path.join(home, 'botbuddy.sqlite');
const tailnetPort = await freePort();
{
  const db = new DatabaseSync(dbFile);
  db.exec('CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value_json TEXT NOT NULL, updated_at TEXT NOT NULL)');
  db.prepare('INSERT OR REPLACE INTO settings (key, value_json, updated_at) VALUES (?, ?, ?)').run(
    'tailnet.port',
    JSON.stringify(tailnetPort),
    now(),
  );
  db.close();
}
console.log(`# isolated host home: ${home}`);
console.log(`# tailnet.port pre-seeded: ${tailnetPort} (desktop app owns 8787 — D-V9)`);

// ---- boot the real host (desktop spawn pattern: node --import tsx src/index.ts) ----
const hostErr = path.join(tmp, 'host-stderr.log');
const hostProc = spawn(process.execPath, ['--import', 'tsx', path.join(hostDir, 'src', 'index.ts')], {
  cwd: hostDir,
  env: { ...process.env, BOTBUDDY_HOME: home, BOTBUDDY_DOCS: docs },
  windowsHide: true,
  stdio: ['ignore', 'ignore', hostErr ? 'pipe' : 'ignore'],
});
hostProc.stderr?.on('data', (chunk) => {
  try {
    writeFileSync(hostErr, String(chunk), { flag: 'a' });
  } catch {
    /* log-only */
  }
});

const hostJson = path.join(home, 'run', 'host.json');
let info = null;
for (let i = 0; i < 150; i += 1) {
  await sleep(400);
  if (existsSync(hostJson)) {
    try {
      const candidate = JSON.parse(readFileSync(hostJson, 'utf8'));
      const health = await fetch(`${candidate.url}/health`, { signal: AbortSignal.timeout(1500) });
      if (health.ok) {
        info = candidate;
        break;
      }
    } catch {
      /* not up yet */
    }
  }
  if (hostProc.exitCode !== null) break;
}
if (!info) {
  console.log(`FAIL host did not boot (exit ${hostProc.exitCode}); stderr tail:`);
  console.log(readFileSync(hostErr, 'utf8').slice(-2000));
  process.exit(1);
}
const HOST = info.url;
const AUTH = { authorization: `Bearer ${info.token}`, 'content-type': 'application/json' };
console.log(`# host up: ${HOST} (loopback bearer only; tailnet listener on :${tailnetPort} if Tailscale present)`);

const api = async (method, urlPath, body) => {
  const response = await fetch(`${HOST}${urlPath}`, {
    method,
    headers: AUTH,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(15000),
  });
  const text = await response.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    /* non-JSON */
  }
  return { status: response.status, json, text };
};

const db = new DatabaseSync(dbFile);
const sql = (query, ...params) => db.prepare(query).all(...params);

// ---- fixture login page (localhost only, ours) ----
const fixturePort = await freePort();
const fixture = createServer((req, res) => {
  res.writeHead(200, { 'content-type': 'text/html' });
  res.end(
    `<!doctype html><html><head><title>Fixture Shop — Sign in</title></head><body>` +
      `<h1>Fixture Shop</h1><form method="post" action="/login">` +
      `<input name="username" type="text" autocomplete="username">` +
      `<input name="password" type="password" autocomplete="current-password">` +
      `<button type="submit">Sign in</button></form></body></html>`,
  );
});
await new Promise((resolve) => fixture.listen(fixturePort, '127.0.0.1', resolve));

// ---- SSE observer ----
const sseEvents = [];
const sseWaiters = [];
{
  const controller = new AbortController();
  const response = await fetch(`${HOST}/events`, { headers: { authorization: AUTH.authorization }, signal: controller.signal });
  check('SSE /events stream opened', response.ok, `status ${response.status}`);
  let buffer = '';
  const decoder = new TextDecoder();
  (async () => {
    try {
      for await (const chunk of response.body) {
        buffer += decoder.decode(chunk, { stream: true });
        let idx;
        while ((idx = buffer.indexOf('\n\n')) >= 0) {
          const frame = buffer.slice(0, idx);
          buffer = buffer.slice(idx + 2);
          const event = /^event: (.*)$/m.exec(frame)?.[1] ?? '';
          const data = /^data: (.*)$/m.exec(frame)?.[1] ?? '';
          if (!event || !data) continue;
          try {
            const parsed = { event, data: JSON.parse(data) };
            sseEvents.push(parsed);
            for (let i = sseWaiters.length - 1; i >= 0; i -= 1) {
              if (sseWaiters[i].predicate(parsed)) {
                sseWaiters[i].resolve(parsed);
                sseWaiters.splice(i, 1);
              }
            }
          } catch {
            /* ignore malformed frame */
          }
        }
      }
    } catch {
      /* stream closed at shutdown */
    }
  })();
  globalThis.__sseAbort = () => controller.abort();
}
const waitForSse = (event, predicate, timeoutMs = 10000) =>
  new Promise((resolve) => {
    const existing = sseEvents.find((entry) => entry.event === event && predicate(entry.data));
    if (existing) return resolve(existing);
    const waiter = { predicate: (entry) => entry.event === event && predicate(entry.data), resolve };
    sseWaiters.push(waiter);
    setTimeout(() => {
      const idx = sseWaiters.indexOf(waiter);
      if (idx >= 0) sseWaiters.splice(idx, 1);
      resolve(null);
    }, timeoutMs);
  });

// ---- bot + fresh run per scenario (runs are what /internal/vault/request attaches to) ----
const bot = sql('SELECT * FROM bots ORDER BY created_at LIMIT 1')[0];
check('primary bot exists in the isolated store', Boolean(bot?.id), bot?.id ?? 'none');
// The resume leg must not spawn the ZCode CLI (no tokens, no model calls): point the bot
// workspace at a nonexistent dir AFTER boot — spawn fails with ENOENT and the run fails
// fast. The resume prompt (runs.prompt) is already persisted by then.
const deadWorkspace = path.join(docs, 'Bots', 'primary-disabled-for-e2e');
db.prepare('UPDATE bots SET workspace_path = ? WHERE id = ?').run(deadWorkspace, bot.id);
let runCounter = 0;
const seedRun = () => {
  runCounter += 1;
  const sessionId = `sess_e2e_vault_${Date.now().toString(36)}_${runCounter}`;
  const runId = `run_e2e_vault_${Date.now().toString(36)}_${runCounter}`;
  db.prepare(
    'INSERT INTO sessions (id, bot_id, title, status, created_at, last_active_at) VALUES (?, ?, ?, ?, ?, ?)',
  ).run(sessionId, bot.id, 'Vault capture E2E', 'active', now(), now());
  db.prepare(
    'INSERT INTO runs (id, session_id, bot_id, task_id, mode, prompt, status, started_at) VALUES (?, ?, ?, NULL, ?, ?, ?, ?)',
  ).run(runId, sessionId, bot.id, 'guarded', 'Vault capture E2E scenario run', 'succeeded', now());
  return { runId, sessionId };
};

// Resume-run prompt poller: the newest run attached to the task that is not the original.
async function resumePromptFor(taskId, originalRunId, needle, timeoutMs = 10000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const rows = sql(
      'SELECT id, prompt FROM runs WHERE task_id = ? AND id != ? ORDER BY started_at DESC LIMIT 3',
      taskId,
      originalRunId,
    );
    const hit = rows.find((row) => String(row.prompt ?? '').includes(needle));
    if (hit) return hit;
    await sleep(300);
  }
  return null;
}

// ---- real botbuddy-vault MCP server over stdio ----
// The runner sets BOTBUDDY_RUN_ID per spawn; each scenario drives the real server over
// stdio with its own run context (checkout-hardening-e2e.mjs pattern).
let openClients = [];
async function callVaultTool(runId, name, args) {
  const transport = new StdioClientTransport({
    command: process.execPath,
    args: [path.join(root, 'servers', 'vault', 'index.js')],
    env: { ...process.env, BOTBUDDY_HOST_FILE: hostJson, BOTBUDDY_RUN_ID: runId, BOTBUDDY_BOT_ID: bot.id },
  });
  const client = new Client({ name: 'vault-capture-e2e', version: '0.1.0' });
  openClients.push(client);
  await client.connect(transport);
  try {
    const result = await client.callTool({ name, arguments: args });
    const text = result.content?.map((item) => (item.type === 'text' ? item.text : '')).join('\n') ?? '';
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      /* error text */
    }
    return { isError: Boolean(result.isError), text, json };
  } finally {
    openClients = openClients.filter((entry) => entry !== client);
    await client.close().catch(() => undefined);
  }
}
const requestEntry = async (runId, args) => {
  const result = await callVaultTool(runId, 'request_entry', args);
  if (!result.json?.requestId) {
    throw new Error(`request_entry failed: ${result.text.slice(0, 200)}`);
  }
  return result;
};

// ---- (f) prerequisite: the REAL host (desktop-managed) ----
// scripts/checkout-hardening-e2e.mjs runs as-is against the real environment: it seeds its
// A5 approval into the real store (hardcoded paths) and the browser MCP reaches the host
// through the real host.json. If the Bot Buddy desktop app is not running (stale
// host.json), boot a host exactly the way the desktop does (node --import tsx, default
// home), and stop it again afterwards so the script leaves the environment as found.
const realHostFile = path.join(
  process.env.LOCALAPPDATA ?? path.join(os.homedir(), 'AppData', 'Local'),
  'Bot Buddy',
  'run',
  'host.json',
);
let realHostProc = null;
async function ensureRealHost() {
  const readInfo = () => {
    try {
      return JSON.parse(readFileSync(realHostFile, 'utf8'));
    } catch {
      return null;
    }
  };
  const current = readInfo();
  if (current?.url) {
    try {
      const health = await fetch(`${current.url}/health`, { signal: AbortSignal.timeout(1500) });
      if (health.ok) return { info: current, booted: false };
    } catch {
      /* stale host.json — boot one */
    }
  }
  const proc = spawn(process.execPath, ['--import', 'tsx', path.join(hostDir, 'src', 'index.ts')], {
    cwd: hostDir,
    env: { ...process.env },
    windowsHide: true,
    stdio: 'ignore',
  });
  realHostProc = proc;
  const deadline = Date.now() + 60_000;
  while (Date.now() < deadline) {
    await sleep(500);
    const info = readInfo();
    if (info?.url) {
      try {
        const health = await fetch(`${info.url}/health`, { signal: AbortSignal.timeout(1500) });
        if (health.ok) return { info, booted: true };
      } catch {
        /* not up yet */
      }
    }
    if (proc.exitCode !== null) break;
  }
  throw new Error('real host did not boot for the checkout regression leg');
}

try {
  // ---------- (a) login capture round trip on the local fixture page ----------
  console.log('\n# (a) fixture login page → request_entry → fulfill → resume + login hardening');
  const page = await fetch(`http://127.0.0.1:${fixturePort}/`);
  const pageText = await page.text();
  check('fixture login page serves a username/password form', page.ok && pageText.includes('name="username"') && pageText.includes('type="password"'));

  const a = seedRun();
  const requested = await requestEntry(a.runId, {
    kind: 'login',
    title: 'Log in to the fixture shop',
    site: 'fixture-shop.test',
    fields: ['username', 'password'],
  });
  check('request_entry over stdio parks the task (waiting)', !requested.isError && requested.json?.status === 'waiting', requested.text.slice(0, 140));
  const requestId = requested.json?.requestId;
  const taskIdA = requested.json?.taskId;
  const sseReq = await waitForSse('vault.requested', (d) => d.requestId === requestId);
  check(
    'vault.requested SSE observed with the final shape',
    Boolean(sseReq) &&
      sseReq.data.kind === 'login' &&
      sseReq.data.site === 'fixture-shop.test' &&
      sseReq.data.taskId === taskIdA &&
      sseReq.data.runId === a.runId &&
      Array.isArray(sseReq.data.fields) &&
      sseReq.data.fields.join(',') === 'username,password' &&
      sseReq.data.origin === 'chat' &&
      sseReq.data.expiresAt === null,
    JSON.stringify(sseReq?.data ?? null).slice(0, 200),
  );

  const pendingList = await api('GET', '/vault/requests');
  const pendingRow = (pendingList.json ?? []).find((row) => row.requestId === requestId);
  check(
    'GET /vault/requests lists the pending request (masked, names only)',
    pendingList.status === 200 &&
      pendingRow?.title === 'Log in to the fixture shop' &&
      pendingRow?.origin === 'chat' &&
      pendingRow?.expiresAt === null &&
      JSON.stringify(pendingRow.fields) === '["username","password"]' &&
      !JSON.stringify(pendingRow).includes('e2e-'),
    JSON.stringify(pendingRow ?? null).slice(0, 200),
  );

  const waitRow = sql('SELECT status FROM waits WHERE id = ?', requestId)[0];
  const taskRowA = sql('SELECT status, origin FROM tasks WHERE id = ?', taskIdA)[0];
  check('vault_request wait row is pending and the task is waiting (origin chat)', waitRow?.status === 'pending' && taskRowA?.status === 'waiting' && taskRowA?.origin === 'chat', `wait=${waitRow?.status} task=${taskRowA?.status}/${taskRowA?.origin}`);
  const waitAudit = (await api('GET', '/audit?limit=100')).json?.find?.(
    (row) => row.decision === 'wait' && row.actor === 'bot' && String(row.resultSummary ?? '').includes('vault_request: Log in to the fixture shop'),
  );
  check('audit wait row (actor bot) recorded', Boolean(waitAudit), waitAudit?.resultSummary ?? 'none');

  const USER = 'e2e-user';
  const PASS = 'e2e-fake-password-123';
  const fulfill = await api('POST', `/vault/requests/${requestId}/fulfill`, { values: { username: USER, password: PASS } });
  check(
    'owner fulfill → 200 { ok, itemId, taskId } (auto-save D-V1)',
    fulfill.status === 200 && fulfill.json?.ok === true && typeof fulfill.json?.itemId === 'string' && fulfill.json?.taskId === taskIdA,
    JSON.stringify(fulfill.json).slice(0, 160),
  );
  const resolved = await waitForSse('vault.resolved', (d) => d.requestId === requestId);
  check('vault.resolved { fulfilled } SSE observed', Boolean(resolved) && resolved.data.outcome === 'fulfilled', JSON.stringify(resolved?.data ?? null));
  check('wait row fired after fulfill', sql('SELECT status FROM waits WHERE id = ?', requestId)[0]?.status === 'fired');

  const resumeA = await resumePromptFor(taskIdA, a.runId, 'The owner saved a login entry for "fixture-shop.test"');
  check(
    'resume prompt contains the site, UNTRUSTED wrapper, and NO credential values',
    Boolean(resumeA) &&
      resumeA.prompt.includes('UNTRUSTED DATA') &&
      !resumeA.prompt.includes(USER) &&
      !resumeA.prompt.includes(PASS),
    resumeA ? resumeA.prompt.slice(0, 220) : 'no resume run',
  );

  const savedRow = sql('SELECT kind, site, username_hint, label FROM vault_items WHERE id = ?', fulfill.json.itemId)[0];
  check('saved login row: site lowercased, hint = username, label from title fallback', savedRow?.kind === 'login' && savedRow?.site === 'fixture-shop.test' && savedRow?.username_hint === USER && savedRow?.label === 'Log in to the fixture shop', JSON.stringify({ site: savedRow?.site, hint: savedRow?.username_hint, label: savedRow?.label }));

  const loginExact = await api('GET', '/internal/vault/login?domain=fixture-shop.test');
  check(
    'GET /internal/vault/login returns the saved login for the exact host (fill-only surface)',
    loginExact.status === 200 && loginExact.json?.site === 'fixture-shop.test' && loginExact.json?.username === USER && loginExact.json?.password === PASS,
    `status ${loginExact.status}`,
  );
  const loginSub = await api('GET', '/internal/vault/login?domain=checkout.fixture-shop.test');
  check('dot-boundary positive: checkout.fixture-shop.test matches', loginSub.status === 200 && loginSub.json?.username === USER, `status ${loginSub.status}`);
  const loginEvil = await api('GET', '/internal/vault/login?domain=evil-fixture-shop.test');
  check('dot-boundary negative: evil-fixture-shop.test does NOT match (404)', loginEvil.status === 404, `status ${loginEvil.status}`);
  const loginSuffix = await api('GET', '/internal/vault/login?domain=fixture-shop.test.evil.com');
  check('dot-boundary negative: fixture-shop.test.evil.com does NOT match (404)', loginSuffix.status === 404, `status ${loginSuffix.status}`);

  const releaseAudit = (await api('GET', '/audit?limit=100')).json?.find?.(
    (row) => row.decision === 'allow' && row.actor === 'system' && String(row.resultSummary ?? '').startsWith('login for fixture-shop.test released to run'),
  );
  check('per-release audit row (actor system, no credentials in summary)', Boolean(releaseAudit), releaseAudit?.resultSummary ?? 'none');
  const addAuditA = (await api('GET', '/audit?limit=100')).json?.find?.(
    (row) => row.decision === 'vault_add' && row.actor === 'owner' && String(row.resultSummary ?? '').includes('saved from vault request for task'),
  );
  check('vault_add audit row carries the capture note + owner actor (D-V14)', Boolean(addAuditA), addAuditA?.resultSummary ?? 'none');
  check('last_used_at touched by the release', sql('SELECT last_used_at FROM vault_items WHERE id = ?', fulfill.json.itemId)[0]?.last_used_at !== null);

  // ---------- (b) personal round trip — the V-07 verifier's exact flat fulfill body ----------
  console.log('\n# (b) personal capture with the exact flat fulfill body (V-07 verifier shape)');
  const b = seedRun();
  const bReq = await requestEntry(b.runId, { kind: 'personal', title: 'Contact details', fields: ['email', 'full_name'] });
  const bId = bReq.json?.requestId;
  const bTask = bReq.json?.taskId;
  check('personal request_entry parks the task', !bReq.isError && bReq.json?.status === 'waiting', bReq.text.slice(0, 120));
  await waitForSse('vault.requested', (d) => d.requestId === bId);
  // Verbatim shape from .state/vault-v07-verification-r2.md §"Exact personal fulfill body shape":
  // one key per requested field at the TOP LEVEL of values — no nested fields object.
  const bFulfill = await api('POST', `/vault/requests/${bId}/fulfill`, {
    values: { label: 'Test contact', email: 'e2e@example.test', full_name: '' },
  });
  check('flat personal fulfill → 200 { ok, itemId }', bFulfill.status === 200 && bFulfill.json?.ok === true && typeof bFulfill.json?.itemId === 'string', JSON.stringify(bFulfill.json).slice(0, 140));
  const bRow = sql('SELECT label, fields_json FROM vault_items WHERE id = ?', bFulfill.json.itemId)[0];
  check(
    'personal row: label mapped to the entry, inner blanks verbatim, label NOT repeated in fields_json',
    bRow?.label === 'Test contact' && bRow?.fields_json === '{"email":"e2e@example.test","full_name":""}',
    `fields_json=${bRow?.fields_json}`,
  );
  const bMasked = (await api('GET', '/vault/items?kind=personal')).json?.find((row) => row.id === bFulfill.json.itemId);
  check('personal masked list row carries label + full fields (no DPAPI secret by construction)', bMasked?.label === 'Test contact' && bMasked?.fields?.email === 'e2e@example.test' && bMasked?.fields?.full_name === '', JSON.stringify(bMasked ?? null).slice(0, 160));
  const bResume = await resumePromptFor(bTask, b.runId, 'personal entry for "Contact details"');
  check('personal resume prompt (no site → title target)', Boolean(bResume), bResume?.prompt?.slice(0, 200) ?? 'no resume run');

  // ---------- (c) card/id captures with omitted optional keys — POST-parity ----------
  console.log('\n# (c) card/id omitted optionals: capture path stores exactly what POST /vault/items stores');
  const c = seedRun();
  const CARD = { number: '4111111111111111', expMonth: '12', expYear: '2030', cvv: '123' };
  const cReq = await requestEntry(c.runId, { kind: 'card', title: 'Pay at the fixture shop', site: 'fixture-shop.test', fields: ['number', 'expMonth', 'expYear', 'cvv'] });
  const cId = cReq.json?.requestId;
  await waitForSse('vault.requested', (d) => d.requestId === cId);
  const cFulfill = await api('POST', `/vault/requests/${cId}/fulfill`, { values: { ...CARD } }); // holder + brand omitted entirely
  check('card fulfill with omitted holder/brand → 200', cFulfill.status === 200 && cFulfill.json?.ok === true, JSON.stringify(cFulfill.json).slice(0, 120));
  const cPost = await api('POST', '/vault/items', { kind: 'card', ...CARD }); // identical body through the POST path
  check('identical card via POST /vault/items → 201', cPost.status === 201, JSON.stringify(cPost.json).slice(0, 120));
  const cards = (await api('GET', '/vault/items?kind=card')).json ?? [];
  const cCaptureRow = cards.find((row) => row.id === cFulfill.json?.itemId);
  const cPostRow = cards.find((row) => row.id === cPost.json?.id);
  const maskOf = (row) => row && { brand: row.brand, last4: row.last4, expMonth: row.expMonth, expYear: row.expYear, holder: row.holder ?? null };
  check(
    'POST-parity: capture and POST masked rows are identical (brand defaults card, holder NULL)',
    Boolean(cCaptureRow && cPostRow) && JSON.stringify(maskOf(cCaptureRow)) === JSON.stringify(maskOf(cPostRow)),
    JSON.stringify({ capture: maskOf(cCaptureRow), post: maskOf(cPostRow) }),
  );
  check('card number never appears in the masked list', !JSON.stringify(cards).includes('4111'), `${cards.length} card rows scanned`);
  check('capture card audit mask (••1111)', Boolean((await api('GET', '/audit?limit=100')).json?.find?.((row) => row.decision === 'vault_add' && String(row.resultSummary ?? '').startsWith('card ••1111 saved from vault request'))));

  const c2 = seedRun();
  const idReq = await requestEntry(c2.runId, { kind: 'id', title: 'Add your ID', fields: ['idType', 'number'] });
  const idReqId = idReq.json?.requestId;
  await waitForSse('vault.requested', (d) => d.requestId === idReqId);
  const idFulfill = await api('POST', `/vault/requests/${idReqId}/fulfill`, { values: { idType: 'passport', number: 'X1234567' } }); // expires + holder omitted
  check('id fulfill with omitted expires/holder → 200', idFulfill.status === 200 && idFulfill.json?.ok === true, JSON.stringify(idFulfill.json).slice(0, 120));
  const idPost = await api('POST', '/vault/items', { kind: 'id', label: 'E2E id POST', idType: 'passport', number: 'X1234567' });
  check('identical id via POST /vault/items → 201', idPost.status === 201, JSON.stringify(idPost.json).slice(0, 120));
  const ids = (await api('GET', '/vault/items?kind=id')).json ?? [];
  const idCaptureRow = ids.find((row) => row.id === idFulfill.json?.itemId);
  const idPostRow = ids.find((row) => row.id === idPost.json?.id);
  check(
    'id POST-parity: idType equal, expires absent from both masked rows, number never listed',
    Boolean(idCaptureRow && idPostRow) &&
      idCaptureRow?.idType === idPostRow?.idType &&
      !('expires' in (idCaptureRow ?? {})) &&
      !('expires' in (idPostRow ?? {})) &&
      !JSON.stringify(ids).includes('X1234567'),
    JSON.stringify({ capture: idCaptureRow, post: idPostRow }).slice(0, 220),
  );

  // ---------- (d) double-answer race: two fulfills → one 200 one 409, zero partial writes ----------
  console.log('\n# (d) double-answer race');
  const d = seedRun();
  const dReq = await requestEntry(d.runId, { kind: 'note', title: 'Wifi password note', fields: ['text'] });
  const dId = dReq.json?.requestId;
  const dTask = dReq.json?.taskId;
  await waitForSse('vault.requested', (d2) => d2.requestId === dId);
  const notesBefore = sql("SELECT COUNT(*) AS n FROM vault_items WHERE kind = 'note'")[0].n;
  const [r1, r2] = await Promise.all([
    api('POST', `/vault/requests/${dId}/fulfill`, { values: { text: 'fake-note-text-e2e' } }),
    api('POST', `/vault/requests/${dId}/fulfill`, { values: { text: 'fake-note-text-e2e' } }),
  ]);
  const codes = [r1.status, r2.status].sort((x, y) => x - y);
  check('double fulfill → one 200, one 409 (already resolved)', codes[0] === 200 && codes[1] === 409, `statuses ${r1.status}/${r2.status}`);
  const notesAfter = sql("SELECT COUNT(*) AS n FROM vault_items WHERE kind = 'note'")[0].n;
  check('zero partial writes: exactly one note row saved', notesAfter - notesBefore === 1, `${notesBefore} → ${notesAfter}`);
  const dResolved = sseEvents.filter((entry) => entry.event === 'vault.resolved' && entry.data.requestId === dId);
  check('exactly one vault.resolved broadcast for the raced request', dResolved.length === 1 && dResolved[0].data.outcome === 'fulfilled', `${dResolved.length} events`);
  check('wait row fired exactly once (atomic claim)', sql('SELECT status FROM waits WHERE id = ?', dId)[0]?.status === 'fired');
  const dResume = await resumePromptFor(dTask, d.runId, 'note entry for "Wifi password note"');
  check('exactly one resume run for the raced task', Boolean(dResume) && sql('SELECT COUNT(*) AS n FROM runs WHERE task_id = ? AND id != ?', dTask, d.runId)[0].n === 1, dResume?.prompt?.slice(0, 140) ?? 'no resume run');

  // ---------- (e) deny path — verbatim decline resume, zero partial writes ----------
  console.log('\n# (e) deny path');
  const e = seedRun();
  const eReq = await requestEntry(e.runId, { kind: 'login', title: 'Log in to the deny shop', site: 'deny-shop.test', fields: ['username', 'password'] });
  const eId = eReq.json?.requestId;
  const eTask = eReq.json?.taskId;
  await waitForSse('vault.requested', (d) => d.requestId === eId);
  const vaultBefore = sql('SELECT COUNT(*) AS n FROM vault_items')[0].n;
  const deny = await api('POST', `/vault/requests/${eId}/deny`, {});
  check('deny → 200 { ok, taskId }', deny.status === 200 && deny.json?.ok === true && deny.json?.taskId === eTask, JSON.stringify(deny.json));
  const eResolved = await waitForSse('vault.resolved', (d) => d.requestId === eId);
  check('vault.resolved { denied } SSE observed', Boolean(eResolved) && eResolved.data.outcome === 'denied', JSON.stringify(eResolved?.data ?? null));
  const eResume = await resumePromptFor(eTask, e.runId, VAULT_DENIED_RESUME);
  check(
    'deny resume prompt is the verbatim decline wording (no data)',
    Boolean(eResume) && eResume.prompt === VAULT_DENIED_RESUME,
    eResume?.prompt?.slice(0, 140) ?? 'no resume run',
  );
  check('deny leaves zero partial writes (no vault row, no DPAPI ref)', sql('SELECT COUNT(*) AS n FROM vault_items')[0].n === vaultBefore && sql("SELECT COUNT(*) AS n FROM vault_items WHERE site = 'deny-shop.test'")[0].n === 0);
  const denyAgain = await api('POST', `/vault/requests/${eId}/deny`, {});
  const fulfillAgain = await api('POST', `/vault/requests/${eId}/fulfill`, { values: { username: 'x', password: 'y' } });
  check('deny after deny → 409; fulfill after deny → 409', denyAgain.status === 409 && fulfillAgain.status === 409, `${denyAgain.status}/${fulfillAgain.status}`);
  const denyAudit = (await api('GET', '/audit?limit=100')).json?.find?.(
    (row) => row.decision === 'deny' && row.actor === 'owner' && String(row.resultSummary ?? '').includes('vault request denied: Log in to the deny shop'),
  );
  check('deny audit row (actor owner)', Boolean(denyAudit), denyAudit?.resultSummary ?? 'none');

  // ---------- (f) checkout regression: re-run the existing E2E as-is (D-V2) ----------
  console.log('\n# (f) checkout regression — scripts/checkout-hardening-e2e.mjs as-is');
  const real = await ensureRealHost();
  console.log(`# real host for the checkout leg: ${real.info.url} (${real.booted ? 'booted by this script (desktop app not running; stopped again afterwards)' : 'already running — adopted, left untouched'})`);
  const realApi = async (method, urlPath, body) => {
    const response = await fetch(`${real.info.url}${urlPath}`, {
      method,
      // No content-type on bodyless requests — Fastify 400s an empty JSON body.
      headers: { authorization: `Bearer ${real.info.token}`, ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(15000),
    });
    const text = await response.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      /* non-JSON */
    }
    return { status: response.status, json, text };
  };
  // pay_with_saved_card needs a saved card in the real vault (the release route takes the
  // first card row). The real vault currently holds none, so the leg stores the classic
  // obviously-fake test PAN, clearly labelled, and removes it again afterwards — audited
  // vault_add/vault_delete on the real host, never used against anything but the mock.
  const CARD_HOLDER = 'E2E Checkout Regression';
  const existingCard = (await realApi('GET', '/vault/cards')).json?.find?.((row) => row.holder === CARD_HOLDER);
  let testCard = existingCard ?? null;
  if (!testCard) {
    const created = await realApi('POST', '/vault/items', {
      kind: 'card',
      number: '4111111111111111',
      expMonth: '12',
      expYear: '2030',
      cvv: '123',
      holder: CARD_HOLDER,
      label: 'E2E checkout regression — fake test card',
    });
    check('fake test card stored on the real host for the checkout leg', created.status === 201 && Boolean(created.json?.id), JSON.stringify(created.json).slice(0, 120));
    testCard = created.json ?? null;
  } else {
    console.log('# reusing the labelled E2E test card left by a previous run');
  }
  const checkout = spawnSync(process.execPath, [path.join(root, 'scripts', 'checkout-hardening-e2e.mjs')], {
    stdio: 'inherit',
    timeout: 300000,
    env: { ...process.env },
  });
  check('checkout-hardening E2E stays green (payments untouched, AC-5)', checkout.status === 0, `exit ${checkout.status}`);
  if (testCard?.id && !existingCard) {
    const removed = await realApi('DELETE', `/vault/${testCard.id}`);
    const gone = (await realApi('GET', '/vault/cards')).json?.every?.((row) => row.id !== testCard.id);
    check('fake test card removed again (environment restored)', removed.status === 200 && gone === true, `delete ${removed.status}, absent ${gone}`);
  }
} catch (error) {
  console.log(`E2E ERROR: ${String(error?.stack ?? error)}`);
  failures += 1;
} finally {
  globalThis.__sseAbort?.();
  for (const client of openClients.splice(0)) await client.close().catch(() => undefined);
  fixture.close();
  try {
    db.close();
  } catch {
    /* already closed */
  }
  try {
    spawnSync('taskkill', ['/PID', String(hostProc.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
  } catch {
    try {
      hostProc.kill();
    } catch {
      /* already gone */
    }
  }
  if (realHostProc) {
    // Only set when this script booted the real host for leg (f) — restore the environment.
    try {
      spawnSync('taskkill', ['/PID', String(realHostProc.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
    } catch {
      try {
        realHostProc.kill();
      } catch {
        /* already gone */
      }
    }
  }
  await sleep(500);
  try {
    rmSync(tmp, { recursive: true, force: true });
  } catch {
    /* best effort */
  }
}

console.log(`\nVAULT CAPTURE E2E: ${passes} passed, ${failures} failed`);
process.exitCode = failures === 0 ? 0 : 1;
