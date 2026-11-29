// Wrap mascot PNGs into a multi-size .ico (Vista+ PNG-compressed entries).
// Usage: node ico-wrap.mjs <pngDir> <out.ico>
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [pngDir, outPath] = process.argv.slice(2);
const sizes = [256, 48, 32, 16];
const pngs = sizes.map((s) => ({ size: s, data: readFileSync(join(pngDir, `botbuddy-${s}.png`)) }));

const header = Buffer.alloc(6);
header.writeUInt16LE(0, 0); // reserved
header.writeUInt16LE(1, 2); // type: icon
header.writeUInt16LE(pngs.length, 4); // image count

const entries = [];
let offset = 6 + 16 * pngs.length;
for (const { size, data } of pngs) {
  const e = Buffer.alloc(16);
  e.writeUInt8(size === 256 ? 0 : size, 0); // width (0 = 256)
  e.writeUInt8(size === 256 ? 0 : size, 1); // height
  e.writeUInt8(0, 2); // palette
  e.writeUInt8(0, 3); // reserved
  e.writeUInt16LE(1, 4); // planes
  e.writeUInt16LE(32, 6); // bpp
  e.writeUInt32LE(data.length, 8);
  e.writeUInt32LE(offset, 12);
  entries.push(e);
  offset += data.length;
}

writeFileSync(outPath, Buffer.concat([header, ...entries, ...pngs.map((p) => p.data)]));
console.log(`wrote ${outPath} (${offset} bytes)`);
