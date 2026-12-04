import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import {
  mimeFor,
  newUploadId,
  readUploadManifest,
  resolveReadableFile,
  sanitizeName,
  saveUploadFile,
  validUploadId,
  writeUploadManifest,
} from '../src/uploads.js';
import { uploadsDir } from '../src/paths.js';

let workspace: string;

beforeEach(() => {
  workspace = mkdtempSync(path.join(os.tmpdir(), 'botbuddy-uploads-'));
  mkdirSync(uploadsDir, { recursive: true });
  mkdirSync(path.join(workspace, 'files'), { recursive: true });
});

afterEach(() => {
  rmSync(workspace, { recursive: true, force: true });
});

describe('uploads', () => {
  it('sanitizes hostile filenames and validates ids', () => {
    expect(sanitizeName('..\\..\\evil.txt')).toBe('evil.txt');
    expect(sanitizeName('my photo (1).jpg')).toBe('my photo (1).jpg');
    expect(validUploadId(newUploadId())).toBe(true);
    expect(validUploadId('../escape')).toBe(false);
  });

  it('saves files and reads the manifest back', () => {
    const id = newUploadId();
    const saved = saveUploadFile(id, 'photo.jpg', Buffer.from('hello image'));
    writeUploadManifest({ id, files: [saved] });
    const files = readUploadManifest(id);
    expect(files).toHaveLength(1);
    expect(files![0].name).toBe('photo.jpg');
    expect(files![0].path.toLowerCase()).toContain('photo.jpg');
    expect(readUploadManifest('nonexistent-id!!')).toBeNull();
    expect(readUploadManifest('ffffffffffffffff')).toBeNull();
  });
});

describe('resolveReadableFile', () => {
  it('allows workspace files and blocks everything outside known roots', () => {
    const inside = path.join(workspace, 'files', 'report.pdf');
    writeFileSync(inside, '%PDF-1.4');
    expect(resolveReadableFile(inside, workspace)).toBe(path.resolve(inside));
    expect(resolveReadableFile('files\\report.pdf', workspace)).toBe(path.resolve(inside));
    expect(resolveReadableFile('..\\..\\Windows\\system32\\config.sam', workspace)).toBeNull();
    expect(resolveReadableFile('C:\\Windows\\win.ini', workspace)).toBeNull();
    expect(resolveReadableFile('', workspace)).toBeNull();
    expect(resolveReadableFile('files\\missing.pdf', workspace)).toBeNull();
  });

  it('maps extensions to mime types', () => {
    expect(mimeFor('a.PNG')).toBe('image/png');
    expect(mimeFor('b.pdf')).toBe('application/pdf');
    expect(mimeFor('c.weird')).toBe('application/octet-stream');
  });
});
