import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { chromium } from 'playwright-core';
import { PNG } from 'pngjs';
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { hostRequest, context as runContext } from '../tasks/host-client.js';

const server = new McpServer({ name: 'botbuddy-browser', version: '0.2.0' });
const local = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
const profileDir = path.join(local, 'Bot Buddy', 'ChromeProfile');
const downloadsDir = path.join(local, 'Bot Buddy', 'downloads');
const screenshotsDir = path.join(local, 'Bot Buddy', 'screenshots');
const homeDir = process.env.USERPROFILE || os.homedir();
mkdirSync(profileDir, { recursive: true });
mkdirSync(downloadsDir, { recursive: true });
mkdirSync(screenshotsDir, { recursive: true });

const CHROME_CANDIDATES = [
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Microsoft/Edge/Application/msedge.exe',
];

let browser = null;
let context = null;
let page = null;
let launchedPort = null;
let announced = false;

// Pages where a login/payment fill happened — screenshots over them are masked for 10 min.
const sensitivePages = new Map();
const SENSITIVE_SELECTOR =
  'input[type="password"], input[autocomplete^="cc-"], input[name*="cvv" i], input[name*="cvc" i]';

let lastDownload = null;
let lastFileChooser = null;

function text(value) {
  return { content: [{ type: 'text', text: typeof value === 'string' ? value : JSON.stringify(value) }] };
}
function fail(message) {
  return { isError: true, content: [{ type: 'text', text: message }] };
}

function chromePath() {
  return CHROME_CANDIDATES.find((candidate) => existsSync(candidate));
}

async function waitForCdp(port, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/json/version`, { signal: AbortSignal.timeout(800) });
      if (response.ok) return true;
    } catch {
      /* keep waiting */
    }
    await new Promise((resolve) => setTimeout(resolve, 300));
  }
  return false;
}

function readActivePort() {
  const file = path.join(profileDir, 'DevToolsActivePort');
  if (!existsSync(file)) return null;
  try {
    const first = readFileSync(file, 'utf8').split(/\r?\n/)[0]?.trim();
    const port = Number(first);
    return Number.isFinite(port) && port > 0 ? port : null;
  } catch {
    return null;
  }
}

function attachPage(p) {
  p.on('download', async (download) => {
    try {
      const suggested = (download.suggestedFilename() || `download-${Date.now()}`).replace(/[^\w.\- ()]/g, '_').slice(0, 120);
      const target = path.join(downloadsDir, `${Date.now().toString(36)}-${suggested}`);
      await download.saveAs(target);
      lastDownload = { path: target, url: download.url(), savedAt: new Date().toISOString() };
    } catch (error) {
      lastDownload = { error: String(error) };
    }
  });
  p.on('filechooser', (chooser) => {
    lastFileChooser = chooser;
  });
}

async function ensureBrowser() {
  if (browser?.isConnected()) return;
  const hadPrevious = browser !== null || launchedPort !== null;
  const existingPort = readActivePort();
  if (existingPort && (await waitForCdp(existingPort, 1500))) {
    launchedPort = existingPort;
  } else {
    const exe = chromePath();
    if (!exe) throw new Error('Chrome/Edge not found');
    let port = 9200;
    for (; port < 9400; port += 1) {
      const child = spawn(
        exe,
        [
          `--user-data-dir=${profileDir}`,
          `--remote-debugging-port=${port}`,
          '--no-first-run',
          '--no-default-browser-check',
          'about:blank',
        ],
        { detached: true, stdio: 'ignore', windowsHide: false },
      );
      child.unref();
      if (await waitForCdp(port, 8000)) break;
    }
    if (port >= 9400) throw new Error('Could not start Chrome with CDP');
    launchedPort = port;
  }
  browser = await chromium.connectOverCDP(`http://127.0.0.1:${launchedPort}`);
  context = browser.contexts()[0] ?? (await browser.newContext());
  page = context.pages()[0] ?? (await context.newPage());
  for (const p of context.pages()) attachPage(p);
  attachPage(page);
  if (hadPrevious && !announced) {
    announced = true;
    try {
      await hostRequest('/internal/notify', 'POST', { message: 'Bot Buddy Chrome reconnected.' });
    } catch {
      /* host may be down; ignore */
    }
  }
}

