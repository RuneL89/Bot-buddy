import fs from 'node:fs';
import path from 'node:path';

const asarPath = 'C:/Program Files/Grok Bot/resources/app.asar';
const outRoot = path.resolve('.state/grokbot');
fs.mkdirSync(outRoot, { recursive: true });

const fd = fs.openSync(asarPath, 'r');
const head = Buffer.alloc(16);
fs.readSync(fd, head, 0, 16, 0);
// ASAR: uint32 4, uint32 header-pickle size, uint32 json buffer size, uint32 json length, then JSON at 16.
const headerSize = head.readUInt32LE(4);
const jsonLength = head.readUInt32LE(12);
const jsonStart = 16;
const dataOffset = 8 + headerSize;
const jsonBuffer = Buffer.alloc(jsonLength);
fs.readSync(fd, jsonBuffer, 0, jsonLength, jsonStart);
const header = JSON.parse(jsonBuffer.toString('utf8'));

const files = [];
function walk(node, prefix) {
  for (const [name, value] of Object.entries(node.files ?? {})) {
    const logical = prefix ? `${prefix}/${name}` : name;
    if (value.files) walk(value, logical);
    else if (typeof value.offset === 'string' || typeof value.offset === 'number') {
      files.push({ path: logical, offset: Number(value.offset), size: Number(value.size ?? 0), unpacked: Boolean(value.unpacked) });
    }
  }
}
walk(header, '');

fs.writeFileSync(path.join(outRoot, 'inventory.json'), JSON.stringify(files, null, 2));

const keywords = [
  'auto-review',
  'automation',
  'routine',
  'vault',
  'skill',
  'approval',
  'grok-bot',
  'agent-harness',
  'connector',
  'trigger',
  'credential',
  'memory',
  'subagent',
  'pay',
  'purchase',
  'commerce',
  'review',
  'policy',
];
const selected = files.filter((file) => {
  if (file.unpacked) return false;
  if (!/\.(js|cjs|mjs)$/i.test(file.path)) return false;
  const lower = file.path.toLowerCase();
  if (lower === 'dist/electron-main/main.cjs') return true;
  if (lower === 'dist/local-exec-daemon/main.cjs') return true;
  if (lower.includes('dist/electron-main/') && lower.endsWith('.cjs')) return true;
  return keywords.some((keyword) => lower.includes(keyword));
});

for (const file of selected) {
  const target = path.join(outRoot, 'extracted', file.path);
  fs.mkdirSync(path.dirname(target), { recursive: true });
  const buffer = Buffer.alloc(file.size);
  fs.readSync(fd, buffer, 0, file.size, dataOffset + file.offset);
  fs.writeFileSync(target, buffer);
}
fs.closeSync(fd);

console.log(`header JSON: ${jsonLength} bytes, data offset ${dataOffset}`);
console.log(`files: ${files.length}, selected: ${selected.length}`);
for (const file of selected.sort((a, b) => b.size - a.size).slice(0, 60)) {
  console.log(`${String(file.size).padStart(10)} ${file.path}`);
}
