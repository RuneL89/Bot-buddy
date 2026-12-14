// Multi-bot E2E (docs/MULTI_BOT_PLAN.md §4): bot inventory, specialist CRUD with a
// disk-backed persona/purpose, workspace file upload/browse/download/delete, the tailnet
// device allowlist for bot routes, routine bot assignment, and total deletion — end-to-end
// against a REAL host process over real HTTP. No ZCode spawn, no model calls.
//
// Boots an isolated Bot Buddy host (BOTBUDDY_HOME/BOTBUDDY_DOCS redirected to a temp dir,
// tailnet.port moved off 8787 — D-V9: the desktop launch cleanup kills foreign hosts, and
// the real 8787 listener belongs to the desktop app). Drives two clients:
//   - desktop loopback (host.json bearer)
//   - a paired tailnet device token (real /devices/pair + /devices/claim over the tailnet
//     listener), so the allowlist itself (open-folder 403, /internal/* 404) is exercised.
//
// Walked:
//   (a) GET /bots — primary pinned first, isPrimary, enriched summary shape
//   (b) POST /bots — 400 without a model; 201 with model + docs + disabledTools; disk scaffolding
//   (c) GET /bots/:id — live disk read (D-MB-4: edit personality.md on disk, GET reflects it)
//   (d) PUT /bots/:id — writes purpose.md to disk; primary refuses .md edits (400)
//   (e) /bots/:id/files* — multipart upload, listing, byte-exact download, traversal blocked
//   (f) tailnet device — open-folder 403, phone POST /bots forces botsRoot, phone:<id> audit,
//       /internal/* hard-404
//   (g) routines — POST/PATCH botId assignment; GET /routines unfiltered vs ?botId=
//   (h) DELETE /bots/:id — primary 400; specialist 200 + DB rows gone + folder wiped (D-MB-9)
//
// All fixtures are local; the temp tree is removed in finally. Never touches the real
// Documents\Bot Buddy or the running desktop host.
import { spawn, spawnSync, execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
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
const tmp = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-multibot-e2e-'));
const home = path.join(tmp, 'home');
const docs = path.join(tmp, 'docs');
const botsRoot = path.join(docs, 'Bots');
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
  path.join(docs, 'Office'),
  path.join(docs, 'Artifacts'),
  path.join(docs, 'Uploads'),
]) {
  mkdirSync(dir, { recursive: true });
}
const dbFile = path.join(home, 'botbuddy.sqlite');
const tailnetIp = tailnetIpv4();
// Reserve the tailnet port ON the tailnet interface so the host's bind is guaranteed free.
const tailnetPort = tailnetIp ? await freePort(tailnetIp) : await freePort();
{
  const db = new DatabaseSync(dbFile);
  db.exec('CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value_json TEXT NOT NULL, updated_at TEXT NOT NULL)');
  const now = new Date().toISOString();
  db.prepare('INSERT OR REPLACE INTO settings (key, value_json, updated_at) VALUES (?, ?, ?)').run(
    'tailnet.port',
    JSON.stringify(tailnetPort),
    now,
  );
  db.close();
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
  console.log(readFileSync(hostErr, 'utf8').slice(-2000));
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
    headers: { authorization: AUTH.authorization, ...(body === undefined ? {} : { 'content-type': 'application/json' }), ...extraHeaders },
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
const sql = (query, ...params) => db.prepare(query).all(...params);

try {
  // ---------- (a) bot inventory — primary pinned first ----------
  console.log('\n# (a) GET /bots — primary Bot Buddy pinned first');
  const inventory = await api('GET', '/bots');
  const bots = Array.isArray(inventory.json) ? inventory.json : [];
  const primary = bots[0];
  check('GET /bots returns the inventory array', inventory.status === 200 && bots.length >= 1, `${bots.length} bots`);
  check(
    'primary bot is first: slug primary, isPrimary true, is_primary 1',
    primary?.slug === 'primary' && primary?.isPrimary === true && primary?.is_primary === 1,
    JSON.stringify({ slug: primary?.slug, isPrimary: primary?.isPrimary, is_primary: primary?.is_primary }),
  );
  check(
    'primary summary carries the enriched shape (tagline, lastChat, status, pendingCount, hasAvatar)',
    typeof primary?.tagline === 'string' &&
      primary.tagline.length > 0 &&
      'lastChat' in (primary ?? {}) &&
      primary?.status === 'idle' &&
      primary?.pendingCount === 0 &&
      primary?.hasAvatar === false,
    JSON.stringify({ tagline: primary?.tagline, status: primary?.status, pendingCount: primary?.pendingCount }),
  );

  // ---------- (b) POST /bots — validation, creation, disk scaffolding ----------
  console.log('\n# (b) POST /bots — explicit model required, specialist scaffolding on disk');
  const noModel = await api('POST', '/bots', { name: 'E2E No Model' });
  check('POST /bots without a model → 400', noModel.status === 400 && String(noModel.json?.error ?? '').includes('model'), JSON.stringify(noModel.json));

  const PERSONALITY = '# E2E Specialist — Personality\n\nPatient, precise, checks sources twice.\n';
  const PURPOSE = '# E2E Specialist — Purpose\n\nOwn the E2E fixture reviews end to end.\n';
  const created = await api('POST', '/bots', {
    name: 'E2E Specialist Bot',
    tagline: 'Fixture reviewer',
    model: 'deepseek/deepseek-flash',
    personalityMd: PERSONALITY,
    purposeMd: PURPOSE,
    disabledTools: ['mcp__pdfcraft', 'mcp__photocraft'],
  });
  const specialist = created.json;
  const expectedWorkspace = path.join(botsRoot, 'e2e-specialist-bot');
  check(
    'POST /bots with model + docs + disabledTools → 201 specialist summary',
    created.status === 201 &&
      Boolean(specialist?.id) &&
      specialist?.slug === 'e2e-specialist-bot' &&
      specialist?.isPrimary === false &&
      specialist?.model === 'deepseek/deepseek-flash',
    JSON.stringify({ status: created.status, slug: specialist?.slug, isPrimary: specialist?.isPrimary }),
  );
  check(
    'specialist workspace derived under botsRoot (<docs>/Bots/<slug>)',
    String(specialist?.workspace_path ?? '').toLowerCase() === expectedWorkspace.toLowerCase(),
    specialist?.workspace_path ?? 'none',
  );
  check(
    'disk scaffolding: personality.md, purpose.md, AGENTS.md, files/, outputs/, .botbuddy-bot',
    existsSync(path.join(expectedWorkspace, 'personality.md')) &&
      existsSync(path.join(expectedWorkspace, 'purpose.md')) &&
      existsSync(path.join(expectedWorkspace, 'AGENTS.md')) &&
      existsSync(path.join(expectedWorkspace, 'files')) &&
      existsSync(path.join(expectedWorkspace, 'outputs')) &&
      existsSync(path.join(expectedWorkspace, '.botbuddy-bot')),
    expectedWorkspace,
  );
  const marker = JSON.parse(readFileSync(path.join(expectedWorkspace, '.botbuddy-bot'), 'utf8'));
  check('ownership marker names the created bot id + slug', marker.botId === specialist?.id && marker.slug === 'e2e-specialist-bot', JSON.stringify(marker));
  check(
    'seeded docs landed verbatim on disk',
    readFileSync(path.join(expectedWorkspace, 'personality.md'), 'utf8') === PERSONALITY &&
      readFileSync(path.join(expectedWorkspace, 'purpose.md'), 'utf8') === PURPOSE,
  );

  // ---------- (c) GET /bots/:id — disk is the single source of truth (D-MB-4) ----------
  console.log('\n# (c) GET /bots/:id — live disk reads');
  const detail = await api('GET', `/bots/${specialist.id}`);
  check(
    'GET /bots/:id returns docs, model and disabledTools',
    detail.status === 200 &&
      detail.json?.personalityMd === PERSONALITY &&
      detail.json?.purposeMd === PURPOSE &&
      detail.json?.model === 'deepseek/deepseek-flash' &&
      eq(detail.json?.disabledTools, ['mcp__pdfcraft', 'mcp__photocraft']),
    JSON.stringify({ status: detail.status, model: detail.json?.model, tools: detail.json?.disabledTools }),
  );
  const diskEdit = '# E2E Specialist — Personality (edited in Notepad)\n\nNow terse.\n';
  writeFileSync(path.join(expectedWorkspace, 'personality.md'), diskEdit, 'utf8');
  const afterDiskEdit = await api('GET', `/bots/${specialist.id}`);
  check(
    'editing personality.md directly on disk shows up immediately on GET /bots/:id',
    afterDiskEdit.status === 200 && afterDiskEdit.json?.personalityMd === diskEdit,
    JSON.stringify(afterDiskEdit.json?.personalityMd?.slice(0, 60) ?? null),
  );

  // ---------- (d) PUT /bots/:id — in-app edits write to disk; primary is fixed ----------
  console.log('\n# (d) PUT /bots/:id — purpose.md written to disk, primary refuses .md edits');
  const PURPOSE_2 = '# E2E Specialist — Purpose\n\nUpdated in-app: own fixture reviews AND regenerate reports.\n';
  const put = await api('PUT', `/bots/${specialist.id}`, { purposeMd: PURPOSE_2, tagline: 'Fixture reviewer v2' });
  check(
    'PUT /bots/:id returns the new purposeMd + tagline',
    put.status === 200 && put.json?.purposeMd === PURPOSE_2 && put.json?.tagline === 'Fixture reviewer v2',
    JSON.stringify({ status: put.status, tagline: put.json?.tagline }),
  );
  check(
    'PUT /bots/:id wrote purpose.md on disk (single source of truth)',
    readFileSync(path.join(expectedWorkspace, 'purpose.md'), 'utf8') === PURPOSE_2,
  );
  const primaryEdit = await api('PUT', `/bots/${primary.id}`, { personalityMd: '# nope\n' });
  check('PUT /bots/:id editing .md on primary Bot Buddy → 400', primaryEdit.status === 400, JSON.stringify(primaryEdit.json));
  const primaryDetail = await api('GET', `/bots/${primary.id}`);
  check(
    'primary GET still returns fixed built-in defaults (empty docs, isPrimary)',
    primaryDetail.status === 200 && primaryDetail.json?.personalityMd === '' && primaryDetail.json?.purposeMd === '' && primaryDetail.json?.isPrimary === true,
  );

  // ---------- (e) workspace files — upload, list, byte-exact download, traversal, delete ----------
  console.log('\n# (e) /bots/:id/files — multipart upload, listing, download, traversal, delete');
  const FILE_TEXT = '# E2E notes\nline two — ünïcode ✓\n';
  const FILE_BYTES = Buffer.from(FILE_TEXT, 'utf8');
  const form = new FormData();
  form.append('file', new Blob([FILE_BYTES], { type: 'text/markdown' }), 'notes.txt');
  const uploadRes = await fetch(`${HOST}/bots/${specialist.id}/files`, {
    method: 'POST',
    headers: { authorization: AUTH.authorization }, // multipart boundary comes from FormData
    body: form,
    signal: AbortSignal.timeout(20000),
  });
  const upload = { status: uploadRes.status, json: await uploadRes.json().catch(() => null) };
  check(
    'multipart POST /bots/:id/files → 200 with the saved name + size',
    upload.status === 200 &&
      upload.json?.ok === true &&
      upload.json?.files?.length === 1 &&
      upload.json.files[0].name === 'notes.txt' &&
      upload.json.files[0].size === FILE_BYTES.length,
    JSON.stringify(upload.json).slice(0, 160),
  );
  check('uploaded file exists in files/ on disk', existsSync(path.join(expectedWorkspace, 'files', 'notes.txt')));

  const listing = await api('GET', `/bots/${specialist.id}/files`);
  const listed = (listing.json?.files ?? []).find((entry) => entry.name === 'notes.txt');
  check(
    'GET /bots/:id/files lists the upload under files/ with its size',
    listing.status === 200 && listed?.folder === 'files' && listed?.size === FILE_BYTES.length && listed?.relativePath === 'files/notes.txt',
    JSON.stringify(listed ?? null).slice(0, 160),
  );

  const downloadPath = `/bots/${specialist.id}/files/download?folder=files&name=${encodeURIComponent('notes.txt')}`;
  const download = await api('GET', downloadPath);
  check(
    'GET /bots/:id/files/download returns the exact bytes',
    download.status === 200 && Buffer.compare(download.buffer, FILE_BYTES) === 0,
    `${download.buffer.length} bytes`,
  );

  const traversalEncoded = await api('GET', `/bots/${specialist.id}/files/download?folder=files&name=${encodeURIComponent('../purpose.md')}`);
  const traversalRaw = await api('GET', `/bots/${specialist.id}/files/download?folder=files&name=..%2Fpurpose.md`);
  const traversalBackslash = await api('GET', `/bots/${specialist.id}/files/download?folder=files&name=${encodeURIComponent('..\\purpose.md')}`);
  check(
    'path traversal in download name is blocked (../ and ..\\ → 404, never the file)',
    traversalEncoded.status === 404 &&
      traversalRaw.status === 404 &&
      traversalBackslash.status === 404 &&
      !traversalEncoded.buffer.includes('E2E Specialist — Purpose'),
    `${traversalEncoded.status}/${traversalRaw.status}/${traversalBackslash.status}`,
  );

  const evilForm = new FormData();
  evilForm.append('file', new Blob([Buffer.from('traversal upload\n')], { type: 'text/plain' }), '../escaped.txt');
  const evilUploadRes = await fetch(`${HOST}/bots/${specialist.id}/files`, {
    method: 'POST',
    headers: { authorization: AUTH.authorization },
    body: evilForm,
    signal: AbortSignal.timeout(20000),
  });
  const evilUpload = { status: evilUploadRes.status, json: await evilUploadRes.json().catch(() => null) };
  check(
    'multipart filename traversal is flattened into files/ (never outside the workspace)',
    evilUpload.status === 200 &&
      existsSync(path.join(expectedWorkspace, 'files', 'escaped.txt')) &&
      !existsSync(path.join(expectedWorkspace, 'escaped.txt')) &&
      !existsSync(path.join(docs, 'escaped.txt')),
    JSON.stringify(evilUpload.json).slice(0, 140),
  );
  await api('DELETE', `/bots/${specialist.id}/files?folder=files&name=${encodeURIComponent('escaped.txt')}`);

  const remove = await api('DELETE', `/bots/${specialist.id}/files?folder=files&name=${encodeURIComponent('notes.txt')}`);
  const afterRemove = await api('GET', `/bots/${specialist.id}/files`);
  const gone = !(afterRemove.json?.files ?? []).some((entry) => entry.name === 'notes.txt');
  check(
    'DELETE /bots/:id/files removes the file from disk + listing',
    remove.status === 200 && gone && !existsSync(path.join(expectedWorkspace, 'files', 'notes.txt')),
  );
  const traversalDelete = await api('DELETE', `/bots/${specialist.id}/files?folder=files&name=${encodeURIComponent('../purpose.md')}`);
  check('DELETE with a traversal name → 404 (purpose.md untouched)', traversalDelete.status === 404 && existsSync(path.join(expectedWorkspace, 'purpose.md')), `status ${traversalDelete.status}`);
  const uploadAudit = (await api('GET', '/audit?limit=200')).json?.find?.(
    (row) =>
      row.decision === 'allow' &&
      row.actor === 'owner' &&
      String(row.resultSummary ?? '').includes('uploaded 1 file(s)') &&
      String(row.resultSummary ?? '').includes('notes.txt'),
  );
  check('upload audit row recorded (actor owner, names only)', Boolean(uploadAudit), uploadAudit?.resultSummary ?? 'none');

  // ---------- (f) tailnet device allowlist — real paired token ----------
  console.log('\n# (f) tailnet device token — bot routes admitted, open-folder 403, /internal/* 404');
  const pair = await api('POST', '/devices/pair', { name: 'E2E Phone' });
  check(
    'POST /devices/pair mints a tailnet offer (host/port/code)',
    pair.status === 200 && Boolean(pair.json?.code) && Boolean(pair.json?.host) && Number(pair.json?.port) === tailnetPort,
    JSON.stringify({ host: pair.json?.host, port: pair.json?.port }).slice(0, 120),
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
    JSON.stringify({ status: claim.status, deviceId }).slice(0, 120),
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

  const deviceInventory = await device('GET', '/bots');
  check(
    'device GET /bots is admitted and keeps primary first',
    deviceInventory.status === 200 && deviceInventory.json?.[0]?.slug === 'primary' && deviceInventory.json?.[0]?.isPrimary === true,
    `status ${deviceInventory.status}`,
  );
  const openFolder = await device('POST', `/bots/${specialist.id}/open-folder`, {});
  check('device POST /bots/:id/open-folder → 403 (desktop-only)', openFolder.status === 403, `status ${openFolder.status}`);
  const internal = await device('GET', '/internal/vault/login?domain=fixture.test');
  check('device /internal/* stays hard-404', internal.status === 404, `status ${internal.status}`);
  const hooks = await device('POST', '/hooks/whatever', {});
  check('device /hooks/* stays hard-404', hooks.status === 404, `status ${hooks.status}`);

  const customWorkspace = path.join(tmp, 'outside-bots-root');
  const phoneCreated = await device('POST', '/bots', {
    name: 'E2E Phone Bot',
    model: 'deepseek/deepseek-flash',
    workspacePath: customWorkspace,
    personalityMd: '# Phone bot — Personality\n',
    purposeMd: '# Phone bot — Purpose\n',
  });
  const phoneBot = phoneCreated.json;
  check(
    'phone POST /bots ignores a custom workspacePath: lands under botsRoot (D-MB-1)',
    phoneCreated.status === 201 &&
      String(phoneBot?.workspace_path ?? '').toLowerCase() === path.join(botsRoot, 'e2e-phone-bot').toLowerCase() &&
      !existsSync(customWorkspace),
    JSON.stringify({ status: phoneCreated.status, workspace: phoneBot?.workspace_path }).slice(0, 160),
  );
  check(
    'phone-created bot got a DB row + disk scaffolding',
    Boolean(sql('SELECT id FROM bots WHERE id = ?', phoneBot?.id)[0]) && existsSync(path.join(botsRoot, 'e2e-phone-bot', 'personality.md')),
  );

  const phoneUpdate = await device('PUT', `/bots/${phoneBot.id}`, { tagline: 'Phone-edited tagline' });
  const phoneAudit = (await api('GET', '/audit?limit=200')).json?.find?.(
    (row) => row.actor === `phone:${deviceId}` && String(row.resultSummary ?? '').startsWith('bot updated: E2E Phone Bot'),
  );
  check(
    'phone PUT /bots/:id succeeds and audits actor phone:<device-id>',
    phoneUpdate.status === 200 && phoneUpdate.json?.tagline === 'Phone-edited tagline' && Boolean(phoneAudit),
    `status ${phoneUpdate.status}, audit ${phoneAudit?.actor ?? 'none'}`,
  );
  const phoneCreateAudit = (await api('GET', '/audit?limit=200')).json?.find?.(
    (row) => row.actor === `phone:${deviceId}` && String(row.resultSummary ?? '').startsWith('bot created: E2E Phone Bot'),
  );
  check('phone bot creation audits actor phone:<device-id> too', Boolean(phoneCreateAudit), phoneCreateAudit?.actor ?? 'none');

  // ---------- (g) routines across bots — assignment + filtering ----------
  console.log('\n# (g) routines — POST/PATCH botId assignment, GET /routines filter');
  const routineSpecialist = await api('POST', '/routines', {
    name: 'E2E specialist routine',
    cron: '0 8 * * *',
    instructions: 'Review the E2E fixtures and report.',
    botId: specialist.id,
  });
  check(
    'POST /routines with botId assigns the specialist routine',
    routineSpecialist.status === 200 && routineSpecialist.json?.bot_id === specialist.id,
    JSON.stringify({ status: routineSpecialist.status, bot_id: routineSpecialist.json?.bot_id }),
  );
  const routinePrimary = await api('POST', '/routines', {
    name: 'E2E primary routine',
    cron: '5 8 * * *',
    instructions: 'Morning summary for the primary bot.',
  });
  check(
    'POST /routines without botId defaults to the primary bot',
    routinePrimary.status === 200 && routinePrimary.json?.bot_id === primary.id,
    JSON.stringify({ bot_id: routinePrimary.json?.bot_id }),
  );
  const allRoutines = await api('GET', '/routines');
  const specialistRow = (allRoutines.json ?? []).find((row) => row.id === routineSpecialist.json?.id);
  const primaryRow = (allRoutines.json ?? []).find((row) => row.id === routinePrimary.json?.id);
  check(
    'GET /routines unfiltered lists routines across all bots (botName badges included)',
    allRoutines.status === 200 && Boolean(specialistRow) && Boolean(primaryRow) && specialistRow?.botName === 'E2E Specialist Bot',
    JSON.stringify({ total: allRoutines.json?.length, specialistBotName: specialistRow?.botName }),
  );
  const filteredBefore = await api('GET', `/routines?botId=${specialist.id}`);
  check(
    'GET /routines?botId= filters to that bot only',
    filteredBefore.status === 200 && filteredBefore.json?.length === 1 && filteredBefore.json[0]?.bot_id === specialist.id,
    JSON.stringify((filteredBefore.json ?? []).map((row) => row.name)),
  );
  const patch = await api('PATCH', `/routines/${routinePrimary.json?.id}`, { botId: specialist.id });
  const filteredAfter = await api('GET', `/routines?botId=${specialist.id}`);
  check(
    'PATCH /routines/:id re-assigns the primary routine to the specialist',
    patch.status === 200 && patch.json?.bot_id === specialist.id && filteredAfter.json?.length === 2,
    JSON.stringify({ patched: patch.json?.bot_id, filtered: filteredAfter.json?.length }),
  );

  // ---------- (h) total deletion — primary refused, specialist wiped incl. folder ----------
  console.log('\n# (h) DELETE /bots/:id — primary refused, specialist total deletion (D-MB-9)');
  const deletePrimary = await api('DELETE', `/bots/${primary.id}`);
  check(
    'DELETE /bots/:id refuses the primary bot (400, primary reason)',
    deletePrimary.status === 400 && String(deletePrimary.json?.error ?? '').includes('primary'),
    JSON.stringify(deletePrimary.json),
  );
  check('primary bot + workspace still present after the refused delete', Boolean(sql('SELECT id FROM bots WHERE id = ?', primary.id)[0]) && existsSync(path.join(botsRoot, 'primary')));

  const deleteSpecialist = await api('DELETE', `/bots/${specialist.id}`);
  check(
    'DELETE /bots/:id removes the specialist (200, deletedId echoed)',
    deleteSpecialist.status === 200 && deleteSpecialist.json?.ok === true && deleteSpecialist.json?.deletedId === specialist.id,
    JSON.stringify(deleteSpecialist.json),
  );
  check('bot DB row is gone', !sql('SELECT id FROM bots WHERE id = ?', specialist.id)[0]);
  check(
    'bot routines (both re-assigned ones) are gone from the DB',
    sql('SELECT COUNT(*) AS n FROM routines WHERE bot_id = ?', specialist.id)[0]?.n === 0 &&
      !sql('SELECT id FROM routines WHERE id = ?', routinePrimary.json?.id)[0],
  );
  check('workspace folder is permanently deleted from disk', !existsSync(expectedWorkspace), expectedWorkspace);
  const deletedDetail = await api('GET', `/bots/${specialist.id}`);
  check('GET /bots/:id after deletion → 404', deletedDetail.status === 404, `status ${deletedDetail.status}`);
  const finalInventory = await api('GET', '/bots');
  check(
    'final inventory: specialist gone, primary still pinned first',
    finalInventory.status === 200 &&
      finalInventory.json?.[0]?.slug === 'primary' &&
      !finalInventory.json?.some?.((row) => row.id === specialist.id),
    (finalInventory.json ?? []).map((row) => row.slug).join(', '),
  );
  const deleteAudit = (await api('GET', '/audit?limit=200')).json?.find?.(
    (row) => String(row.resultSummary ?? '').startsWith('bot deleted completely: E2E Specialist Bot'),
  );
  check('deletion audit row names the bot + folder removal', Boolean(deleteAudit), deleteAudit?.resultSummary ?? 'none');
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
    rmSync(tmp, { recursive: true, force: true });
  } catch {
    /* best effort */
  }
}

console.log(`\nMULTI-BOT E2E: ${passes} passed, ${failures} failed`);
console.log(`EXIT CODE ${failures === 0 ? 0 : 1}`);
process.exitCode = failures === 0 ? 0 : 1;