async function currentPage() {
  await ensureBrowser();
  if (!page || page.isClosed()) {
    page = context.pages()[0] ?? (await context.newPage());
    attachPage(page);
  }
  return page;
}

function markSensitive(p) {
  try {
    sensitivePages.set(p, Date.now());
  } catch {
    /* page closed */
  }
}

function isSensitive(p) {
  const at = sensitivePages.get(p);
  if (!at) return false;
  if (Date.now() - at > 10 * 60_000) {
    sensitivePages.delete(p);
    return false;
  }
  return true;
}

/** Black out the bounding boxes of password/card inputs in a screenshot buffer. */
async function maskSensitiveRegions(buffer, p) {
  try {
    const boxes = [];
    for (const el of await p.locator(SENSITIVE_SELECTOR).all()) {
      try {
        const box = await el.boundingBox();
        if (box && box.width > 0 && box.height > 0) boxes.push(box);
      } catch {
        /* detached */
      }
    }
    if (!boxes.length) return buffer;
    const png = PNG.sync.read(buffer);
    for (const box of boxes) {
      const x0 = Math.max(0, Math.floor(box.x) - 4);
      const y0 = Math.max(0, Math.floor(box.y) - 4);
      const x1 = Math.min(png.width, Math.ceil(box.x + box.width) + 4);
      const y1 = Math.min(png.height, Math.ceil(box.y + box.height) + 4);
      for (let y = y0; y < y1; y += 1) {
        for (let x = x0; x < x1; x += 1) {
          const idx = (png.width * y + x) << 2;
          png.data[idx] = 17;
          png.data[idx + 1] = 17;
          png.data[idx + 2] = 17;
          png.data[idx + 3] = 255;
        }
      }
    }
    return PNG.sync.write(png);
  } catch {
    return buffer;
  }
}

async function readVisibleTotal(p, selector) {
  try {
    const loc = selector
      ? p.locator(selector).first()
      : p.locator('[class*="total" i], [id*="total" i], [data-test*="total" i]').last();
    const raw = (await loc.textContent({ timeout: 4000 })) ?? '';
    return raw.replace(/\s+/g, ' ').trim();
  } catch {
    return null;
  }
}

function totalsMatch(actual, expected) {
  const a = String(actual).trim();
  const b = String(expected).trim();
  if (a === b) return true;
  const num = (value) => Number.parseFloat(value.replace(/[^\d.,]/g, '').replace(',', '.'));
  const na = num(a);
  const nb = num(b);
  return Number.isFinite(na) && Number.isFinite(nb) && Math.abs(na - nb) < 0.01;
}

async function detectChallenge(p) {
  const markers = [
    'iframe[src*="3ds"]',
    'iframe[src*="acs"]',
    'iframe[name*="challenge" i]',
    'iframe[title*="challenge" i]',
    '#challenge',
    '[class*="challenge" i]',
    'iframe[src*="recaptcha"]',
    '.g-recaptcha',
    '[id*="captcha" i]',
  ];
  for (const marker of markers) {
    try {
      if (await p.locator(marker).first().isVisible({ timeout: 300 })) return true;
    } catch {
      /* not present */
    }
  }
  return false;
}

function resolveUploadPath(raw) {
  const trimmed = String(raw).trim().replace(/^~(?=\/|\\|$)/, homeDir);
  const resolved = path.resolve(trimmed);
  const allowed = [homeDir, 'C:\\Users\\atavi\\Documents'].some((root) =>
    resolved.toLowerCase().startsWith(root.toLowerCase()),
  );
  if (!allowed) throw new Error(`upload path is outside the allowed roots: ${resolved}`);
  if (!existsSync(resolved)) throw new Error(`upload file not found: ${resolved}`);
  return resolved;
}

server.tool(
  'open',
  'Open a URL in the Bot Buddy Chrome profile.',
  { url: z.string() },
  async ({ url }) => {
    await ensureBrowser();
    page = await context.newPage();
    attachPage(page);
    await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 45000 });
    return text({ url: page.url(), title: await page.title() });
  },
);

