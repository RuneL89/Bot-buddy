import { EventEmitter } from 'node:events';
import { createHash } from 'node:crypto';
import { canonicalJson, normalizeToolName, redactObject } from '@botbuddy/shared';
import type { PolicyEngine, PolicyInput, RuleMatch } from './policy.js';
import type { Store } from './store.js';
import { log } from './logger.js';

export interface AuthorizeResult {
  decision: 'allow' | 'deny';
  approvalId?: string;
  reason: string;
  actionClass: string;
}

export interface AuthorizeInput extends PolicyInput {
  toolCallId?: string;
  runId?: string;
}

const REGEX_META = /[.*+?^${}()|[\]\\]/g;

function escapeRegExp(value: string): string {
  return value.replace(REGEX_META, '\\$&');
}

function firstRecipient(value: unknown): string | undefined {
  if (Array.isArray(value)) {
    for (const item of value) {
      const found = firstRecipient(item);
      if (found) return found;
    }
    return undefined;
  }
  if (typeof value === 'string') {
    const first = value
      .split(/[,;]+/)
      .map((part) => part.trim())
      .find(Boolean);
    if (!first) return undefined;
    const angle = /<([^>]+)>/.exec(first);
    return (angle ? angle[1] : first).trim() || undefined;
  }
  if (value && typeof value === 'object') {
    const record = value as Record<string, unknown>;
    if (typeof record.email === 'string') return firstRecipient(record.email);
    if (typeof record.address === 'string') return firstRecipient(record.address);
  }
  return undefined;
}

function firstFilePath(args: Record<string, unknown>): string | undefined {
  for (const key of ['file_path', 'path', 'filePath', 'target_file']) {
    const value = args[key];
    if (typeof value === 'string' && value.trim()) return value.trim();
  }
  return undefined;
}

function commandString(args: Record<string, unknown>): string | undefined {
  const value = args.command ?? args.cmd ?? args.script;
  if (Array.isArray(value)) {
    const joined = value.join(' ');
    return joined.trim() ? joined : undefined;
  }
  if (typeof value === 'string' && value.trim()) return value;
  return undefined;
}

function hostnameOf(raw: string): string {
  const trimmed = raw.trim();
  try {
    return new URL(trimmed.includes('://') ? trimmed : `https://${trimmed}`).hostname || trimmed.slice(0, 120);
  } catch {
    return trimmed.slice(0, 120);
  }
}

function displayToolName(toolName: string): string {
  const { server, tool } = normalizeToolName(toolName);
  if (!server) return tool || toolName;
  const serverLabel = server.replace(/^botbuddy[-_]/i, '').replace(/[-_]+/g, ' ').trim();
  const toolLabel = tool.replace(/[_]+/g, ' ').trim();
  const combined = `${serverLabel} ${toolLabel}`.trim();
  if (!combined) return toolName;
  return combined.charAt(0).toUpperCase() + combined.slice(1);
}

export interface AlwaysAllowRule {
  match: RuleMatch;
  label: string;
}

/**
 * D-AP-10: "Always allow" is narrow — match the tool plus its derivable target
 * (recipient, file path, URL domain, exact Bash command), falling back to `{ tool }`
 * only when no target exists.
 */
export function alwaysAllowMatch(toolName: string, args: Record<string, unknown>): AlwaysAllowRule {
  const { server, tool } = normalizeToolName(toolName);
  const serverLower = (server ?? '').toLowerCase();
  const toolLower = tool.toLowerCase();
  const display = displayToolName(toolName);

  const isGmail = serverLower.includes('gmail') || toolLower.startsWith('gmail');
  const gmailAction = toolLower.startsWith('gmail') ? toolLower.replace(/^gmail[_-]?/i, '') : toolLower;
  if (isGmail && /^(send|reply|forward)/.test(gmailAction)) {
    const recipient = firstRecipient(args.to) ?? firstRecipient(args.cc);
    if (recipient) {
      return {
        match: { tool: toolName, recipient },
        label: `Always allow ${display}: to ${recipient}`,
      };
    }
  }

  const isCalendar = serverLower.includes('calendar') || toolLower.startsWith('calendar');
  if (isCalendar) {
    const attendee = firstRecipient(args.attendees);
    if (attendee) {
      return {
        match: { tool: toolName, recipient: attendee },
        label: `Always allow ${display}: to ${attendee}`,
      };
    }
  }

  const isBrowser = serverLower.includes('browser') || toolLower.startsWith('browser');
  if (isBrowser) {
    const rawUrl =
      typeof args.url === 'string' && args.url.trim()
        ? args.url
        : typeof args.domain === 'string' && args.domain.trim()
          ? args.domain
          : undefined;
    if (rawUrl) {
      const domain = hostnameOf(rawUrl);
      if (domain) {
        return {
          match: { tool: toolName, domain },
          label: `Always allow ${display} on ${domain}`,
        };
      }
    }
  }

  const filePath = firstFilePath(args);
  if (filePath) {
    return {
      match: { tool: toolName, pathPrefix: filePath },
      label: `Always allow ${display}: ${filePath}`,
    };
  }

  if (toolLower === 'bash' || serverLower === 'bash') {
    const command = commandString(args);
    if (command) {
      const summary = command.replace(/\s+/g, ' ').trim().slice(0, 120);
      return {
        match: { tool: toolName, commandPattern: `^${escapeRegExp(command)}$` },
        label: `Always allow ${display}: ${summary}`,
      };
    }
  }

  return { match: { tool: toolName }, label: `Always allow ${display}` };
}

