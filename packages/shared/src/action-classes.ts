import type { ActionClass, Classification } from './types.js';

export interface ClassifyOptions {
  /** True when the target path already exists (host checks the filesystem). */
  existingPath?: boolean;
  /** Acting bot's own workspace folder — a free zone when provided. */
  workspacePath?: string;
  /** `Documents\Bot Buddy\Office` — a free zone for office/ArtCraft targets. */
  officeRoot?: string;
  /** Run cwd; relative paths resolve against it. */
  baseDir?: string;
}

interface DenyPattern {
  re: RegExp;
  reason: string;
}

/** The tiny unbypassable deny list. Never overridable by rules or elevation. */
export const HARD_DENY_PATTERNS: DenyPattern[] = [
  { re: /\bformat(?:\.com)?\s+[a-z]:/i, reason: 'disk format' },
  { re: /\bdiskpart\b/i, reason: 'disk partitioning' },
  { re: /\bcipher\s+\/w/i, reason: 'disk wipe' },
  { re: /physicaldrive/i, reason: 'raw disk access' },
  { re: /\bdd\s+if=/i, reason: 'raw disk write' },
  { re: /\breg(?:\.exe)?\s+delete\s+(?:hklm|hkcr|hku|hkcc)\b/i, reason: 'registry destruction' },
  {
    re: /(set-mppreference[^\n]*disable|disableantispyware|disablerealtimemonitoring|tamperprotection)/i,
    reason: 'disabling security software',
  },
  {
    re: /(netsh\s+advfirewall[^\n]*\boff\b|netsh\s+firewall[^\n]*\boff\b)/i,
    reason: 'disabling firewall',
  },
  {
    re: /sc(?:\.exe)?\s+(?:config|stop|delete)\s+(?:windefend|sense|mdcoresvc|securityhealthservice)/i,
    reason: 'disabling security services',
  },
  {
    re: /(curl|invoke-webrequest|iwr|wget|scp|ftp|nc)[^\n]*(provider_config|credential|vault|\.dpapi|password|api[_-]?key)/i,
    reason: 'credential exfiltration',
  },
  {
    re: /(rm\s+-rf\s+\/|(?:rd|rmdir|del|erase)\s+\/s\s+\/q\s+["']?[a-z]:\\?["']?\s*$)/i,
    reason: 'drive wipe',
  },
  {
    re: /(\.zcode[\\/]+v2[\\/]+(provider_config|credentials)\.json|\.dpapi\b)/i,
    reason: 'protected credential store',
  },
];

const A4_COMMAND_PATTERNS: DenyPattern[] = [
  { re: /\b(rm|rmdir|rd|del|erase)\b/i, reason: 'delete' },
  { re: /remove-item/i, reason: 'delete' },
  { re: /\btruncate\b/i, reason: 'truncate' },
  { re: /(?<![0-9])>\s*[^&|]/, reason: 'overwrite via redirect' },
  { re: /git\s+(reset\s+--hard|clean\s+-[a-z]*f|push\s+--force)/i, reason: 'destructive git command' },
  { re: /\b(taskkill|shutdown|bcdedit)\b/i, reason: 'system-critical command' },
  { re: /\breg(?:\.exe)?\s+(add|delete)\b/i, reason: 'registry change' },
  { re: /\bschtasks(?:\.exe)?\s+\/delete\b/i, reason: 'scheduled task deletion' },
  { re: /\bnet(?:\.exe)?\s+user\b/i, reason: 'account change' },
  { re: /\b(icacls|takeown)\b/i, reason: 'permission change' },
  { re: /\b(winget|choco)\s+uninstall\b/i, reason: 'uninstall' },
  { re: /\bmove-item\b|\brename-item\b/i, reason: 'move/rename' },
  {
    re: /(set-content|add-content|out-file|\btee\b|sed\s+-i|writefile)[^\n]*(personality\.md|purpose\.md|agents\.md)/i,
    reason: 'edit bot instructions',
  },
];

/** A4 reasons that are confined to the path targets named in the command. */
const PATH_SCOPED_A4_REASONS = new Set([
  'delete',
  'truncate',
  'overwrite via redirect',
  'move/rename',
  'edit bot instructions',
]);

const BOT_INSTRUCTIONS_PATH =
  /(?:^|[\\/])(personality|purpose)\.md$|(?:^|[\\/])bots[\\/][^\\/]+[\\/]agents\.md$/i;

const READ_ONLY_COMMAND =
  /^\s*(ls|dir|cat|type|get-content|get-childitem|pwd|cd|echo|where|which|whoami|hostname|date|git\s+(status|log|diff|show|branch)|node\s+--version|npm\s+--version|pnpm\s+--version|findstr|select-string|head|tail|wc|measure-object|test-path|resolve-path)\b/i;

const NETWORK_COMMAND = /\b(curl|wget|invoke-webrequest|iwr|invoke-restmethod|ssh|scp|ftp|sftp)\b/i;
const INSTALL_COMMAND = /\b(npm\s+(install|i|add)|pnpm\s+(add|install|i)|yarn\s+add|pip\s+install|winget\s+install|choco\s+install)\b/i;

const SYSTEM_PATH =
  /^(?:[a-z]:\\(?:windows|program files|program files \(x86\)|programdata)(?:\\|$)|[a-z]:\\users\\[^\\]+\\appdata(?:\\|$)|[a-z]:\\?$)/i;

const PROTECTED_PATH = /(\.zcode[\\/]+v2[\\/]+(provider_config|credentials)\.json|\.dpapi\b)/i;

export function normalizeToolName(toolName: string): { server?: string; tool: string } {
  const raw = String(toolName || '');
  if (raw.startsWith('mcp__')) {
    const parts = raw.split('__');
    const server = parts[1];
    const tool = parts.slice(2).join('__') || parts[1] || raw;
    return { server, tool };
  }
  return { tool: raw };
}

// ---- pure path helpers (string-only, no fs, no node:path types in shared) ------------

function normalizeSegments(rest: string): string[] {
  const out: string[] = [];
  for (const seg of rest.split('\\')) {
    if (!seg || seg === '.') continue;
    if (seg === '..') {
      if (out.length) out.pop();
      continue;
    }
    out.push(seg);
  }
  return out;
}

/**
 * Resolve a raw path against `baseDir` and normalise separators, `.`/`..` segments and
 * case into a comparable canonical form. Absolute inputs ignore `baseDir`. Mirrors the
 * shape of `path.win32.resolve` for the drive/UNC/root-relative paths the host sees.
 */
function canonicalPath(raw: string, baseDir?: string): string {
  const win = raw.replace(/\//g, '\\');
  let input = win;
  const isDriveAbs = /^[a-z]:\\/i.test(input);
  const isUnc = input.startsWith('\\\\');
  const isRootRelative = input.startsWith('\\') && !isUnc;
  if (!isDriveAbs && !isUnc && !isRootRelative) {
    if (baseDir) {
      const baseWin = baseDir.replace(/\//g, '\\').replace(/\\+$/, '');
      input = `${baseWin}\\${input}`;
    }
  } else if (isRootRelative && baseDir) {
    const drive = /^([a-z]:)/i.exec(baseDir.replace(/\//g, '\\'))?.[1];
    if (drive) input = `${drive}${input}`;
  }

  const driveMatch = /^([a-z]:)\\?(.*)$/i.exec(input);
  if (driveMatch) {
    const root = `${driveMatch[1].toLowerCase()}:\\`;
    const segs = normalizeSegments(driveMatch[2]);
    return segs.length ? `${root}${segs.join('\\').toLowerCase()}` : root;
  }
  if (isUnc || input.startsWith('\\\\')) {
    const parts = input.slice(2).split('\\').filter(Boolean);
    const server = (parts[0] ?? '').toLowerCase();
    const share = (parts[1] ?? '').toLowerCase();
    const segs = normalizeSegments(parts.slice(2).join('\\'));
    const root = `\\\\${server}\\${share}`;
    return segs.length ? `${root}\\${segs.join('\\').toLowerCase()}` : root;
  }
  if (input.startsWith('\\')) {
    const segs = normalizeSegments(input.slice(1));
    return segs.length ? `\\${segs.join('\\').toLowerCase()}` : '\\';
  }
  const segs = normalizeSegments(input);
  return segs.join('\\').toLowerCase();
}

function isWithinRoot(candidate: string, root: string): boolean {
  if (!candidate || !root) return false;
  if (candidate === root) return true;
  return root.endsWith('\\') ? candidate.startsWith(root) : candidate.startsWith(`${root}\\`);
}

function inFreeZoneWithBase(rawPath: string, opts: ClassifyOptions, baseDir?: string): boolean {
  if (typeof rawPath !== 'string' || !rawPath.trim()) return false;
  const roots = [opts.workspacePath, opts.officeRoot].filter(
    (root): root is string => typeof root === 'string' && root.trim().length > 0,
  );
  if (roots.length === 0) return false;
  const resolved = canonicalPath(rawPath.trim(), baseDir);
  if (!resolved) return false;
  return roots.some((root) => {
    const rootCanon = canonicalPath(root.trim());
    return isWithinRoot(resolved, rootCanon);
  });
}

/** True when `rawPath` (resolved against `baseDir`) lies inside the acting bot's workspace or the office root. */
export function inFreeZone(rawPath: string, opts: ClassifyOptions = {}): boolean {
  return inFreeZoneWithBase(rawPath, opts, opts.baseDir);
}

const DOTDOT_SEGMENT = /(?:^|[\\/\s"'`=;|&<>()])\.\.(?=[\\/\s"'`;|&<>()]|$)/;
const ENV_EXPANSION =
  /%[a-z_][a-z0-9_]*%|\$env:|(?:^|[\s"'`=;|&<>()\/\\])~(?=[\s"'`;|&<>()\/\\]|$)/i;

/** Absolute path tokens embedded anywhere in a command (drive, UNC, or rooted). */
function commandAbsolutePaths(cmd: string): string[] {
  const found = new Set<string>();
  const absRe = /[a-z]:[\\/][^\s"'`;|&<>()]*|\\\\[^\s"'`;|&<>()]+/gi;
  const collectMatches = (text: string) => {
    absRe.lastIndex = 0;
    let match: RegExpExecArray | null;
    while ((match = absRe.exec(text)) !== null) {
      if (match[0]) found.add(match[0]);
    }
  };
  // Quoted values: a fully quoted path may contain spaces and must stay whole.
  const quoteRe = /"([^"]*)"|'([^']*)'/g;
  let quoted: RegExpExecArray | null;
  while ((quoted = quoteRe.exec(cmd)) !== null) {
    const content = (quoted[1] ?? quoted[2] ?? '').trim();
    if (!content) continue;
    if (/^[a-z]:[\\/]/i.test(content) || content.startsWith('\\\\') || content.startsWith('\\')) {
      found.add(content);
    } else {
      collectMatches(content);
    }
  }
  collectMatches(cmd.replace(/"[^"]*"|'[^']*'/g, ' '));
  const unquoted = cmd.replace(/"[^"]*"|'[^']*'/g, ' ');
  for (const part of unquoted.split(/\s+/)) {
    const token = part.replace(/^[()]+|[(),;]+$/g, '');
    if (!token) continue;
    if (token.startsWith('/')) {
      // Single-letter Windows switches (/q, /s, /f) are flags, not POSIX root paths.
      if (/^\/[a-z?]$/i.test(token)) continue;
      found.add(token);
    } else if (token.startsWith('\\') && !token.startsWith('\\\\')) {
      found.add(token);
    }
  }
  return [...found];
}

/**
 * True only when the shell command is confined to a free zone: cwd is inside the free
 * zone, no `..` segments, no escaping env/`~` expansion, every absolute path token
 * resolves inside the roots, and every matched A4 pattern is path-scoped. System-critical,
 * registry, account, permission, uninstall and destructive-git patterns never qualify.
 */
export function shellConfinedToFreeZone(cmd: string, opts: ClassifyOptions = {}): boolean {
  if (!opts.workspacePath && !opts.officeRoot) return false;
  if (!opts.baseDir) return false;
  if (!inFreeZoneWithBase(opts.baseDir, opts)) return false;
  if (DOTDOT_SEGMENT.test(cmd)) return false;
  if (ENV_EXPANSION.test(cmd)) return false;
  for (const token of commandAbsolutePaths(cmd)) {
    if (!inFreeZoneWithBase(token, opts, opts.baseDir)) return false;
  }
  const matched = A4_COMMAND_PATTERNS.filter((pattern) => pattern.re.test(cmd));
  if (matched.length === 0) return false;
  return matched.every((pattern) => PATH_SCOPED_A4_REASONS.has(pattern.reason));
}

function commandOf(input: Record<string, unknown>): string {
  const value = input.command ?? input.cmd ?? input.script ?? '';
  if (Array.isArray(value)) return value.join(' ');
  return typeof value === 'string' ? value : '';
}

function pathOf(input: Record<string, unknown>): string {
  const value = input.file_path ?? input.path ?? input.filePath ?? input.target_file ?? '';
  return typeof value === 'string' ? value : '';
}

function hardDeny(text: string): string | undefined {
  for (const pattern of HARD_DENY_PATTERNS) {
    if (pattern.re.test(text)) return pattern.reason;
  }
  return undefined;
}

function classifyBash(text: string, opts: ClassifyOptions = {}): Classification {
  const denied = hardDeny(text);
  if (denied) {
    return { actionClass: 'DENY', reason: denied, hardDenyReason: denied };
  }
  if (shellConfinedToFreeZone(text, opts)) {
    return { actionClass: 'A2', reason: 'shell in free zone' };
  }
  for (const pattern of A4_COMMAND_PATTERNS) {
    if (pattern.re.test(text)) {
      return { actionClass: 'A4', reason: pattern.reason };
    }
  }
  if (READ_ONLY_COMMAND.test(text)) {
    return { actionClass: 'A1', reason: 'shell read' };
  }
  if (NETWORK_COMMAND.test(text)) {
    return { actionClass: 'A2', reason: 'network access' };
  }
  if (INSTALL_COMMAND.test(text)) {
    return { actionClass: 'A2', reason: 'dependency install' };
  }
  return { actionClass: 'A2', reason: 'shell command' };
}

function classifyWrite(
  input: Record<string, unknown>,
  opts: ClassifyOptions,
): Classification {
  const rawPath = pathOf(input);
  const path = rawPath.replace(/\//g, '\\');
  if (path && PROTECTED_PATH.test(path)) {
    return { actionClass: 'DENY', reason: 'protected credential store', hardDenyReason: 'protected credential store' };
  }
  if (rawPath && inFreeZone(rawPath, opts)) {
    return { actionClass: 'A2', reason: 'write in bot folder' };
  }
  if (path && SYSTEM_PATH.test(path)) {
    return { actionClass: 'A4', reason: 'system path write' };
  }
  if (path && BOT_INSTRUCTIONS_PATH.test(path)) {
    return { actionClass: 'A4', reason: 'edit bot instructions' };
  }
  if (opts.existingPath || input.existing === true) {
    return { actionClass: 'A4', reason: 'overwrite existing file' };
  }
  return { actionClass: 'A2', reason: 'create or edit file' };
}

function classifyGmail(tool: string): Classification {
  const t = tool.toLowerCase();
  if (/^(send|reply|forward)/.test(t)) return { actionClass: 'A3', reason: 'send email' };
  if (/(trash|delete|purge)/.test(t)) return { actionClass: 'A4', reason: 'delete email' };
  if (/(draft|label|archive|mark|modify)/.test(t)) return { actionClass: 'A2', reason: 'email write' };
  return { actionClass: 'A0', reason: 'email read' };
}

function classifyCalendar(tool: string, input: Record<string, unknown>): Classification {
  const t = tool.toLowerCase();
  if (/(delete|remove)/.test(t)) return { actionClass: 'A4', reason: 'delete event' };
  if (/(respond|reply|rsvp)/.test(t)) return { actionClass: 'A3', reason: 'respond to invite' };
  if (/(create|update|insert|patch)/.test(t)) {
    const attendees = input.attendees;
    const hasAttendees = Array.isArray(attendees) ? attendees.length > 0 : Boolean(attendees);
    return hasAttendees
      ? { actionClass: 'A3', reason: 'calendar invite to others' }
      : { actionClass: 'A2', reason: 'personal calendar write' };
  }
  return { actionClass: 'A0', reason: 'calendar read' };
}

function classifyBrowser(tool: string, input: Record<string, unknown>): Classification {
  const t = tool.toLowerCase();
  if (/(pay|purchase|place_order|checkout|submit_payment)/.test(t)) {
    return { actionClass: 'A5', reason: 'payment' };
  }
  if (/(^|_)(upload|submit|send|post|publish|share|comment|tweet)($|_)/.test(t)) {
    return { actionClass: 'A3', reason: 'browser send/upload' };
  }
  if (/(autofill|fill_login|fill_form|click|type|select|press)/.test(t)) {
    return { actionClass: 'A2', reason: 'browser form interaction' };
  }
  if (/(download)/.test(t)) return { actionClass: 'A2', reason: 'browser download' };
  if (/(navigate|open|snapshot|screenshot|read|wait|tabs|handoff)/.test(t)) {
    return { actionClass: 'A0', reason: 'browser read/navigation' };
  }
  return { actionClass: 'A2', reason: 'browser action' };
}

function classifyDesktop(tool: string): Classification {
  const t = tool.toLowerCase();
  if (/(screenshot|list|get|read)/.test(t)) return { actionClass: 'A0', reason: 'desktop observe' };
  if (/(clipboard)/.test(t)) return { actionClass: 'A2', reason: 'clipboard access' };
  if (/(click|type|key|scroll|focus|launch|mouse|drag)/.test(t)) {
    return { actionClass: 'A1', reason: 'desktop input' };
  }
  return { actionClass: 'A2', reason: 'desktop action' };
}

const OFFICE_TARGET_KEYS = [
  'path',
  'file',
  'file_path',
  'source',
  'target',
  'input',
  'output',
  'outputPath',
  'dest',
  'destination',
];

function collectOfficeTargets(input: Record<string, unknown>): string[] {
  const found: string[] = [];
  const addString = (value: string) => {
    const trimmed = value.trim();
    if (!trimmed) return;
    if (/[a-z]:[\\/]/i.test(trimmed)) {
      // A string carrying a Windows drive path may be a plain path or a command/JSON
      // blob with embedded paths; keep the whole string when it is path-shaped and
      // also surface every embedded drive path.
      if (/^[a-z]:[\\/]/i.test(trimmed)) {
        found.push(trimmed);
      } else {
        const re = /[a-z]:[\\/][^"'\r\n,;}\]]*/gi;
        let match: RegExpExecArray | null;
        while ((match = re.exec(trimmed)) !== null) {
          const candidate = match[0].replace(/[\\/]+$/, '');
          if (candidate) found.push(candidate);
        }
      }
    }
  };
  const walk = (value: unknown, depth: number) => {
    if (depth > 6) return;
    if (typeof value === 'string') {
      addString(value);
      return;
    }
    if (Array.isArray(value)) {
      for (const item of value) walk(item, depth + 1);
      return;
    }
    if (value && typeof value === 'object') {
      for (const [key, child] of Object.entries(value as Record<string, unknown>)) {
        if (OFFICE_TARGET_KEYS.includes(key) && typeof child === 'string' && child.trim()) {
          found.push(child.trim());
        }
        walk(child, depth + 1);
      }
    }
  };
  walk(input, 0);
  return Array.from(new Set(found));
}

function classifyOffice(
  tool: string,
  input: Record<string, unknown>,
  server: string,
  opts: ClassifyOptions,
): Classification {
  const t = tool.toLowerCase();
  const commandText = JSON.stringify(input.command ?? input.commandId ?? input.action ?? '').toLowerCase();
  const protectedPath = pathOf(input);
  const targets = collectOfficeTargets(input);
  if (
    (protectedPath && PROTECTED_PATH.test(protectedPath)) ||
    targets.some((target) => PROTECTED_PATH.test(target))
  ) {
    return { actionClass: 'DENY', reason: 'protected credential store', hardDenyReason: 'protected credential store' };
  }
  if (targets.length > 0 && targets.every((target) => inFreeZone(target, opts))) {
    return { actionClass: 'A2', reason: `office write in free zone (${server})` };
  }
  if (/(list|get|read|inspect|status|preview|extract|render|search|query|validate)/.test(t)) {
    return { actionClass: 'A0', reason: `office read (${server})` };
  }
  if (/(delete|remove|overwrite|replace|truncate|clear|merge|split)/.test(commandText)) {
    return { actionClass: 'A4', reason: 'destructive office operation' };
  }
  return { actionClass: 'A2', reason: `office write (${server})` };
}

/**
 * Classify a tool call. Unknown tools are A3 (fail closed): they get a card,
 * never a silent allow.
 */
export function classifyToolCall(
  toolName: string,
  input: Record<string, unknown> = {},
  opts: ClassifyOptions = {},
): Classification {
  const { server, tool } = normalizeToolName(toolName);
  const lowerTool = tool.toLowerCase();
  const serverLower = (server ?? '').toLowerCase();

  if (!tool) return { actionClass: 'A3', reason: 'unknown tool' };

  if (lowerTool === 'bash' || serverLower === 'bash') {
    return { ...classifyBash(commandOf(input), opts), server, tool };
  }

  // D-AP-8: node_repl js is code execution — run its text through the Bash classifier.
  if (serverLower.includes('node_repl') && lowerTool === 'js') {
    const code =
      typeof input.code === 'string'
        ? input.code
        : typeof input.script === 'string'
          ? input.script
          : '';
    const result = classifyBash(code);
    if (result.actionClass === 'DENY' || result.actionClass === 'A4') {
      return { ...result, server, tool };
    }
    return { actionClass: 'A2', reason: 'node repl', server, tool };
  }

  if (lowerTool === 'write' || lowerTool === 'edit' || lowerTool === 'applypatch' || lowerTool === 'multiedit') {
    return { ...classifyWrite(input, opts), server, tool };
  }

  // Grok Bot-style subagents and internal planning tools are part of the harness,
  // not user-visible side effects; their own tool calls are still gated.
  if (lowerTool === 'agent' || lowerTool === 'task') {
    return { actionClass: 'A1', reason: 'subagent / task planning', server, tool };
  }
  if (
    lowerTool === 'todo' ||
    lowerTool === 'todowrite' ||
    lowerTool === 'todoread' ||
    lowerTool === 'askuserquestion' ||
    /^(waitformcpservers|readsessions?|listsessions?)$/.test(lowerTool)
  ) {
    return { actionClass: 'A0', reason: 'harness bookkeeping', server, tool };
  }

  if (/(^|\.)(read|glob|grep|webfetch|websearch|list|search|todo|skill|task)$/.test(lowerTool)) {
    const text = JSON.stringify(input);
    const denied = PROTECTED_PATH.test(text) ? 'protected credential store' : undefined;
    if (denied) return { actionClass: 'DENY', reason: denied, hardDenyReason: denied, server, tool };
    return { actionClass: 'A0', reason: 'read-only tool', server, tool };
  }

  if (serverLower.includes('gmail') || lowerTool.startsWith('gmail')) {
    return { ...classifyGmail(lowerTool), server, tool };
  }
  if (serverLower.includes('calendar') || lowerTool.startsWith('calendar')) {
    return { ...classifyCalendar(lowerTool, input), server, tool };
  }
  if (serverLower.includes('browser') || lowerTool.startsWith('browser')) {
    return { ...classifyBrowser(lowerTool, input), server, tool };
  }
  if (serverLower.includes('desktop') || lowerTool.startsWith('desktop')) {
    return { ...classifyDesktop(lowerTool), server, tool };
  }
  if (serverLower.includes('memory') || serverLower.includes('tasks')) {
    return { actionClass: 'A0', reason: 'bot primitive', server, tool };
  }
  // docs/APPROVAL_POLICY_PLAN.md D-AP-6 (supersedes D-V11): read_entry is a free vault
  // read (A0); uncatalogued vault tools still fail closed at A3. Vault changes/deletes
  // still ask because they stay uncatalogued (A3).
  if (serverLower.includes('vault')) {
    if (lowerTool === 'request_entry') {
      return { actionClass: 'A0', reason: 'vault capture request (owner-facing wait)', server, tool };
    }
    if (lowerTool === 'read_entry') {
      return { actionClass: 'A0', reason: 'vault secret read (free)', server, tool };
    }
    return { actionClass: 'A3', reason: 'vault tool (uncatalogued)', server, tool };
  }
  if (
    ['pdfcraft', 'photocraft', 'wordcraft', 'deckcraft', 'gridcraft', 'botbuddy-office'].some((s) =>
      serverLower.includes(s),
    )
  ) {
    return { ...classifyOffice(lowerTool, input, serverLower, opts), server, tool };
  }
  if (serverLower.includes('rea')) {
    return { actionClass: 'A2', reason: 'reverse-engineering analysis', server, tool };
  }

  const denied = hardDeny(JSON.stringify(input));
  if (denied) return { actionClass: 'DENY', reason: denied, hardDenyReason: denied, server, tool };

  return { actionClass: 'A3', reason: `unclassified tool ${toolName}`, server, tool };
}