server.tool('tabs', 'List open tabs.', {}, async () => {
  await ensureBrowser();
  const tabs = context.pages().map((item, index) => ({ index, url: item.url(), title: '' }));
  for (const tab of tabs) {
    try {
      tab.title = await context.pages()[tab.index].title();
    } catch {
      /* ignore */
    }
  }
  return text(tabs);
});

server.tool(
  'tab_new',
  'Open a new tab, optionally navigating to a URL.',
  { url: z.string().optional() },
  async ({ url }) => {
    await ensureBrowser();
    page = await context.newPage();
    attachPage(page);
    if (url) await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 45000 });
    return text({ index: context.pages().indexOf(page), url: page.url() });
  },
);

server.tool(
  'tab_select',
  'Switch to a tab by index (see tabs).',
  { index: z.number().min(0) },
  async ({ index }) => {
    await ensureBrowser();
    const target = context.pages()[index];
    if (!target) return fail(`no tab at index ${index}`);
    page = target;
    try {
      await page.bringToFront();
    } catch {
      /* ignore */
    }
    return text({ index, url: page.url(), title: await page.title() });
  },
);

server.tool(
  'tab_close',
  'Close a tab by index (default: the current one).',
  { index: z.number().min(0).optional() },
  async ({ index }) => {
    await ensureBrowser();
    const target = index === undefined ? page : context.pages()[index];
    if (!target) return fail(`no tab to close`);
    const url = target.url();
    await target.close();
    if (page === target || page?.isClosed()) {
      page = context.pages()[0] ?? null;
    }
    return text({ closed: url, remaining: context.pages().length });
  },
);

server.tool('read_page', 'Return the visible text of the current page.', {}, async () => {
  const p = await currentPage();
  const content = await p.evaluate(() => (document.body ? document.body.innerText : ''));
  return text({ url: p.url(), title: await p.title(), text: content.slice(0, 12000) });
});

server.tool('snapshot', 'Return a compact list of interactive elements.', {}, async () => {
  const p = await currentPage();
  const items = await p.evaluate(() =>
    Array.from(document.querySelectorAll('a,button,input,select,textarea,[role="button"]'))
      .slice(0, 220)
      .map((el, index) => ({
        index,
        tag: el.tagName.toLowerCase(),
        text: (el.innerText || el.getAttribute('aria-label') || el.getAttribute('placeholder') || '')
          .trim()
          .slice(0, 100),
        href: el.getAttribute('href') || undefined,
        type: el.getAttribute('type') || undefined,
        name: el.getAttribute('name') || undefined,
      })),
  );
  return text({ url: p.url(), items });
});

server.tool('screenshot', 'Screenshot the current page (card/password fields are masked).', {}, async () => {
  const p = await currentPage();
  let buffer = await p.screenshot({ fullPage: false });
  if (isSensitive(p)) buffer = await maskSensitiveRegions(buffer, p);
  const file = path.join(screenshotsDir, `browser-${Date.now().toString(36)}.png`);
  writeFileSync(file, buffer);
  return {
    content: [
      { type: 'text', text: `Screenshot of ${p.url()} (saved to ${file}${isSensitive(p) ? ', sensitive fields masked' : ''})` },
      { type: 'image', data: buffer.toString('base64'), mimeType: 'image/png' },
    ],
  };
});

server.tool(
  'click',
  'Click an element by CSS selector or visible text.',
  { selector: z.string().optional(), text: z.string().optional() },
  async ({ selector, text: label }) => {
    const p = await currentPage();
    if (selector) await p.locator(selector).first().click({ timeout: 15000 });
    else if (label) await p.getByText(label, { exact: false }).first().click({ timeout: 15000 });
    else return fail('selector or text required');
    return text({ clicked: selector ?? label, url: p.url() });
  },
);

server.tool(
  'type',
  'Fill a field by CSS selector (or the focused element) with text.',
  { selector: z.string().optional(), text: z.string() },
  async ({ selector, text: value }) => {
    const p = await currentPage();
    if (selector) await p.locator(selector).first().fill(value, { timeout: 15000 });
    else await p.keyboard.type(value);
    return text({ typed: value.length });
  },
);

