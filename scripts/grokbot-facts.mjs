import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve('.state/grokbot/extracted');
const targets = [
  ['dist/renderer/assets/chunk-sand-auto-review-instructions-DXOelqG9.js', [
    'allowInstructions', 'blockInstructions', '1e3', '1000', 'slice(-2', 'dedupe', 'trim',
  ]],
  ['dist/renderer/assets/chunk-automation-detail-panel-CuXU-M80.js', [
    'cron', 'webhook', 'email', 'mcpEvent', 'event_source', 'slack', 'github', 'pagerduty',
  ]],
  ['dist/renderer/assets/chunk-automation-webhook-fields-Denxf3Hv.js', [
    'Bearer', 'secret', 'webhook', 'length',
  ]],
  ['dist/renderer/assets/chunk-grok-bot-vault-list-model-CC2D02Rp.js', [
    'login', 'card', 'contact', 'amex', 'visa', 'mastercard', 'passkey', 'virtual',
  ]],
  ['dist/renderer/assets/chunk-bot-configure-skills-VNAEhW7z.js', [
    'skill', 'name', 'description', 'body', 'Propose',
  ]],
  ['dist/electron-main/main-app.cjs', [
    'run_everything', 'read_only', 'auto_review', 'allowInstructions', 'blockInstructions',
    'approvalMode', 'sweepDefaultStatus', 'local-tool-permission', 'ttlMs', 'expires',
  ]],
  ['dist/local-exec-daemon/main.cjs', [
    'run-command', 'send-input', 'write-file', 'An approval covers one run', 'too long to show',
    'ttl', 'expire', 'unanswered',
  ]],
  ['dist/electron-main/main-core.cjs', [
    'approval', 'ttl', 'expire', 'pending-request', 'sweep',
  ]],
];

const out = [];
for (const [relative, keywords] of targets) {
  const file = path.join(root, relative);
  if (!fs.existsSync(file)) {
    out.push(`\n### ${relative}\nMISSING`);
    continue;
  }
  const text = fs.readFileSync(file, 'utf8');
  out.push(`\n### ${relative} (${text.length} chars)`);
  for (const keyword of keywords) {
    const lower = text.toLowerCase();
    const needle = keyword.toLowerCase();
    let index = 0;
    let count = 0;
    while (count < 4) {
      index = lower.indexOf(needle, index);
      if (index < 0) break;
      const snippet = text.slice(Math.max(0, index - 220), Math.min(text.length, index + 320)).replace(/\s+/g, ' ');
      out.push(`\n[${keyword}] @${index}: ${snippet}`);
      index += needle.length;
      count += 1;
    }
    if (count === 0) out.push(`\n[${keyword}] none`);
  }
}

fs.mkdirSync('.state/grokbot', { recursive: true });
fs.writeFileSync('.state/grokbot/facts.txt', out.join('\n'));
console.log('wrote .state/grokbot/facts.txt', out.join('\n').length, 'chars');
