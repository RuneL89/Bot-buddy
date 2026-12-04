import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { botsRoot, officeRoot, artifactsHome, screenshotsDir, uploadsDir } from './paths.js';

export interface UploadFile {
  name: string;
  path: string;
  size: number;
}

export interface UploadManifest {
  id: string;
  files: UploadFile[];
}

const UPLOAD_ID_RE = /^[\w-]{8,64}$/;

export function newUploadId(): string {
  return randomBytes(8).toString('hex');
}

export function sanitizeName(name: string): string {
  const base = path.basename(name ?? '').replace(/[^\w .()\[\]-]/g, '_').trim();
  return (base || 'file').slice(0, 120);
}

export function validUploadId(id: string): boolean {
  return UPLOAD_ID_RE.test(id);
}

/** Persist one file of an upload batch; the manifest lands after the last part. */
export function saveUploadFile(uploadId: string, name: string, data: Buffer): UploadFile {
  if (!validUploadId(uploadId)) throw new Error('bad upload id');
  const dir = path.join(uploadsDir, uploadId);
  mkdirSync(dir, { recursive: true });
  const safe = sanitizeName(name);
  const full = path.join(dir, safe);
  writeFileSync(full, data);
  return { name: safe, path: full, size: data.length };
}

export function writeUploadManifest(manifest: UploadManifest): void {
  if (!validUploadId(manifest.id)) throw new Error('bad upload id');
  writeFileSync(path.join(uploadsDir, `${manifest.id}.json`), JSON.stringify(manifest, null, 2));
}

/** Files the bot may touch for an upload id; null when the id is bad or unknown. */
export function readUploadManifest(uploadId: string): UploadFile[] | null {
  if (!validUploadId(uploadId)) return null;
  const file = path.join(uploadsDir, `${uploadId}.json`);
  if (!existsSync(file)) return null;
  try {
    const manifest = JSON.parse(readFileSync(file, 'utf8')) as UploadManifest;
    return Array.isArray(manifest.files) ? manifest.files : [];
  } catch {
    return null;
  }
}

const READ_ROOTS = [botsRoot, officeRoot, artifactsHome, screenshotsDir, uploadsDir];
const MAX_READ_BYTES = 80 * 1024 * 1024;

/**
 * Resolve a client-supplied file path for download. Relative paths resolve against the
 * primary bot workspace (the bot usually reports workspace-relative paths). Only paths
 * inside known output roots — or the bot's own workspace, where it produces its files —
 * may leave the laptop.
 */
export function resolveReadableFile(input: string, primaryWorkspace: string): string | null {
  const raw = String(input ?? '').trim();
  if (!raw || raw.includes('\0')) return null;
  const candidate = path.isAbsolute(raw) ? raw : path.join(primaryWorkspace, raw);
  const resolved = path.resolve(candidate);
  const lower = resolved.toLowerCase();
  const allowed = [...READ_ROOTS, path.resolve(primaryWorkspace)].some((root) => {
    const rootLower = path.resolve(root).toLowerCase();
    return lower === rootLower || lower.startsWith(rootLower + path.sep);
  });
  if (!allowed) return null;
  if (!existsSync(resolved)) return null;
  try {
    const stats = statSync(resolved);
    if (!stats.isFile() || stats.size > MAX_READ_BYTES) return null;
  } catch {
    return null;
  }
  return resolved;
}

const MIME: Record<string, string> = {
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.gif': 'image/gif',
  '.webp': 'image/webp',
  '.pdf': 'application/pdf',
  '.txt': 'text/plain; charset=utf-8',
  '.md': 'text/plain; charset=utf-8',
  '.csv': 'text/csv',
  '.json': 'application/json',
  '.mp4': 'video/mp4',
  '.webm': 'video/webm',
  '.zip': 'application/zip',
};

export function mimeFor(file: string): string {
  return MIME[path.extname(file).toLowerCase()] ?? 'application/octet-stream';
}