/** D-V3: only unattended origins carry the 30-minute card clock; chat/phone never expire. */
export const BACKGROUND_ORIGINS = new Set(['background', 'routine', 'trigger']);

/**
 * Task origins whose runs finalize their task when the run ends with no pending wait
 * (executeRun's done/failed write). Every origin a task can carry is in the set — the
 * explicit list (rather than "always finalize") keeps a future origin from being
 * silently auto-finalized. 'phone' was missing until 2026-12-19, which left phone-origin
 * vault-capture tasks running forever after their resumed run ended (found live:
 * task_bc6758cc, the Partioaitta capture, stuck 'running' for days).
 */
export const FINALIZE_ORIGINS = new Set(['chat', 'phone', ...BACKGROUND_ORIGINS]);
const HOOK_WAIT_MS = 80_000;
export const BACKGROUND_TTL_MS = 30 * 60 * 1000;

/**
 * Human title for an approval card (HW-7): the phone renders `title` when present
 * instead of a raw `mcp__botbuddy-shell__run_command`. Mirrors the phone's own
 * `humaniseToolName` semantics — tool words only, capitalised first word ("Run
 * command", "Read page", "Delete file"); no per-tool verb rewriting, and no arg
 * interpolation ("Pay 45,90 €" stays out of scope). `actionClass` is accepted for
 * call-site clarity but the title stays tool-based by design.
 */
export function approvalTitle(toolName: string, _actionClass = ''): string {
  let cleaned = String(toolName ?? '').trim();
  if (cleaned.startsWith('mcp__')) {
    cleaned = cleaned.slice('mcp__'.length);
    const split = cleaned.lastIndexOf('__');
    if (split >= 0) cleaned = cleaned.slice(split + 2);
  }
  const words = cleaned.split(/[_\-. ]+/).filter((word) => word.length > 0);
  if (words.length === 0) return 'Tool';
  const title = words.map((word) => word.toLowerCase()).join(' ');
  return title.charAt(0).toUpperCase() + title.slice(1);
}

export class ApprovalManager {
  private waiters = new Map<string, (status: string) => void>();
  private timedOut = new Set<string>();

  constructor(
    private readonly store: Store,
    private readonly policy: PolicyEngine,
    readonly events: EventEmitter,
  ) {}

  argsHash(input: Record<string, unknown>): string {
    return createHash('sha256').update(canonicalJson(input)).digest('hex');
  }

  async authorize(input: AuthorizeInput): Promise<AuthorizeResult> {
    const decision = this.policy.evaluate(input);
    const described = this.policy.describe(input);
    const hash = this.argsHash(input.input);

    if (decision.decision === 'allow') {
      this.store.appendAudit({
        actor: 'bot',
        botId: input.botId,
        taskId: input.taskId,
        runId: input.runId,
        toolCallId: input.toolCallId,
        toolName: input.toolName,
        actionClass: decision.actionClass,
        decision: 'allow',
        ruleId: decision.ruleId,
        argsHash: hash,
        resultSummary: decision.reason,
      });
      return { decision: 'allow', reason: decision.reason, actionClass: decision.actionClass };
    }

    if (decision.decision === 'deny') {
      return { decision: 'deny', reason: decision.reason, actionClass: decision.actionClass };
    }

    const origin = input.origin;
    const expiresAt = BACKGROUND_ORIGINS.has(origin)
      ? new Date(Date.now() + BACKGROUND_TTL_MS).toISOString()
      : undefined;

    // Grok Bot: a refusal on a local action is final for that task; don't re-ask the same call.
    if (input.runId) {
      const prior = this.store.findDeniedApproval(input.runId, hash);
      if (prior) {
        return {
          decision: 'deny',
          approvalId: prior.id,
          reason: 'already refused for this task; adapt or ask the owner in chat',
          actionClass: decision.actionClass,
        };
      }
    }

    const approval = this.store.createApproval({
      taskId: input.taskId,
      runId: input.runId,
      toolCallId: input.toolCallId,
      toolName: input.toolName,
      actionClass: decision.actionClass,
      argsRedactedJson: JSON.stringify(redactObject(input.input)),
      argsHash: hash,
      riskSummary: described.riskSummary,
      origin,
      expiresAt,
    });

    // HW-7: SSE listeners (phone) get a human title; the DB row keeps its schema.
    this.events.emit('approval.created', { ...approval, title: approvalTitle(input.toolName, decision.actionClass) });
    log.info({ approvalId: approval.id, tool: input.toolName, class: decision.actionClass }, 'approval requested');

    const status = await this.waitFor(approval.id, HOOK_WAIT_MS);
    if (status === 'allowed') {
      return {
        decision: 'allow',
        approvalId: approval.id,
        reason: 'approved by owner',
        actionClass: decision.actionClass,
      };
    }
    if (status === 'denied' || status === 'expired' || status === 'cancelled') {
      return {
        decision: 'deny',
        approvalId: approval.id,
        reason: `owner ${status}`,
        actionClass: decision.actionClass,
      };
    }

    // Hook window elapsed; the card stays open. A later approval triggers a resume run.
    this.timedOut.add(approval.id);
    this.store.appendAudit({
      actor: 'system',
      botId: input.botId,
      taskId: input.taskId,
      runId: input.runId,
      toolName: input.toolName,
      actionClass: decision.actionClass,
      decision: 'ask',
      approvalId: approval.id,
      resultSummary: 'hook wait elapsed; approval pending; task will resume if approved',
    });
    return {
      decision: 'deny',
      approvalId: approval.id,
      reason: 'approval pending — Bot Buddy will resume this task when the owner decides',
      actionClass: decision.actionClass,
    };
  }

