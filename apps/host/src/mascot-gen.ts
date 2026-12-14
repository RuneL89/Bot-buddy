import { randomBytes } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, readFileSync, rmSync, statSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { cacheDir, officeRoot } from './paths.js';
import { log } from './logger.js';
import type { ZcodeRunner } from './runner.js';

/**
 * Custom ArtCraft PhotoCraft Mascot Generator (docs/MULTI_BOT_PLAN.md §4, D-MB-8).
 *
 * Stages `base-buddy-mascot.png` inside `Office\_mascot_gen\<jobId>\` (PhotoCraft's
 * configured automation read/write root), spawns a tightly scoped headless ZCode turn
 * that allows ONLY PhotoCraft MCP tools (blocking Bash/Gmail/Calendar/Browser/Vault/etc.),
 * validates the exported PNG, copies it into preview staging (`cacheDir/mascot-previews`),
 * and removes the temporary Office staging folder.
 */

const PNG_MAGIC = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_AVATAR_BYTES = 5 * 1024 * 1024;
const DEFAULT_MASCOT_TIMEOUT_MS = 240_000;
const JOB_ID_RE = /^[a-f0-9]{16,32}$/;

export const NON_PHOTOCRAFT_DISALLOWED = [
  'Bash',
  'Write',
  'Edit',
  'ApplyPatch',
  'MultiEdit',
  'Agent',
  'Task',
  'NotebookEdit',
  'WebFetch',
  'WebSearch',
  'mcp__botbuddy-gmail',
  'mcp__botbuddy-calendar',
  'mcp__botbuddy-browser',
  'mcp__botbuddy-desktop',
  'mcp__botbuddy-vault',
  'mcp__botbuddy-memory',
  'mcp__botbuddy-tasks',
  'mcp__wordcraft',
  'mcp__gridcraft',
  'mcp__deckcraft',
  'mcp__pdfcraft',
  'mcp__rea',
];

export function mascotPreviewsDir(): string {
  const dir = path.join(cacheDir, 'mascot-previews');
  mkdirSync(dir, { recursive: true });
  return dir;
}

export function validMascotJobId(jobId: string): boolean {
  return JOB_ID_RE.test(jobId);
}

export function previewPathForJob(jobId: string): string | null {
  if (!validMascotJobId(jobId)) return null;
  const full = path.join(mascotPreviewsDir(), `${jobId}.png`);
  return existsSync(full) ? full : null;
}

export function resolveBaseMascotPath(): string {
  const here = path.dirname(fileURLToPath(import.meta.url));
  const candidates = [
    path.resolve(here, '../assets/base-buddy-mascot.png'),
    path.resolve(here, '../../assets/base-buddy-mascot.png'),
    path.resolve(process.cwd(), 'apps/host/assets/base-buddy-mascot.png'),
    path.resolve(process.cwd(), 'assets/base-buddy-mascot.png'),
  ];
  for (const candidate of candidates) {
    if (existsSync(candidate)) return candidate;
  }
  return candidates[0];
}

export function isValidPngFile(filePath: string): boolean {
  if (!existsSync(filePath)) return false;
  try {
    const st = statSync(filePath);
    if (!st.isFile() || st.size < 64 || st.size > MAX_AVATAR_BYTES) return false;
    const buf = readFileSync(filePath);
    return buf.subarray(0, 8).equals(PNG_MAGIC);
  } catch {
    return false;
  }
}

export interface GenerateMascotInput {
  runner: Pick<ZcodeRunner, 'run'>;
  name: string;
  tagline?: string;
  personalityMd: string;
  purposeMd: string;
  mascotBrief?: string;
  tweak?: string;
  model?: string | null;
  timeoutMs?: number;
  baseImagePath?: string;
  stagingRoot?: string;
}

export type GenerateMascotResult =
  | { ok: true; jobId: string; previewPath: string }
  | { ok: false; error: string };

