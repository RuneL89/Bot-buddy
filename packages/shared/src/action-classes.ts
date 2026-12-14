import type { ActionClass, Classification } from './types.js';

export interface ClassifyOptions {
  /** True when the target path already exists (host checks the filesystem). */
  existingPath?: boolean;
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

function classifyBash(text: string): Classification {
  const denied = hardDeny(text);
  if (denied) {
    return { actionClass: 'DENY', reason: denied, hardDenyReason: denied };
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
  if (/(autofill|fill_login|fill_form|click|type|select|press|upload)/.test(t)) {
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

function classifyOffice(tool: string, input: Record<string, unknown>, server: string): Classification {
  const t = tool.toLowerCase();
  const commandText = JSON.stringify(input.command ?? input.commandId ?? input.action ?? '').toLowerCase();
  const protectedPath = pathOf(input);
  if (protectedPath && PROTECTED_PATH.test(protectedPath)) {
    return { actionClass: 'DENY', reason: 'protected credential store', hardDenyReason: 'protected credential store' };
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
    return { ...classifyBash(commandOf(input)), server, tool };
  }

  if (lowerTool === 'write' || lowerTool === 'edit' || lowerTool === 'applypatch' || lowerTool === 'multiedit') {
    return { ...classifyWrite(input, opts), server, tool };
  }

  // Grok Bot-style subagents and internal planning tools are part of the harness,
  // not user-visible side effects; their own tool calls are still gated.
  if (lowerTool === 'agent' || lowerTool === 'task') {
    return { actionClass: 'A1', reason: 'subagent / task planning', server, tool };
  }
  if (lowerTool === 'todo' || lowerTool === 'todowrite' || lowerTool === 'todoread' || lowerTool === 'askuserquestion') {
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
  // docs/VAULT_PLAN.md §6.1: request_entry opens an owner-facing capture wait (no secret
  // data involved) — A0 like the tasks server's wait tools. read_entry pulls decrypted
  // secret material (notes/IDs only) into the transcript — a disclosure the owner must
  // approve per call (D-V11). Any other vault tool fails closed at A3.
  if (serverLower.includes('vault')) {
    if (lowerTool === 'request_entry') {
      return { actionClass: 'A0', reason: 'vault capture request (owner-facing wait)', server, tool };
    }
    if (lowerTool === 'read_entry') {
      return { actionClass: 'A3', reason: 'vault secret read into the transcript (carded)', server, tool };
    }
    return { actionClass: 'A3', reason: 'vault tool (uncatalogued)', server, tool };
  }
  if (
    ['pdfcraft', 'photocraft', 'wordcraft', 'deckcraft', 'gridcraft', 'botbuddy-office'].some((s) =>
      serverLower.includes(s),
    )
  ) {
    return { ...classifyOffice(lowerTool, input, serverLower), server, tool };
  }
  if (serverLower.includes('rea')) {
    return { actionClass: 'A2', reason: 'reverse-engineering analysis', server, tool };
  }

  const denied = hardDeny(JSON.stringify(input));
  if (denied) return { actionClass: 'DENY', reason: denied, hardDenyReason: denied, server, tool };

  return { actionClass: 'A3', reason: `unclassified tool ${toolName}`, server, tool };
}