  waitFor(id: string, timeoutMs: number): Promise<'allowed' | 'denied' | 'expired' | 'cancelled' | 'timeout'> {
    const current = this.store.getApproval(id);
    if (current && current.status !== 'pending') {
      return Promise.resolve(current.status as 'allowed' | 'denied' | 'expired' | 'cancelled');
    }
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.waiters.delete(id);
        resolve('timeout');
      }, timeoutMs);
      this.waiters.set(id, (status) => {
        clearTimeout(timer);
        this.waiters.delete(id);
        resolve(status as 'allowed' | 'denied' | 'expired' | 'cancelled');
      });
    });
  }

  decide(
    id: string,
    decision: 'allow' | 'deny',
    scope: 'once' | 'always' | 'task',
    reason?: string,
    decidedBy = 'owner',
  ): any {
    const approval = this.store.getApproval(id);
    if (!approval) throw new Error('approval not found');
    if (approval.status !== 'pending') return approval;

    const status = decision === 'allow' ? 'allowed' : 'denied';
    this.store.updateApproval(id, { status, decidedBy, reason, decidedAt: new Date().toISOString() });

    if (decision === 'allow' && scope === 'always') {
      const args = JSON.parse(approval.args_redacted_json ?? '{}') as Record<string, unknown>;
      const { match, label } = alwaysAllowMatch(approval.tool_name, args);
      this.store.insertRule({
        scope: 'bot',
        botId: this.botIdForApproval(approval),
        effect: 'allow',
        matchJson: JSON.stringify(match),
        label,
        source: 'auto',
      });
    }
    if (decision === 'allow' && scope === 'task' && approval.task_id) {
      this.store.updateTask(approval.task_id, { autonomy: 'elevated' });
    }

    this.store.appendAudit({
      actor: 'owner',
      botId: this.botIdForApproval(approval),
      taskId: approval.task_id ?? undefined,
      runId: approval.run_id ?? undefined,
      toolName: approval.tool_name,
      actionClass: approval.action_class,
      decision: status,
      approvalId: id,
      resultSummary: reason ?? `owner ${status} (${scope})`,
    });

    const waiter = this.waiters.get(id);
    if (waiter) waiter(status);
    else if (decision === 'allow' && this.timedOut.has(id)) {
      this.timedOut.delete(id);
      this.events.emit('approval.lateAllow', approval);
    }
    this.events.emit('approval.decided', { ...approval, status, reason });
    return this.store.getApproval(id);
  }

  cancelForTask(taskId: string): void {
    for (const approval of this.store.listApprovals('pending') as any[]) {
      if (approval.task_id === taskId) {
        this.store.updateApproval(approval.id, { status: 'cancelled', reason: 'task cancelled' });
        const waiter = this.waiters.get(approval.id);
        if (waiter) waiter('cancelled');
        this.events.emit('approval.decided', { ...approval, status: 'cancelled' });
      }
    }
  }

  sweep(): void {
    const pending = this.store.listApprovals('pending') as any[];
    for (const approval of pending) {
      if (approval.expires_at && Date.parse(approval.expires_at) < Date.now()) {
        this.store.updateApproval(approval.id, { status: 'expired', reason: 'expired after 30 minutes' });
        const waiter = this.waiters.get(approval.id);
        if (waiter) waiter('expired');
        this.events.emit('approval.decided', { ...approval, status: 'expired' });
        this.store.appendAudit({
          actor: 'system',
          botId: this.botIdForApproval(approval),
          taskId: approval.task_id ?? undefined,
          toolName: approval.tool_name,
          actionClass: approval.action_class,
          decision: 'expired',
          approvalId: approval.id,
          resultSummary: 'background approval expired',
        });
      }
    }
  }

  pendingCount(): number {
    return (this.store.listApprovals('pending') as any[]).length;
  }

  private botIdForApproval(approval: any): string {
    if (approval.run_id) {
      const run = this.store.getRun(approval.run_id);
      if (run?.bot_id) return run.bot_id;
    }
    if (approval.task_id) {
      const task = this.store.getTask(approval.task_id);
      if (task?.bot_id) return task.bot_id;
    }
    return 'primary';
  }
}
