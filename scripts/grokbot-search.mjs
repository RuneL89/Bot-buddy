import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve('.state/grokbot/extracted');
const terms = [
  'ttlMs', 'expiresAt', 'expires_at', 'expired', 'sweepDefaultStatus', 'pending-request',
  'local-tool-permission', '1800', '30 * 60', '30*60',
  'case `cron`', 'case `email`', 'case `gmail`', 'case `webhook`', 'case `mcpEvent`',
  'case `event_source`', 'case `origin`', 'Authorization: Bearer',
  'passkey', 'virtual card', 'RequestVirtualCard', 'ProposeSkills', 'UpdateSkill',
  'run_everything', 'read_only', 'auto_review',
];

const files = [];
function walk(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full);
    else if (/\.(js|cjs|mjs)$/i.test(entry.name)) files.push(full);
  }
}
walk(root);

const lines = [];
for (const term of terms) {
  let total = 0;
  const examples = [];
  for (const file of files) {
    const text = fs.readFileSync(file, 'utf8');
    const lower = text.toLowerCase();
    const needle = term.toLowerCase();
    let index = 0;
    while (total < 8) {
      index = lower.indexOf(needle, index);
      if (index < 0) break;
      total += 1;
      if (examples.length < 4) {
        const snippet = text
          .slice(Math.max(0, index - 180), Math.min(text.length, index + 260))
          .replace(/\s+/g, ' ');
        examples.push(`${path.relative(root, file)} @${index}: ${snippet}`);
      }
      index += needle.length;
    }
    if (total >= 8) break;
  }
  lines.push(`\n## ${term} (${total}${total >= 8 ? '+' : ''})`);
  if (examples.length === 0) lines.push('none');
  else lines.push(...examples.map((example) => `- ${example}`));
}

fs.writeFileSync('.state/grokbot/search.txt', lines.join('\n'));
console.log(`searched ${files.length} files; wrote .state/grokbot/search.txt`);
