import { classifyToolCall, normalizeToolName, type Classification, type PolicyDecision } from '@botbuddy/shared';
import type { Store } from './store.js';

export interface PolicyInput {
  toolName: string;
  input: Record<string, unknown>;
  botId: string;
  taskId?: string;
  /** 'phone' = started from a paired device; its cards wait for the owner instead of expiring. */
  origin: 'chat' | 'background' | 'routine' | 'trigger' | 'phone';
  existingPath?: boolean;
  coding?: boolean;
}

interface RuleMatch {
  tool?: string;
  server?: string;
  actionClass?: string;
  pathPrefix?: string;
  domain?: string;
  commandPattern?: string;
  amountMax?: number;
}

const DEFAULTS: Record<string, 'allow' | 'ask'> = {
  A0: 'allow',
  A1: 'allow',
  A2: 'allow',
  A3: 'ask',
  A4: 'ask',
  A5: 'ask',
};

function ruleMatches(
  rule: { match_json: string; expires_at?: string | null },
  input: PolicyInput,
  classification: Classification,
): boolean {
  if (rule.expires_at && Date.parse(rule.expires_at) < Date.now()) return false;
  let match: RuleMatch;
  try {
    match = JSON.parse(rule.match_json) as RuleMatch;
  } catch {
    return false;
  }
  const { server, tool } = normalizeToolName(input.toolName);
  if (match.tool && match.tool !== tool && match.tool !== input.toolName) return false;
  if (match.server && match.server !== server) return false;
  if (match.actionClass && match.actionClass !== classification.actionClass) return false;
  const flat = JSON.stringify(input.input).toLowerCase();
  if (match.pathPrefix) {
    const path = String(input.input.file_path ?? input.input.path ?? '').toLowerCase();
    if (!path.startsWith(match.pathPrefix.toLowerCase())) return false;
  }
  if (match.domain) {
    const url = String(input.input.url ?? input.input.domain ?? '').toLowerCase();
    if (!url.includes(match.domain.toLowerCase())) return false;
  }
  if (match.commandPattern) {
    try {
      if (!new RegExp(match.commandPattern, 'i').test(flat)) return false;
    } catch {
      return false;
    }
  }
  if (typeof match.amountMax === 'number') {
    const amount = Number(input.input.amount ?? input.input.total ?? NaN);
    if (!Number.isFinite(amount) || amount > match.amountMax) return false;
  }
  return true;
}

function riskSummary(input: PolicyInput, classification: Classification): string {
  const { tool } = normalizeToolName(input.toolName);
  const target =
    input.input.url ??
    input.input.path ??
    input.input.file_path ??
    input.input.command ??
    input.input.to ??
    input.input.contact ??
    '';
  const trimmed = String(target).replace(/\s+/g, ' ').slice(0, 160);
  return `${tool}: ${classification.reason}${trimmed ? ` — ${trimmed}` : ''}`;
}

export class PolicyEngine {
  constructor(private readonly store: Store) {}

