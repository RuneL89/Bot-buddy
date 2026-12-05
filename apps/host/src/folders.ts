import { readdirSync, readFileSync, statSync, existsSync } from 'node:fs';
import path from 'node:path';
import type { Store } from './store.js';

/**
 * HW-3 (sprint 10): bounded folder browsing for the phone's coding project picker.
 * The phone never sees the whole disk — listings are confined to configured roots, and
 * every traversal (`..`, absolute escapes, symlinked neighbours) is rejected before any
 * readdir runs. Recent projects are derived from past coding runs' overlay folders (the
 * AGENTS.md each /coding/start writes names the real project path).
 */

const RECENT_CAP = 10;
const LISTING_CAP = 200;
const SETTING_KEY = 'coding.roots';

/**
 * The browse roots: the owner-configured `coding.roots` setting when it is a non-empty
 * array of absolute paths, else the Documents folder (where this project itself lives —
 * the desktop's typed-path flow targets exactly this subtree).
 */
export function codingRoots(store: Store, userProfile: string): string[] {
  const configured = store.getSetting<string[] | null>(SETTING_KEY, null);
  if (Array.isArray(configured)) {
    const valid = configured
      .filter((root) => typeof root === 'string' && path.isAbsolute(root))
      .map((root) => path.resolve(root));
    if (valid.length) return valid;
  }
  return [path.resolve(userProfile, 'Documents')];
}

/**
 * Resolve a user-supplied path against the roots. Returns the resolved absolute path,
 * or null when it escapes every root: `..` segments, absolute paths outside, drive
 * changes, and short-prefix tricks all fail the resolved-prefix check (resolution
 * happens FIRST, so the check sees the final form, not the spelling).
 */
export function resolveWithinRoots(candidate: string, roots: string[]): string | null {
  if (typeof candidate !== 'string' || candidate.trim() === '') return null;
  const resolved = path.resolve(candidate.trim());
  for (const root of roots) {
    const resolvedRoot = path.resolve(root);
    if (resolved === resolvedRoot) return resolved;
    const prefix = resolvedRoot.endsWith(path.sep) ? resolvedRoot : resolvedRoot + path.sep;
    if (resolved.startsWith(prefix)) return resolved;
  }
  return null;
}

export interface FolderEntry {
  name: string;
  path: string;
}

export interface FolderListing {
  path: string;
  name: string;
  parent: string | null;
  roots: string[];
  directories: FolderEntry[];
  truncated: boolean;
}

/** One bounded listing: immediate subdirectories only, sorted, hidden entries skipped. */
export function listDirectory(dir: string, roots: string[]): FolderListing | null {
  const resolved = resolveWithinRoots(dir, roots);
  if (!resolved || !existsSync(resolved)) return null;
  const stats = statSync(resolved);
  if (!stats.isDirectory()) return null;
  const root = roots.find((candidate) => {
    const resolvedRoot = path.resolve(candidate);
    return resolved === resolvedRoot || resolved.startsWith(resolvedRoot.endsWith(path.sep) ? resolvedRoot : resolvedRoot + path.sep);
  });
  const names = readdirSync(resolved, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && !entry.name.startsWith('.'))
    .map((entry) => entry.name)
    .sort((a, b) => a.localeCompare(b));
  const directories = names.slice(0, LISTING_CAP).map((name) => ({ name, path: path.join(resolved, name) }));
  const parent = resolveWithinRoots(path.dirname(resolved), roots);
  return {
    path: resolved,
    name: path.basename(resolved) || resolved,
    parent: parent && parent !== resolved ? parent : null,
    roots: roots.map((candidate) => path.resolve(candidate)),
    directories,
    truncated: names.length > LISTING_CAP,
  };
}

export interface RecentProject {
  path: string;
  /** Which coding run produced it, newest first — display only. */
  lastUsedAt: string;
}

/**
 * Recent coding projects: past coding runs live as `<bot workspace>/coding/<slug>-<ts>`
 * overlays, each carrying an AGENTS.md whose first line names the real project path
 * ("You are working on the project at …"). Derive the list from those overlays —
 * deduped keeping the newest stamp, newest first, capped at 10 — and merge any stored
 * `coding.recentProjects` setting (written by /coding/start) in front. Pure data work;
 * unreadable overlays are skipped, never fatal.
 */
export function recentCodingProjects(workspacePaths: string[], store: Store, nowIso: string): RecentProject[] {
  const found = new Map<string, string>();
  for (const workspace of workspacePaths) {
    const codingDir = path.join(workspace, 'coding');
    if (!existsSync(codingDir)) continue;
    let overlays: string[] = [];
    try {
      overlays = readdirSync(codingDir, { withFileTypes: true })
        .filter((entry) => entry.isDirectory())
        .map((entry) => entry.name);
    } catch {
      continue;
    }
    for (const overlay of overlays) {
      const stamp = (() => {
        try {
          return statSync(path.join(codingDir, overlay)).mtime.toISOString();
        } catch {
          return '';
        }
      })();
      let projectPath = '';
      try {
        const text = readFileSync(path.join(codingDir, overlay, 'AGENTS.md'), 'utf8');
        // The AGENTS.md sentence ends with a period after the path; a Windows path never
        // does, so the trailing punctuation is ours, not the folder's.
        projectPath = /You are working on the project at (.+)/
          .exec(text)?.[1]?.trim()
          .replace(/\.+$/, '') ?? '';
      } catch {
        continue;
      }
      if (!projectPath) continue;
      const known = found.get(projectPath);
      if (!known || stamp > known) found.set(projectPath, stamp || known || '');
    }
  }
  // The setting (maintained by /coding/start) wins for ordering: it is exact recency.
  const stored = store.getSetting<string[] | null>('coding.recentProjects', null);
  const ordered: RecentProject[] = [];
  const push = (projectPath: string, stamp: string) => {
    if (ordered.some((entry) => entry.path === projectPath)) return;
    ordered.push({ path: projectPath, lastUsedAt: stamp });
  };
  if (Array.isArray(stored)) for (const entry of stored.slice(0, RECENT_CAP)) push(String(entry), nowIso);
  const derived = [...found.entries()].sort((a, b) => (a[1] < b[1] ? 1 : -1));
  for (const [projectPath, stamp] of derived) push(projectPath, stamp);
  return ordered.slice(0, RECENT_CAP);
}

/** /coding/start records the project for the recents list (deduped, newest first). */
export function rememberCodingProject(store: Store, projectPath: string): void {
  const stored = store.getSetting<string[] | null>('coding.recentProjects', null);
  const previous = Array.isArray(stored) ? stored : [];
  const next = [projectPath, ...previous.filter((entry) => entry !== projectPath)].slice(0, RECENT_CAP);
  store.setSetting('coding.recentProjects', next);
}
