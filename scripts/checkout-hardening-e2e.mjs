// E2E for the hardened checkout path, driving the real browser MCP server over stdio.
// Seeds an allowed A5 approval, then exercises: total-mismatch abort, full paid flow,
// screenshot masking, watch_page, and tab tools.
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const local = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
const host = JSON.parse(readFileSync(path.join(local, 'Bot Buddy', 'run', 'host.json'), 'utf8'));

const RUN = `run_paye2e_${Date.now().toString(36)}`;
// Seed an allowed A5 approval for this run (as an owner-approved payment card would be).
const { DatabaseSync } = await import('node:sqlite');
const db = new DatabaseSync(path.join(local, 'Bot Buddy', 'botbuddy.sqlite'));
db.prepare(
  "INSERT INTO approvals (id, task_id, run_id, tool_call_id, tool_name, action_class, args_redacted_json, args_hash, risk_summary, origin, status, created_at) VALUES (?, NULL, ?, NULL, 'pay_with_saved_card', 'A5', '{}', ?, 'e2e seeded payment approval', 'chat', 'allowed', ?)",
).run(`apr_${randomBytes(8).toString('hex')}`, RUN, randomBytes(16).toString('hex'), new Date().toISOString());
db.close();

// Start the mock checkout.
const mock = spawn(process.execPath, [path.join(root, 'scripts', 'mock-checkout.mjs')], { stdio: 'ignore' });
await new Promise((resolve) => setTimeout(resolve, 800));

// Start the browser MCP server with the run context in env.
const transport = new StdioClientTransport({
  command: process.execPath,
  args: [path.join(root, 'servers', 'browser', 'index.js')],
  env: { ...process.env, BOTBUDDY_RUN_ID: RUN },
});
const client = new Client({ name: 'checkout-e2e', version: '0.1.0' });
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ` — ${detail}` : ''}`);
  if (!ok) failures += 1;
};
try {
  await client.connect(transport);

  const callTool = async (name, args) => {
    const result = await client.callTool({ name, arguments: args });
    const text = result.content?.map((item) => (item.type === 'text' ? item.text : '')).join('\n') ?? '';
    return { isError: Boolean(result.isError), text };
  };

  await callTool('open', { url: 'http://127.0.0.1:8099' });

  // 1. Wrong expected total → abort before anything is filled.
  const abort = await callTool('pay_with_saved_card', {
    merchant: 'Mock Shop',
    amount_text: '$89.00',
    expected_total: '$99.00',
  });
  check('total mismatch aborts', abort.text.includes('"aborted":true') && abort.text.includes('mismatch'), abort.text.slice(0, 120));

  // 2. Correct total → fill, submit, page goes PAID.
  const paid = await callTool('pay_with_saved_card', {
    merchant: 'Mock Shop',
    amount_text: '$89.00',
    expected_total: '$89.00',
    submit_selector: 'button[type=submit]',
  });
  check('pay flow filled+submitted', paid.text.includes('"filled":true') && paid.text.includes('"challenge":false'), paid.text.slice(0, 160));
  const page = await callTool('read_page', {});
  check('checkout reached PAID', page.text.includes('PAID'), page.text.slice(0, 120));

  // 3. watch_page predicate.
  const watch = await callTool('watch_page', { text: 'ORDER-42', timeout_ms: 10000 });
  check('watch_page found ORDER-42', watch.text.includes('ORDER-42'), watch.text.slice(0, 100));

  // 4. Fresh page, fill without submit, screenshot must be masked.
  await callTool('open', { url: 'http://127.0.0.1:8099' });
  const refill = await callTool('pay_with_saved_card', { merchant: 'Mock Shop', amount_text: '$89.00' });
  check('refill ok (no submit)', refill.text.includes('"filled":true'), refill.text.slice(0, 120));
  const shot = await callTool('screenshot', {});
  const shotText = shot.text;
  const saved = shotText.match(/browser-[a-z0-9]+\.png/)?.[0];
  check('screenshot notes masking', shotText.includes('masked') && Boolean(saved), String(saved));
  if (saved) {
    const file = path.join(local, 'Bot Buddy', 'screenshots', saved);
    const requireFromBrowser = createRequire(path.join(root, 'servers', 'browser', 'package.json'));
    const { PNG } = requireFromBrowser('pngjs');
    const png = PNG.sync.read(readFileSync(file));
    let maskPixels = 0;
    for (let i = 0; i < png.data.length; i += 4) {
      if (png.data[i] === 17 && png.data[i + 1] === 17 && png.data[i + 2] === 17) maskPixels += 1;
    }
    check('mask rectangles present in PNG', maskPixels > 500, `${maskPixels} pixels`);
  }

  // 5. Tab tools.
  await callTool('tab_new', { url: 'http://127.0.0.1:8099' });
  const tabs = await callTool('tabs', {});
  const count = (tabs.text.match(/\{/g) ?? []).length;
  check('tab_new added a tab', count >= 2, `${count} tabs`);
  await callTool('tab_close', {});
  const tabs2 = await callTool('tabs', {});
  const count2 = (tabs2.text.match(/\{/g) ?? []).length;
  check('tab_close removed the tab', count2 === count - 1, `${count2} tabs`);

  console.log(failures === 0 ? 'E2E ALL PASS' : `E2E FAILURES: ${failures}`);
  process.exitCode = failures === 0 ? 0 : 1;
} catch (error) {
  console.log(`E2E ERROR: ${String(error)}`);
  process.exitCode = 1;
} finally {
  await client.close().catch(() => undefined);
  mock.kill();
}