server.tool(
  'upload_file',
  'Upload local file(s) into a file input. Paths must be under your user profile.',
  { selector: z.string(), paths: z.array(z.string()).min(1) },
  async ({ selector, paths }) => {
    try {
      const p = await currentPage();
      const resolved = paths.map((item) => resolveUploadPath(item));
      await p.locator(selector).first().setInputFiles(resolved, { timeout: 20000 });
      return text({ uploaded: resolved.length, files: resolved.map((item) => path.basename(item)) });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'download',
  'Return the last completed download (path on disk). Downloads are auto-saved as they happen.',
  { wait_ms: z.number().min(0).max(60000).default(0) },
  async ({ wait_ms }) => {
    const deadline = Date.now() + wait_ms;
    while (!lastDownload && Date.now() < deadline) {
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    if (!lastDownload) return text({ downloaded: false, note: 'No download captured yet.' });
    return text({ downloaded: true, ...lastDownload });
  },
);

server.tool(
  'press',
  'Press a key on the page (e.g. Enter, Tab, Control+A).',
  { key: z.string() },
  async ({ key }) => {
    const p = await currentPage();
    await p.keyboard.press(key);
    return text({ pressed: key });
  },
);

server.tool(
  'wait_for',
  'Wait for text or a selector to appear.',
  { selector: z.string().optional(), text: z.string().optional(), timeout_ms: z.number().min(500).max(120000).default(20000) },
  async ({ selector, text: label, timeout_ms }) => {
    const p = await currentPage();
    if (selector) await p.locator(selector).first().waitFor({ state: 'visible', timeout: timeout_ms });
    else if (label) await p.getByText(label, { exact: false }).first().waitFor({ state: 'visible', timeout: timeout_ms });
    else return fail('selector or text required');
    return text({ ok: true, url: p.url() });
  },
);

server.tool(
  'watch_page',
  'Wait until a predicate holds: text appears, a selector appears, or the URL matches.',
  {
    text: z.string().optional(),
    selector: z.string().optional(),
    url_matches: z.string().optional(),
    timeout_ms: z.number().min(1000).max(600000).default(120000),
  },
  async ({ text: label, selector, url_matches, timeout_ms }) => {
    if (!label && !selector && !url_matches) return fail('text, selector, or url_matches required');
    const p = await currentPage();
    const deadline = Date.now() + timeout_ms;
    while (Date.now() < deadline) {
      try {
        if (selector && (await p.locator(selector).first().isVisible({ timeout: 300 }))) {
          return text({ matched: 'selector', selector, url: p.url() });
        }
        if (label && (await p.getByText(label, { exact: false }).first().isVisible({ timeout: 300 }))) {
          return text({ matched: 'text', text: label, url: p.url() });
        }
        if (url_matches && new RegExp(url_matches).test(p.url())) {
          return text({ matched: 'url', url: p.url() });
        }
      } catch {
        /* page may navigate underneath us */
      }
      await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    return fail(`watch_page timed out after ${timeout_ms}ms`);
  },
);

server.tool(
  'navigate',
  'Go back, forward, or reload the current tab.',
  { action: z.enum(['back', 'forward', 'reload']) },
  async ({ action }) => {
    const p = await currentPage();
    if (action === 'back') await p.goBack();
    else if (action === 'forward') await p.goForward();
    else await p.reload();
    return text({ url: p.url() });
  },
);

async function createOwnerWait(reason) {
  try {
    await hostRequest('/internal/waits', 'POST', {
      kind: 'owner',
      spec: { reason },
      expiresAt: new Date(Date.now() + 30 * 60_000).toISOString(),
    });
    await hostRequest('/internal/notify', 'POST', { message: `Take control: ${reason}` });
    return true;
  } catch {
    return false;
  }
}

server.tool(
  'request_handoff',
  'Bring the Bot Buddy Chrome window forward and pause the task until the owner finishes (2FA, CAPTCHA, bank step).',
  { reason: z.string() },
  async ({ reason }) => {
    await ensureBrowser();
    if (context) {
      for (const p of context.pages()) {
        try {
          await p.bringToFront();
          break;
        } catch {
          /* ignore */
        }
      }
    }
    const waitCreated = await createOwnerWait(reason);
    return text({
      handoff: true,
      reason,
      taskWaiting: waitCreated,
      note: 'Owner must complete the step in the Chrome window. Resume from the Bot Buddy UI when done.',
    });
  },
);

server.tool(
  'autofill_login',
  'Log in with a saved credential. The password is filled inside this server and never returned.',
  {
    domain: z.string(),
    username_selector: z.string().optional(),
    password_selector: z.string().optional(),
    submit_selector: z.string().optional(),
  },
  async ({ domain, username_selector, password_selector, submit_selector }) => {
    try {
      const credential = await hostRequest(`/internal/vault/login?domain=${encodeURIComponent(domain)}`);
      const p = await currentPage();
      const userField = username_selector
        ? p.locator(username_selector).first()
        : p.locator('input[type="email"], input[autocomplete="username"], input[name*="email" i], input[name*="user" i]').first();
      const passField = password_selector
        ? p.locator(password_selector).first()
        : p.locator('input[type="password"]').first();
      await userField.fill(credential.username, { timeout: 15000 });
      await passField.fill(credential.password, { timeout: 15000 });
      markSensitive(p);
      if (submit_selector) await p.locator(submit_selector).first().click({ timeout: 15000 });
      return text({ filled: true, site: credential.site, submitted: Boolean(submit_selector) });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'autofill_address',
  'Fill the current page\'s address form from a saved owner address (docs/VAULT_PLAN.md §6.2). Pick one by label or take the first saved one. Fill-only: the address values are entered into the form and never returned.',
  {
    label: z.string().optional().describe('Match the saved address by its label (e.g. "Home"); omit for the first saved address'),
    selectors: z
      .object({
        street: z.string().optional(),
        number: z.string().optional(),
        postal_code: z.string().optional(),
        city: z.string().optional(),
        country: z.string().optional(),
      })
      .optional()
      .describe('Optional CSS selectors per field; unset fields fall back to common autocomplete patterns'),
  },
  async ({ label, selectors }) => {
    try {
      const addresses = await hostRequest('/internal/addresses');
      const list = Array.isArray(addresses) ? addresses : [];
      if (!list.length) return fail('No saved owner address. Call botbuddy-vault request_entry (kind address) if the task needs one.');
      const needle = String(label ?? '').toLowerCase();
      const address =
        (needle ? list.find((row) => String(row.label ?? '').toLowerCase() === needle) : undefined) ?? list[0];
      const p = await currentPage();
      const patterns = {
        street: 'input[autocomplete="address-line1"], input[name*="street" i], input[id*="street" i]',
        number: 'input[autocomplete="address-line2"], input[name*="housenumber" i], input[name*="house-number" i], input[name*="street_number" i]',
        postal_code: 'input[autocomplete="postal-code"], input[name*="postal" i], input[name*="zip" i]',
        city: 'input[autocomplete="address-level2"], input[name*="city" i], input[name*="town" i]',
        country: 'input[autocomplete="country"], input[name*="country" i], select[name*="country" i]',
      };
      const filled = [];
      for (const field of Object.keys(patterns)) {
        const selector = selectors?.[field] || patterns[field];
        try {
          await p.locator(selector).first().fill(String(address[field] ?? ''), { timeout: 5000 });
          filled.push(field);
        } catch {
          /* field not on this page — skip it */
        }
      }
      if (!filled.length) return fail('No address fields matched on the current page; pass selectors for them.');
      markSensitive(p);
      // Fill-only result: names of the fields filled and which saved entry was used — no values.
      return text({ filled: true, label: address.label, fields: filled });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'pay_with_saved_card',
  'Fill a saved card at checkout. Needs an owner-approved A5 payment card, mints a one-time payment token, re-checks the visible total before submitting, and hands off for 3-D Secure / CAPTCHA. Card data never leaves this server.',
  {
    merchant: z.string().min(1),
    amount_text: z.string().min(1),
    expected_total: z.string().optional(),
    total_selector: z.string().optional(),
    card_id: z.string().optional(),
    number_selector: z.string().optional(),
    expiry_selector: z.string().optional(),
    cvv_selector: z.string().optional(),
    name_selector: z.string().optional(),
    submit_selector: z.string().optional(),
  },
  async (args) => {
    try {
      // 1. Mint a one-time grant; the host refuses unless the owner allowed an A5 card for this run.
      const grant = await hostRequest('/internal/payments/token', 'POST', {
        runId: runContext().runId,
        merchant: args.merchant,
        amountText: args.amount_text,
        cardId: args.card_id,
      });

      const p = await currentPage();

      // 2. Verify the visible total BEFORE anything is filled or submitted.
      if (args.expected_total) {
        const before = await readVisibleTotal(p, args.total_selector);
        if (before && !totalsMatch(before, args.expected_total)) {
          return text({
            aborted: true,
            reason: `total mismatch before fill: page shows "${before}", expected "${args.expected_total}". Nothing was filled or submitted.`,
          });
        }
      }

      // 3. Fetch the card with the grant; the host consumes the token on release.
      const runQuery = runContext().runId ? `&run=${encodeURIComponent(runContext().runId)}` : '';
      const card = await hostRequest(
        `/internal/vault/card?payToken=${encodeURIComponent(grant.token)}${args.card_id ? `&id=${encodeURIComponent(args.card_id)}` : ''}${runQuery}`,
      );
      markSensitive(p);

      const number = args.number_selector
        ? p.locator(args.number_selector).first()
        : p.locator('input[autocomplete="cc-number"], input[name*="card" i], input[id*="card" i]').first();
      const expiry = args.expiry_selector
        ? p.locator(args.expiry_selector).first()
        : p.locator('input[autocomplete="cc-exp"], input[name*="exp" i], input[id*="exp" i]').first();
      const cvv = args.cvv_selector
        ? p.locator(args.cvv_selector).first()
        : p.locator('input[autocomplete="cc-csc"], input[name*="cvv" i], input[name*="cvc" i]').first();
      await number.fill(String(card.number), { timeout: 15000 });
      await expiry.fill(`${String(card.expMonth).padStart(2, '0')}/${String(card.expYear).slice(-2)}`, {
        timeout: 15000,
      });
      await cvv.fill(String(card.cvv), { timeout: 15000 });
      if (args.name_selector && card.holder) {
        await p.locator(args.name_selector).first().fill(String(card.holder), { timeout: 15000 });
      }

      // 4. Re-check the total after fill — a cart change aborts before submit.
      if (args.expected_total) {
        const after = await readVisibleTotal(p, args.total_selector);
        if (after && !totalsMatch(after, args.expected_total)) {
          return text({
            aborted: true,
            reason: `total changed during fill: now "${after}", expected "${args.expected_total}". Card data was entered but NOT submitted — clear the form or ask the owner.`,
          });
        }
      }

      // 5. Submit (optional) and watch for a verification challenge.
      let challenge = false;
      if (args.submit_selector) {
        await p.locator(args.submit_selector).first().click({ timeout: 15000 });
        await p.waitForTimeout(3000);
        challenge = await detectChallenge(p);
      }
      if (challenge) {
        try {
          await p.bringToFront();
        } catch {
          /* ignore */
        }
        await createOwnerWait(`3-D Secure / verification for ${args.merchant} ${args.amount_text}`);
        return text({
          filled: true,
          submitted: true,
          challenge: true,
          handoff: true,
          note: 'Verification challenge detected. The Chrome window is in front; the task waits for the owner to finish the check.',
        });
      }
      return text({
        filled: true,
        last4: card.last4,
        merchant: card.merchant,
        amount: card.amountText,
        submitted: Boolean(args.submit_selector),
        challenge: false,
        note: args.submit_selector ? undefined : 'Card filled; submit with a click when ready.',
      });
    } catch (error) {
      return fail(String(error));
    }
  },
);

await server.connect(new StdioServerTransport());
