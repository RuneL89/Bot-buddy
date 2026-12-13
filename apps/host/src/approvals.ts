import { EventEmitter } from 'node:events';
import { createHash } from 'node:crypto';
import { canonicalJson, redactObject } from '@botbuddy/shared';
import type { PolicyEngine, PolicyInput } from './policy.js';
import type { Store } from './store.js';
import { log } from './logger.js';

export interface AuthorizeResult {
  decision: 'allow' | 'deny';
  approvalId?: string;
  reason: string;
  actionClass: string;
}

/** D-V3: only unattended origins carry the 30-minute card clock; chat/phone never expire. */
export const BACKGROUND_ORIGINS = new Set(['background', 'routine', 'trigger']);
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

  async authorize(
    input: PolicyInput & { toolCallId?: string; runId?: string },
  ): Promise<AuthorizeResult> {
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
      const input = JSON.parse(approval.args_redacted_json ?? '{}') as Record<string, unknown>;
      this.store.insertRule({
        scope: 'bot',
        botId: this.botIdForApproval(approval),
        effect: 'allow',
        matchJson: JSON.stringify({ tool: approval.tool_name }),
        label: `Always allow ${approval.tool_name}`,
        source: 'auto',
      });
      void input;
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
