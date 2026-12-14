// Approval-policy E2E (docs/APPROVAL_POLICY_PLAN.md rev 1): free zones (acting bot's
// own folder + Office), narrowed cards, narrow Always-allow rules, the /rules CRUD API,
// the tailnet device allowlist for /rules, and migration v8 (auto rules cleared once) —
// end-to-end against a REAL host process over real HTTP. No ZCode spawn, no model calls.
//
// Boots an isolated Bot Buddy host (BOTBUDDY_HOME/BOTBUDDY_DOCS redirected to a temp dir,
// tailnet.port moved off 8787 — D-V9: the desktop launch cleanup kills foreign hosts, and
// the real 8787 listener belongs to the desktop app). Drives two clients:
//   - desktop loopback (host.json bearer) — including /internal/hooks/pretooluse probes
//   - a paired tailnet device token (real /devices/pair + /devices/claim over the tailnet
//     listener), so the allowlist itself (PUT /rules 403) is exercised.
//
// Walked:
//   (a) migration v8 — pre-boot DB seeded with one auto + one user rule; after boot the
//       auto rule is gone, the user rule survives, schema_migrations has version 8
//   (b) setup — primary bot exists, workspace <temp docs>/Bots/primary with seeded
//       personality.md and outputs/
//   (c) hook probes — own-folder Edit + Bash delete allow; Desktop rm / outside overwrite /
//       Gmail send / outside office destroy ask; vault read_entry, inside-office destroy
//       and WaitForMcpServers allow
//   (d) narrow Always allow — Gmail send to a@x.com writes a tool+recipient rule; repeat
//       to a@x.com allows without a card; send to b@x.com still asks and is denied
//   (e) /rules CRUD — POST/GET/DELETE round trip, invalid bodies 400/404 with zero
//       partial writes, DELETE unknown 404, audits rule added/deleted
//   (f) tailnet device — GET/POST/DELETE /rules admitted with phone:<device-id> audits;
//       PUT /rules stays 403
//
// All fixtures are local; the temp tree is removed in finally. Never touches the real
// Documents\Bot Buddy or the running desktop host.
import { spawn, spawnSync, execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { DatabaseSync } from 'node:sqlite';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const hostDir = path.join(root, 'apps', 'host');

let failures = 0;
let passes = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` — ${detail}` : ''}`);
  if (ok) passes += 1;
  else failures += 1;
};
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const eq = (a, b) => JSON.stringify(a) === JSON.stringify(b);

async function freePort(host = '127.0.0.1') {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.listen(0, host, () => {
      const port = server.address().port;
      server.close(() => resolve(port));
    });
    server.on('error', reject);
  });
}

/** The laptop's Tailscale IPv4 (100.64/10), same detection the host uses. */
function tailnetIpv4() {
  const cgnat = /\b100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.(\d{1,3})\.(\d{1,3})\b/;
  for (const cli of ['tailscale', 'C:\\Program Files\\Tailscale\\tailscale.exe']) {
    try {
      const out = execFileSync(cli, ['ip', '-4'], { windowsHide: true, timeout: 4000, encoding: 'utf8' });
      const ip = out.split(/\r?\n/).map((line) => line.trim()).find((line) => cgnat.test(line));
      if (ip) return ip;
    } catch {
      /* CLI missing — try the next candidate */
    }
  }
  try {
    const out = execFileSync('ipconfig', [], { windowsHide: true, timeout: 4000, encoding: 'utf8' });
    return out.match(cgnat)?.[0] ?? null;
  } catch {
    return null;
  }
}

// ---- isolated environment (D-V9: never the real home; tailnet port moved off 8787) ----
const tmp = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-approval-policy-e2e-'));
const home = path.join(tmp, 'home');
const docs = path.join(tmp, 'docs');
const botsRoot = path.join(docs, 'Bots');
const officeRoot = path.join(docs, 'Office');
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
  botsRoot,
  officeRoot,
  path.join(docs, 'Artifacts'),
  path.join(docs, 'Uploads'),
]) {
  mkdirSync(dir, { recursive: true });
}
const dbFile = path.join(home, 'botbuddy.sqlite');
const tailnetIp = tailnetIpv4();
// Reserve the tailnet port ON the tailnet interface so the host's bind is guaranteed free.
const tailnetPort = tailnetIp ? await freePort(tailnetIp) : await freePort();
const outsideExisting = path.join(os.homedir(), `.botbuddy-e2e-outside-${process.pid}-${Date.now()}.txt`);

// ---- migration v8 pre-seed: build the real v7+ schema, reset the v8 marker, seed rules ----
// The one-off Store open gives us the exact upgrade-path schema (v1..v7 columns in place);
// resetting schema_migrations 8 makes the HOST boot run the real v8 migration ladder step.
{
  const storeUrl = pathToFileURL(path.join(hostDir, 'src', 'store.ts')).href;
  const bootstrapCode = `const { Store } = await import(${JSON.stringify(storeUrl)}); const s = new Store(); s.close();`;
  const bootstrap = spawnSync(process.execPath, ['--import', 'tsx', '--input-type=module', '-e', bootstrapCode], {
    cwd: hostDir,
    env: { ...process.env, BOTBUDDY_HOME: home, BOTBUDDY_DOCS: docs },
    windowsHide: true,
    encoding: 'utf8',
  });
  if (bootstrap.status !== 0) {
    console.log(`FAIL migration seed bootstrap failed (exit ${bootstrap.status})`);
    console.log(String(bootstrap.stderr ?? '').slice(-2000));
    process.exit(1);
  }
  const raw = new DatabaseSync(dbFile);
  const now = new Date().toISOString();
  raw.exec('PRAGMA busy_timeout=5000;');
  raw.prepare('INSERT OR REPLACE INTO settings (key, value_json, updated_at) VALUES (?, ?, ?)').run(
    'tailnet.port',
    JSON.stringify(tailnetPort),
    now,
  );
  raw.prepare('DELETE FROM schema_migrations WHERE version = 8').run();
  raw
    .prepare(
      'INSERT INTO rules (id, scope, bot_id, task_id, effect, match_json, label, source, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
    )
    .run(
      'rule_e2e_auto',
      'bot',
      'bot_legacy',
      null,
      'allow',
      JSON.stringify({ tool: 'Bash' }),
      'Always allow Bash',
      'auto',
      '2026-11-29T00:00:00.000Z',
      null,
    );
  raw
    .prepare(
      'INSERT INTO rules (id, scope, bot_id, task_id, effect, match_json, label, source, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
    )
    .run(
      'rule_e2e_user',
      'global',
      null,
      null,
      'ask',
      JSON.stringify({ tool: 'E2E_NoSuchTool' }),
      'Seeded user rule',
      'user',
      now,
      null,
    );
  raw.close();
}
// Snapshot the seeded v7 state BEFORE the host boots — the check runs later, and boot
// itself is what applies migration v8.
let preBootV8Pending = false;
let preBootRules = [];
{
  const raw = new DatabaseSync(dbFile);
  preBootV8Pending = !raw.prepare('SELECT version FROM schema_migrations WHERE version = 8').get();
  preBootRules = raw.prepare('SELECT id, source FROM rules ORDER BY id').all();
  raw.close();
}
console.log(`# isolated host home: ${home}`);
console.log(`# isolated docs home: ${docs}`);
console.log(`# tailnet: ${tailnetIp ?? 'NOT DETECTED'} :${tailnetPort} (desktop app owns 8787 — D-V9)`);