export async function generateCustomMascot(input: GenerateMascotInput): Promise<GenerateMascotResult> {
  const basePath = input.baseImagePath ?? resolveBaseMascotPath();
  if (!isValidPngFile(basePath)) {
    return { ok: false, error: 'base Bot Buddy mascot template image is missing on this host' };
  }

  const jobId = randomBytes(10).toString('hex');
  const stageBase = input.stagingRoot ?? path.join(officeRoot, '_mascot_gen');
  const stageDir = path.join(stageBase, jobId);
  const stageInput = path.join(stageDir, 'base.png');
  const stageOutput = path.join(stageDir, 'avatar.png');
  const relDir = path.relative(officeRoot, stageDir).replace(/\\/g, '/');
  const relInput = `${relDir}/base.png`;
  const relOutput = `${relDir}/avatar.png`;

  mkdirSync(stageDir, { recursive: true });
  copyFileSync(basePath, stageInput);

  const brief = input.mascotBrief?.trim();
  const tweak = input.tweak?.trim();
  const prompt = [
    `You are customizing the Bot Buddy robot mascot in ArtCraft PhotoCraft for a specialist bot named "${input.name}".`,
    input.tagline?.trim() ? `Role tagline: ${input.tagline.trim()}` : '',
    brief ? `Suggested props: ${brief}` : '',
    tweak ? `Owner tweak request (apply clearly): ${tweak}` : '',
    '',
    'Approved personality.md (excerpt):',
    input.personalityMd.slice(0, 1200),
    '',
    'Approved purpose.md (excerpt):',
    input.purposeMd.slice(0, 1200),
    '',
    'Base image geometry (512x512, transparent): head x≈122-390 y≈146-342; eyes at (206,236) and (306,236) r=20; antenna x=256 y=76-158, ball r=18 at y≈94; torso x≈170-342 y≈338-446.',
    'Work FAST and keep reasoning short. Decide the props in one pass, then call tools back-to-back.',
    'Do NOT call command_list, do NOT inspect commands, do NOT use brush tools, and do NOT render previews.',
    'Use at most 6 shape calls in total. Never use Bash or any non-PhotoCraft tool.',
    '',
    'Commands (exact shape):',
    '- mcp__photocraft__command_run {"id":"shape.create","params":{"kind":"ellipse|roundedRect|rect|triangle","rect":[x,y,w,h],"fill":"#RRGGBB","stroke":{"width":2,"color":"#RRGGBB","align":"inside"},"name":"..."}}',
    '- Palette: coral #FF7A59, cyan #4FD1C5, amber #F3C775, navy #1E2538, cream #F6F1E7.',
    '',
    'Steps:',
    `1. mcp__photocraft__doc_open {"path":"${stageInput}"} (relative works too: "${relInput}").`,
    '2. Add the 2-3 props from the brief/tweak (or the most fitting props for this bot) with 3-6 shape.create calls.',
    '   Keep the robot silhouette, cyan eyes, coral smile and the transparent background visible; put props on/around the head or beside the body.',
    `3. mcp__photocraft__doc_export {"path":"${stageOutput}","format":"png"} — that exact absolute path (relative works too: "${relOutput}").`,
    '4. mcp__photocraft__doc_close, then reply one short line naming the props you added.',
  ]
    .filter(Boolean)
    .join('\n');

  const started = Date.now();
  try {
    const result = await input.runner.run({
      runId: `mascot_${jobId}`,
      botId: 'mascot_gen',
      cwd: stageDir,
      prompt,
      mode: 'yolo',
      model: input.model ?? undefined,
      timeoutMs: input.timeoutMs ?? DEFAULT_MASCOT_TIMEOUT_MS,
      disallowedTools: NON_PHOTOCRAFT_DISALLOWED,
      onEvent: () => {
        /* quiet background generation */
      },
    });

    const latencyMs = Date.now() - started;
    if (!isValidPngFile(stageOutput)) {
      const reason = result.timedOut
        ? 'ArtCraft PhotoCraft timed out while generating the mascot'
        : String(result.stderrTail ?? '').trim().slice(-300) || 'ArtCraft PhotoCraft did not produce a valid avatar.png';
      log.warn({ jobId, latencyMs, timedOut: result.timedOut, exitCode: result.exitCode }, 'mascot generation failed');
      return { ok: false, error: reason };
    }

    const previewPath = path.join(mascotPreviewsDir(), `${jobId}.png`);
    copyFileSync(stageOutput, previewPath);
    log.info({ jobId, latencyMs, bytes: statSync(previewPath).size }, 'custom mascot generated');
    return { ok: true, jobId, previewPath };
  } catch (error) {
    const msg = error instanceof Error ? error.message : String(error);
    log.warn({ jobId, error: msg }, 'mascot generation threw');
    return { ok: false, error: msg };
  } finally {
    try {
      rmSync(stageDir, { recursive: true, force: true });
    } catch {
      /* best effort cleanup */
    }
  }
}

/** Promote a wizard preview PNG into the newly created bot's workspace as avatar.png. */
export function commitMascotPreview(jobId: string, workspacePath: string): string | null {
  const preview = previewPathForJob(jobId);
  if (!preview || !isValidPngFile(preview)) return null;
  const target = path.join(workspacePath, 'avatar.png');
  mkdirSync(workspacePath, { recursive: true });
  copyFileSync(preview, target);
  try {
    rmSync(preview, { force: true });
  } catch {
    /* ignore */
  }
  return target;
}