  evaluate(input: PolicyInput): PolicyDecision {
    const classification = classifyToolCall(input.toolName, input.input, {
      existingPath: input.existingPath,
    });

    if (classification.actionClass === 'DENY') {
      this.store.appendAudit({
        actor: 'bot',
        botId: input.botId,
        taskId: input.taskId,
        toolName: input.toolName,
        actionClass: classification.actionClass,
        decision: 'deny',
        resultSummary: classification.hardDenyReason ?? classification.reason,
      });
      return {
        decision: 'deny',
        actionClass: classification.actionClass,
        reason: classification.hardDenyReason ?? classification.reason,
        hardDenyReason: classification.hardDenyReason,
      };
    }

    // Grok Bot-style tri-state per-tool permission: blocked > needs_approval > always_allow.
    const { server, tool } = normalizeToolName(input.toolName);
    const permission = this.store.resolveToolPermission(server ?? 'local', tool);

    // Autonomy paused (tray toggle / kill hotkey): reads still work, anything that changes
    // state is refused until the owner resumes. Sits above every allow path, but the hard
    // deny list above still takes precedence.
    const autonomyPaused = this.store.getSetting<boolean>('autonomyPaused', false) === true;
    if (autonomyPaused && !['A0', 'A1'].includes(classification.actionClass) && permission !== 'blocked') {
      return {
        decision: 'deny',
        actionClass: classification.actionClass,
        reason: 'autonomy is paused — resume from the tray or Settings to allow writes',
      };
    }

    if (permission === 'blocked') {
      return {
        decision: 'deny',
        actionClass: classification.actionClass,
        reason: `tool permission blocked: ${server ?? ''}/${tool}`,
      };
    }
    if (permission === 'needs_approval') {
      return {
        decision: 'ask',
        actionClass: classification.actionClass,
        reason: `tool permission requires approval: ${server ?? ''}/${tool}`,
      };
    }
    if (permission === 'always_allow' && classification.actionClass !== 'A5') {
      return {
        decision: 'allow',
        actionClass: classification.actionClass,
        reason: `tool permission always_allow: ${server ?? ''}/${tool}`,
      };
    }

    // Grok Bot approval modes. Payments are always carded regardless of mode.
    const mode = this.store.getSetting<string>('approvalMode', 'auto_review');
    if (mode === 'run_everything' && classification.actionClass !== 'A5') {
      return {
        decision: 'allow',
        actionClass: classification.actionClass,
        reason: 'run_everything mode',
      };
    }
    if (mode === 'read_only' && !['A0', 'A1'].includes(classification.actionClass)) {
      return {
        decision: 'deny',
        actionClass: classification.actionClass,
        reason: 'read_only mode: write actions are disabled',
      };
    }

    // Full-auto coding inside the overlay: edits and ordinary commands run,
    // but system paths and security/registry changes still ask, and payments/deny never auto-run.
    if (
      input.coding &&
      ['A1', 'A2', 'A4'].includes(classification.actionClass) &&
      !/(system path|security|permission|registry)/i.test(classification.reason) &&
      !/(c:\\windows|program files|appdata|bcdedit|diskpart|format c:)/i.test(
        JSON.stringify(input.input),
      )
    ) {
      return {
        decision: 'allow',
        actionClass: classification.actionClass,
        reason: `coding mode: ${classification.reason}`,
      };
    }

    const task = input.taskId ? this.store.getTask(input.taskId) : undefined;
    const elevated = task?.autonomy === 'elevated';
    const elevationEligible =
      classification.actionClass === 'A3' ||
      (classification.actionClass === 'A4' &&
        /(office|overwrite|delete|append|edit)/i.test(classification.reason) &&
        !/(registry|security|permission|system)/i.test(classification.reason));

    if (elevated && elevationEligible) {
      return {
        decision: 'allow',
        actionClass: classification.actionClass,
        reason: `per-task elevation: ${classification.reason}`,
      };
    }

    const rules = this.store.listRules(input.botId, input.taskId) as any[];
    const matching = rules
      .filter((rule) => ruleMatches(rule, input, classification))
      .sort((a, b) => {
        const rank = (scope: string) => (scope === 'task' ? 3 : scope === 'bot' ? 2 : 1);
        return rank(b.scope) - rank(a.scope);
      });

    const askRule = matching.find((rule) => rule.effect === 'ask');
    if (askRule) {
      return {
        decision: 'ask',
        actionClass: classification.actionClass,
        reason: `ask-first rule: ${askRule.label}`,
        ruleId: askRule.id,
      };
    }
    const allowRule = matching.find((rule) => rule.effect === 'allow');
    if (allowRule) {
      return {
        decision: 'allow',
        actionClass: classification.actionClass,
        reason: `allow rule: ${allowRule.label}`,
        ruleId: allowRule.id,
      };
    }

    const fallback = DEFAULTS[classification.actionClass] ?? 'ask';
    return {
      decision: fallback,
      actionClass: classification.actionClass,
      reason: classification.reason,
    };
  }

  describe(input: PolicyInput): { classification: Classification; riskSummary: string } {
    const classification = classifyToolCall(input.toolName, input.input, {
      existingPath: input.existingPath,
    });
    return { classification, riskSummary: riskSummary(input, classification) };
  }

  /** Build an always-allow rule from an approved card. */
  alwaysAllowRule(input: {
    botId: string;
    toolName: string;
    classification: Classification;
    rawInput: Record<string, unknown>;
  }): string {
    const { server, tool } = normalizeToolName(input.toolName);
    const match: RuleMatch = { tool, server };
    const domain = input.rawInput.domain ?? input.rawInput.url;
    if (typeof domain === 'string') {
      try {
        match.domain = new URL(domain).hostname;
      } catch {
        match.domain = domain.slice(0, 120);
      }
    }
    const to = input.rawInput.to ?? input.rawInput.contact;
    if (typeof to === 'string') match.commandPattern = to.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    return this.store.insertRule({
      scope: 'bot',
      botId: input.botId,
      effect: 'allow',
      matchJson: JSON.stringify(match),
      label: `Always allow ${tool}${match.domain ? ` on ${match.domain}` : ''}`,
      source: 'auto',
    });
  }
}