// ---- boot the real host (desktop spawn pattern: node --import tsx src/index.ts) ----
const hostErr = path.join(tmp, 'host-stderr.log');
const hostProc = spawn(process.execPath, ['--import', 'tsx', path.join(hostDir, 'src', 'index.ts')], {
  cwd: hostDir,
  env: { ...process.env, BOTBUDDY_HOME: home, BOTBUDDY_DOCS: docs },
  windowsHide: true,
  stdio: ['ignore', 'ignore', 'pipe'],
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
  try {
    console.log(readFileSync(hostErr, 'utf8').slice(-2000));
  } catch {
    /* no stderr */
  }
  try {
    rmSync(tmp, { recursive: true, force: true });
  } catch {
    /* best effort */
  }
  process.exit(1);
}
const HOST = info.url;
const AUTH = { authorization: `Bearer ${info.token}`, 'content-type': 'application/json' };
console.log(`# host up: ${HOST} (loopback bearer)`);

const api = async (method, urlPath, body, extraHeaders = {}) => {
  // No content-type on bodyless requests — Fastify 400s an empty JSON body (the
  // 2026-11-27 vault-remove bug; same discipline as vault-capture-e2e.mjs).
  const response = await fetch(`${HOST}${urlPath}`, {
    method,
    headers: {
      authorization: AUTH.authorization,
      ...(body === undefined ? {} : { 'content-type': 'application/json' }),
      ...extraHeaders,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(20000),
  });
  const buffer = Buffer.from(await response.arrayBuffer());
  let json = null;
  try {
    json = JSON.parse(buffer.toString('utf8'));
  } catch {
    /* non-JSON */
  }
  return { status: response.status, json, buffer };
};

const db = new DatabaseSync(dbFile);
db.exec('PRAGMA busy_timeout=5000;');
const sql = (query, ...params) => db.prepare(query).all(...params);

/**
 * Drive /internal/hooks/pretooluse. When a probe is expected to ASK the handler blocks
 * until the card is decided (up to 80 s), so poll GET /approvals?status=pending in
 * parallel and decide immediately with { decision, scope }. If an allow-probe unexpectedly
 * creates a card we still decide it (deny) so the request unblocks and the mismatch is
 * reported instead of hanging the test.
 */
async function hookProbe(body, opts = {}) {
  const { decide = 'deny', scope = 'once', toolName = body?.input?.tool_name } = opts;
  const before = await api('GET', '/approvals');
  const beforeIds = new Set((before.json ?? []).map((row) => row.id));
  let settled = false;
  let response = null;
  let fetchError = null;
  const responsePromise = api('POST', '/internal/hooks/pretooluse', body)
    .then((res) => {
      response = res;
      settled = true;
      return res;
    })
    .catch((error) => {
      fetchError = error;
      settled = true;
      return null;
    });
  let approval = null;
  let decideResponse = null;
  const deadline = Date.now() + 15000;
  while (!settled && Date.now() < deadline) {
    await sleep(50);
    if (settled) break;
    const pending = await api('GET', '/approvals?status=pending');
    const fresh = (pending.json ?? []).find((row) => !beforeIds.has(row.id) && row.tool_name === toolName);
    if (fresh) {
      approval = fresh;
      decideResponse = await api('POST', `/approvals/${approval.id}/decide`, { decision: decide, scope });
      break;
    }
  }
  const res = await responsePromise;
  if (fetchError) throw fetchError;
  return { response: res, approval, decideResponse };
}

const auditRows = async (limit = 400) => (await api('GET', `/audit?limit=${limit}`)).json ?? [];

try {
  // ---------- (a) migration v8 — the seeded auto rule is cleared at boot ----------
  console.log('\n# (a) migration v8 — auto rules cleared once, user rules survive');
  {
    const preAuto = preBootRules.find((row) => row.id === 'rule_e2e_auto' && row.source === 'auto');
    const preUser = preBootRules.find((row) => row.id === 'rule_e2e_user' && row.source === 'user');
    check(
      'pre-boot DB: v8 marker pending with one auto rule + one user rule seeded',
      preBootV8Pending && Boolean(preAuto) && Boolean(preUser),
      JSON.stringify(preBootRules),
    );
  }
  const v8Row = sql('SELECT version FROM schema_migrations WHERE version = 8')[0];
  check('after host boot: schema_migrations has version 8', v8Row?.version === 8, JSON.stringify(v8Row ?? null));
  const dbRulesAfterBoot = sql('SELECT id, source FROM rules ORDER BY id');
  check(
    'after host boot: only the user rule survives in the DB (auto rule deleted)',
    dbRulesAfterBoot.length === 1 &&
      dbRulesAfterBoot[0]?.id === 'rule_e2e_user' &&
      dbRulesAfterBoot[0]?.source === 'user' &&
      !dbRulesAfterBoot.some((row) => row.id === 'rule_e2e_auto' || row.source === 'auto'),
    JSON.stringify(dbRulesAfterBoot),
  );
  const initialRules = await api('GET', '/rules');
  const initialRuleList = Array.isArray(initialRules.json) ? initialRules.json : [];
  check(
    'GET /rules: surviving user rule is listed and the auto "Always allow Bash" rule is gone',
    initialRules.status === 200 &&
      initialRuleList.some((rule) => rule.id === 'rule_e2e_user' && rule.source === 'user') &&
      !initialRuleList.some((rule) => rule.id === 'rule_e2e_auto' || rule.source === 'auto' || rule.label === 'Always allow Bash'),
    JSON.stringify(initialRuleList.map((rule) => ({ id: rule.id, label: rule.label, source: rule.source }))),
  );

  // ---------- (b) setup — primary bot + seeded workspace ----------
  console.log('\n# (b) setup — primary bot and its free-zone workspace');
  const inventory = await api('GET', '/bots');
  const bots = Array.isArray(inventory.json) ? inventory.json : [];
  const primary = bots.find((bot) => bot.slug === 'primary');
  const workspace = path.join(botsRoot, 'primary');
  check(
    'GET /bots returns the primary bot with workspace <temp docs>/Bots/primary',
    inventory.status === 200 &&
      Boolean(primary?.id) &&
      String(primary?.workspace_path ?? '').toLowerCase() === workspace.toLowerCase(),
    JSON.stringify({ status: inventory.status, id: primary?.id, workspace: primary?.workspace_path }),
  );
  // The primary bot scaffold has no personality.md by design — seed one plus a shell target.
  const personalityFile = path.join(workspace, 'personality.md');
  const notesFile = path.join(workspace, 'notes.txt');
  writeFileSync(personalityFile, '# Buddy — E2E fixture personality\n\nFocused and careful.\n', 'utf8');
  writeFileSync(notesFile, 'delete me inside the free zone\n', 'utf8');
  mkdirSync(path.join(workspace, 'outputs'), { recursive: true });
  check(
    'workspace has seeded personality.md, notes.txt and outputs/ dir',
    existsSync(personalityFile) &&
      existsSync(notesFile) &&
      existsSync(path.join(workspace, 'outputs')) &&
      existsSync(path.join(workspace, 'AGENTS.md')),
    workspace,
  );

  // ---------- (c) hook probes — free zones vs cards ----------
  console.log('\n# (c) hook probes via POST /internal/hooks/pretooluse');

  // (c1) Edit existing personality.md inside the acting bot's own folder -> allow.
  const editOwn = await hookProbe({
    input: {
      tool_name: 'Edit',
      tool_input: { file_path: personalityFile, old_string: 'Focused', new_string: 'Calm' },
      cwd: workspace,
    },
  });
  check(
    'Edit existing <workspace>/personality.md inside own folder → allow (write in bot folder, no card)',
    editOwn.response.status === 200 &&
      editOwn.response.json?.decision === 'allow' &&
      editOwn.response.json?.actionClass === 'A2' &&
      String(editOwn.response.json?.reason ?? '').includes('write in bot folder') &&
      !editOwn.approval &&
      !editOwn.response.json?.approvalId,
    JSON.stringify(editOwn.response.json),
  );

  // (c2) Bash rm notes.txt with cwd inside the bot workspace -> allow.
  const rmInside = await hookProbe({
    input: { tool_name: 'Bash', tool_input: { command: 'rm notes.txt' }, cwd: workspace },
  });
  check(
    'Bash "rm notes.txt" with cwd inside own workspace → allow (shell in free zone, no card)',
    rmInside.response.status === 200 &&
      rmInside.response.json?.decision === 'allow' &&
      rmInside.response.json?.actionClass === 'A2' &&
      String(rmInside.response.json?.reason ?? '').includes('shell in free zone') &&
      !rmInside.approval &&
      !rmInside.response.json?.approvalId,
    JSON.stringify(rmInside.response.json),
  );

  // (c3) Bash rm of an absolute Desktop-like path outside any free zone -> ask (A4), deny.
  const rmOutside = await hookProbe(
    {
      input: {
        tool_name: 'Bash',
        tool_input: { command: 'rm C:\\Users\\owner\\Desktop\\notes.txt' },
        cwd: workspace,
      },
    },
    { decide: 'deny' },
  );
  check(
    'Bash "rm C:\\Users\\owner\\Desktop\\notes.txt" outside free zones → ask (A4 card), denied',
    rmOutside.response.status === 200 &&
      Boolean(rmOutside.approval) &&
      rmOutside.approval?.action_class === 'A4' &&
      rmOutside.decideResponse?.status === 200 &&
      rmOutside.decideResponse.json?.status === 'denied' &&
      rmOutside.response.json?.decision === 'deny' &&
      String(rmOutside.response.json?.reason ?? '').includes('owner denied'),
    JSON.stringify({
      approvalClass: rmOutside.approval?.action_class,
      hook: rmOutside.response.json,
    }),
  );

  // (c4) Write overwriting an existing file outside the free zones -> ask (A4), deny.
  writeFileSync(outsideExisting, 'existing outside file — must ask before overwrite\n', 'utf8');
  const overwriteOutside = await hookProbe(
    {
      input: {
        tool_name: 'Write',
        tool_input: { file_path: outsideExisting, content: 'overwritten?' },
        cwd: workspace,
      },
    },
    { decide: 'deny' },
  );
  check(
    'Write overwriting an existing file outside free zones → ask (A4 overwrite card), denied',
    overwriteOutside.response.status === 200 &&
      Boolean(overwriteOutside.approval) &&
      overwriteOutside.approval?.action_class === 'A4' &&
      String(overwriteOutside.approval?.risk_summary ?? '').includes('overwrite existing file') &&
      overwriteOutside.decideResponse?.json?.status === 'denied' &&
      overwriteOutside.response.json?.decision === 'deny',
    JSON.stringify({
      approvalClass: overwriteOutside.approval?.action_class,
      risk: overwriteOutside.approval?.risk_summary,
      hook: overwriteOutside.response.json,
    }),
  );

  // (c5) Gmail send -> ask (A3), deny.
  const gmailAsk = await hookProbe(
    {
      input: {
        tool_name: 'mcp__botbuddy-gmail__send',
        tool_input: { to: 'a@x.com', subject: 'E2E probe', body: 'hello' },
        cwd: workspace,
      },
    },
    { decide: 'deny' },
  );
  check(
    'Gmail send (mcp__botbuddy-gmail__send to a@x.com) → ask (A3 card), denied',
    gmailAsk.response.status === 200 &&
      Boolean(gmailAsk.approval) &&
      gmailAsk.approval?.action_class === 'A3' &&
      String(gmailAsk.approval?.risk_summary ?? '').includes('send email') &&
      gmailAsk.decideResponse?.json?.status === 'denied' &&
      gmailAsk.response.json?.decision === 'deny',
    JSON.stringify({ approvalClass: gmailAsk.approval?.action_class, hook: gmailAsk.response.json }),
  );

  // (c6) Vault read_entry -> allow (A0, free), no card.
  const vaultRead = await hookProbe({
    input: {
      tool_name: 'mcp__botbuddy-vault__read_entry',
      tool_input: { kind: 'note', label: 'E2E note' },
      cwd: workspace,
    },
  });
  check(
    'Vault read_entry → allow (A0 vault read, no card)',
    vaultRead.response.status === 200 &&
      vaultRead.response.json?.decision === 'allow' &&
      vaultRead.response.json?.actionClass === 'A0' &&
      String(vaultRead.response.json?.reason ?? '').includes('vault secret read') &&
      !vaultRead.approval &&
      !vaultRead.response.json?.approvalId,
    JSON.stringify(vaultRead.response.json),
  );

  // (c7) Office destructive command inside Office -> allow (A2 free zone), no card.
  const officeInside = await hookProbe({
    input: {
      tool_name: 'mcp__wordcraft__command_run',
      tool_input: { path: path.join(officeRoot, 'report.docx'), command: 'delete' },
      cwd: workspace,
    },
  });
  check(
    'Office destructive command targeting Documents\\Bot Buddy\\Office → allow (A2 free zone, no card)',
    officeInside.response.status === 200 &&
      officeInside.response.json?.decision === 'allow' &&
      officeInside.response.json?.actionClass === 'A2' &&
      String(officeInside.response.json?.reason ?? '').includes('office write in free zone') &&
      !officeInside.approval &&
      !officeInside.response.json?.approvalId,
    JSON.stringify(officeInside.response.json),
  );

  // (c8) Office destructive command outside Office -> ask (A4), deny.
  const officeOutside = await hookProbe(
    {
      input: {
        tool_name: 'mcp__wordcraft__command_run',
        tool_input: { path: 'C:\\Users\\owner\\Desktop\\report.docx', command: 'delete' },
        cwd: workspace,
      },
    },
    { decide: 'deny' },
  );
  check(
    'Office destructive command targeting a Desktop path outside Office → ask (A4 card), denied',
    officeOutside.response.status === 200 &&
      Boolean(officeOutside.approval) &&
      officeOutside.approval?.action_class === 'A4' &&
      String(officeOutside.approval?.risk_summary ?? '').includes('destructive office operation') &&
      officeOutside.decideResponse?.json?.status === 'denied' &&
      officeOutside.response.json?.decision === 'deny',
    JSON.stringify({ approvalClass: officeOutside.approval?.action_class, hook: officeOutside.response.json }),
  );

  // (c9) Harness bookkeeping WaitForMcpServers -> allow (A0), no card.
  const waitForMcp = await hookProbe({
    input: { tool_name: 'WaitForMcpServers', tool_input: {}, cwd: workspace },
  });
  check(
    'Harness WaitForMcpServers → allow (A0 bookkeeping, no card)',
    waitForMcp.response.status === 200 &&
      waitForMcp.response.json?.decision === 'allow' &&
      waitForMcp.response.json?.actionClass === 'A0' &&
      String(waitForMcp.response.json?.reason ?? '').includes('harness bookkeeping') &&
      !waitForMcp.approval &&
      !waitForMcp.response.json?.approvalId,
    JSON.stringify(waitForMcp.response.json),
  );

  // ---------- (d) narrow Always allow round trip ----------
  console.log('\n# (d) narrow Always allow — target-scoped auto rule');
  // Always-allow rules are bot-scoped from the approval's run; seed a completed chat run
  // for the primary bot so botIdForApproval resolves to the real primary bot id.
  const seedRunId = 'run_e2e_always_allow';
  db.prepare(
    'INSERT INTO runs (id, session_id, bot_id, mode, status, started_at) VALUES (?, ?, ?, ?, ?, ?)',
  ).run(seedRunId, 'sess_e2e_rules', primary.id, 'auto', 'completed', new Date().toISOString());

  const alwaysSeed = await hookProbe(
    {
      runId: seedRunId,
      input: {
        tool_name: 'mcp__botbuddy-gmail__send',
        tool_input: { to: 'a@x.com', subject: 'Always allow seed' },
        cwd: workspace,
      },
    },
    { decide: 'allow', scope: 'always' },
  );
  const autoRule = ((await api('GET', '/rules')).json ?? []).find(
    (rule) =>
      rule.source === 'auto' &&
      rule.match?.tool === 'mcp__botbuddy-gmail__send' &&
      rule.match?.recipient === 'a@x.com',
  );
  check(
    'Always allow on Gmail send to a@x.com writes a narrow rule (tool + recipient, bot-scoped)',
    alwaysSeed.response.json?.decision === 'allow' &&
      Boolean(alwaysSeed.approval) &&
      Boolean(autoRule) &&
      autoRule.scope === 'bot' &&
      autoRule.botId === primary.id &&
      autoRule.effect === 'allow' &&
      eq(Object.keys(autoRule.match ?? {}).sort(), ['recipient', 'tool']) &&
      String(autoRule.label ?? '').includes('a@x.com'),
    JSON.stringify({ rule: autoRule ?? null, hook: alwaysSeed.response.json }),
  );

  const sameTarget = await hookProbe({
    runId: seedRunId,
    input: {
      tool_name: 'mcp__botbuddy-gmail__send',
      tool_input: { to: 'a@x.com', subject: 'Same target follow-up' },
      cwd: workspace,
    },
  });
  check(
    'subsequent Gmail send to a@x.com → allow without a card (allow rule)',
    sameTarget.response.status === 200 &&
      sameTarget.response.json?.decision === 'allow' &&
      String(sameTarget.response.json?.reason ?? '').includes('allow rule') &&
      !sameTarget.approval &&
      !sameTarget.response.json?.approvalId,
    JSON.stringify(sameTarget.response.json),
  );

  const otherTarget = await hookProbe(
    {
      runId: seedRunId,
      input: {
        tool_name: 'mcp__botbuddy-gmail__send',
        tool_input: { to: 'b@x.com', subject: 'Other target' },
        cwd: workspace,
      },
    },
    { decide: 'deny' },
  );
  check(
    'Gmail send to b@x.com → still asks (narrow rule), denied',
    otherTarget.response.status === 200 &&
      Boolean(otherTarget.approval) &&
      otherTarget.approval?.action_class === 'A3' &&
      otherTarget.decideResponse?.json?.status === 'denied' &&
      otherTarget.response.json?.decision === 'deny',
    JSON.stringify({ approvalClass: otherTarget.approval?.action_class, hook: otherTarget.response.json }),
  );

  // ---------- (e) /rules CRUD ----------
  console.log('\n# (e) /rules CRUD — validation, persistence, audits');
  const createRule = await api('POST', '/rules', {
    scope: 'bot',
    botId: primary.id,
    effect: 'allow',
    match: { tool: 'Bash', commandPattern: '^echo hi$' },
    label: 'Allow echo hi',
  });
  const createdRule = createRule.json;
  check(
    'POST /rules bot-scoped allow rule → 200 with parsed match, botName and source user',
    createRule.status === 200 &&
      Boolean(createdRule?.id) &&
      createdRule.scope === 'bot' &&
      createdRule.botId === primary.id &&
      createdRule.botName === primary.name &&
      createdRule.effect === 'allow' &&
      eq(createdRule.match, { tool: 'Bash', commandPattern: '^echo hi$' }) &&
      createdRule.label === 'Allow echo hi' &&
      createdRule.source === 'user',
    JSON.stringify(createdRule),
  );
  const listed = await api('GET', '/rules');
  const listedRule = (listed.json ?? []).find((rule) => rule.id === createdRule?.id);
  check(
    'GET /rules lists the new rule with its parsed match + botName',
    listed.status === 200 &&
      Boolean(listedRule) &&
      eq(listedRule?.match, { tool: 'Bash', commandPattern: '^echo hi$' }) &&
      listedRule?.botName === primary.name,
    JSON.stringify(listedRule ?? null),
  );

  const beforeInvalidCount = ((await api('GET', '/rules')).json ?? []).length;
  const badScope = await api('POST', '/rules', { scope: 'task', effect: 'allow', match: { tool: 'Bash' } });
  check('POST /rules with scope "task" → 400', badScope.status === 400, JSON.stringify(badScope.json));
  const unknownBot = await api('POST', '/rules', {
    scope: 'bot',
    botId: 'bot_missing',
    effect: 'allow',
    match: { tool: 'Bash' },
  });
  check('POST /rules with an unknown botId → 404', unknownBot.status === 404, JSON.stringify(unknownBot.json));
  const emptyMatch = await api('POST', '/rules', { scope: 'global', effect: 'allow', match: {} });
  check('POST /rules with an empty match → 400', emptyMatch.status === 400, JSON.stringify(emptyMatch.json));
  const badRegex = await api('POST', '/rules', {
    scope: 'global',
    effect: 'allow',
    match: { commandPattern: '(' },
  });
  check(
    'POST /rules with an invalid commandPattern regex → 400 invalid commandPattern',
    badRegex.status === 400 && String(badRegex.json?.error ?? '').includes('invalid commandPattern'),
    JSON.stringify(badRegex.json),
  );
  const afterInvalid = await api('GET', '/rules');
  check(
    'rejected rule posts wrote nothing (zero partial writes)',
    ((afterInvalid.json ?? []).length === beforeInvalidCount),
    `${beforeInvalidCount} -> ${(afterInvalid.json ?? []).length}`,
  );

  const delRule = await api('DELETE', `/rules/${createdRule?.id}`);
  check(
    'DELETE /rules/:id → 200 { ok: true } and the rule disappears from GET /rules',
    delRule.status === 200 &&
      delRule.json?.ok === true &&
      !(((await api('GET', '/rules')).json ?? []).some((rule) => rule.id === createdRule?.id)),
    JSON.stringify(delRule.json),
  );
  const delMissing = await api('DELETE', '/rules/rule_missing');
  check('DELETE /rules/:id for an unknown id → 404', delMissing.status === 404, JSON.stringify(delMissing.json));

  const audits = await auditRows();
  const addedAudit = audits.find((row) => row.resultSummary === 'rule added: Allow echo hi');
  const deletedAudit = audits.find((row) => row.resultSummary === 'rule deleted: Allow echo hi');
  check(
    'audit log records "rule added: Allow echo hi" and "rule deleted: Allow echo hi" as owner',
    addedAudit?.actor === 'owner' && deletedAudit?.actor === 'owner',
    JSON.stringify({ added: addedAudit?.actor ?? null, deleted: deletedAudit?.actor ?? null }),
  );

  // ---------- (f) tailnet device /rules ----------
  console.log('\n# (f) tailnet device token — /rules admitted, phone:<device-id> audits, PUT 403');
  const pair = await api('POST', '/devices/pair', { name: 'E2E Phone' });
  check(
    'POST /devices/pair mints a tailnet offer (host/port/code)',
    pair.status === 200 && Boolean(pair.json?.code) && Boolean(pair.json?.host) && Number(pair.json?.port) === tailnetPort,
    JSON.stringify({ host: pair.json?.host, port: pair.json?.port }),
  );
  const TNET = `http://${pair.json?.host}:${pair.json?.port}`;
  const claimRes = await fetch(`${TNET}/devices/claim`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ code: pair.json?.code, name: 'E2E Phone' }),
    signal: AbortSignal.timeout(15000),
  });
  const claim = { status: claimRes.status, json: await claimRes.json().catch(() => null) };
  const deviceToken = claim.json?.token;
  const deviceId = claim.json?.deviceId;
  check(
    'device claims the code over the tailnet listener (deviceId + token)',
    claim.status === 200 && Boolean(deviceToken) && Boolean(deviceId),
    JSON.stringify({ status: claim.status, deviceId }),
  );

  const device = async (method, urlPath, body) => {
    const response = await fetch(`${TNET}${urlPath}`, {
      method,
      headers: {
        authorization: `Bearer ${deviceToken}`,
        ...(body === undefined ? {} : { 'content-type': 'application/json' }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(20000),
    });
    const buffer = Buffer.from(await response.arrayBuffer());
    let json = null;
    try {
      json = JSON.parse(buffer.toString('utf8'));
    } catch {
      /* non-JSON */
    }
    return { status: response.status, json, buffer };
  };

  const deviceGet = await device('GET', '/rules');
  check('device GET /rules → 200 array', deviceGet.status === 200 && Array.isArray(deviceGet.json), `status ${deviceGet.status}`);

  const devicePost = await device('POST', '/rules', {
    scope: 'global',
    effect: 'ask',
    match: { tool: 'Write' },
    label: 'E2E phone rule',
  });
  const phoneRule = devicePost.json;
  check(
    'device POST /rules → 200 (global ask-first rule, source user)',
    devicePost.status === 200 &&
      Boolean(phoneRule?.id) &&
      phoneRule.scope === 'global' &&
      phoneRule.effect === 'ask' &&
      eq(phoneRule.match, { tool: 'Write' }) &&
      phoneRule.label === 'E2E phone rule' &&
      phoneRule.source === 'user',
    JSON.stringify(phoneRule),
  );
  const phoneAddAudit = (await auditRows()).find(
    (row) => row.actor === `phone:${deviceId}` && row.resultSummary === 'rule added: E2E phone rule',
  );
  check(
    'device rule add audited with actor phone:<device-id>',
    Boolean(phoneAddAudit),
    phoneAddAudit?.actor ?? 'none',
  );

  const deviceDelete = await device('DELETE', `/rules/${phoneRule?.id}`);
  check(
    'device DELETE /rules/:id → 200 { ok: true }',
    deviceDelete.status === 200 && deviceDelete.json?.ok === true,
    JSON.stringify(deviceDelete.json),
  );
  const phoneDeleteAudit = (await auditRows()).find(
    (row) => row.actor === `phone:${deviceId}` && row.resultSummary === 'rule deleted: E2E phone rule',
  );
  check(
    'device rule delete audited with actor phone:<device-id>',
    Boolean(phoneDeleteAudit),
    phoneDeleteAudit?.actor ?? 'none',
  );
  const devicePut = await device('PUT', '/rules', { scope: 'global', effect: 'allow', match: { tool: 'Bash' } });
  check('device PUT /rules → 403 (not admitted by the tailnet allowlist)', devicePut.status === 403, `status ${devicePut.status}`);
  const deviceAfterDelete = await device('GET', '/rules');
  check(
    'device GET /rules after delete no longer shows the phone rule',
    deviceAfterDelete.status === 200 &&
      !(deviceAfterDelete.json ?? []).some((rule) => rule.id === phoneRule?.id),
    `status ${deviceAfterDelete.status}`,
  );
} catch (error) {
  console.log(`E2E ERROR: ${String(error?.stack ?? error)}`);
  failures += 1;
} finally {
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
  await sleep(500);
  try {
    rmSync(outsideExisting, { force: true });
  } catch {
    /* best effort */
  }
  try {
    rmSync(tmp, { recursive: true, force: true });
  } catch {
    /* best effort */
  }
}

console.log(`\nAPPROVAL POLICY E2E: ${passes} passed, ${failures} failed`);
console.log(`EXIT CODE ${failures === 0 ? 0 : 1}`);
process.exitCode = failures === 0 ? 0 : 1;
