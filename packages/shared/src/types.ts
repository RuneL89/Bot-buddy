export type ActionClass = 'A0' | 'A1' | 'A2' | 'A3' | 'A4' | 'A5' | 'DENY';

export type Decision = 'allow' | 'ask' | 'deny';

export type RunMode = 'guarded' | 'build' | 'edit' | 'plan' | 'yolo';

export type TaskStatus =
  | 'created'
  | 'running'
  | 'waiting'
  | 'blocked'
  | 'done'
  | 'failed'
  | 'cancelled'
  | 'interrupted';

export type ApprovalStatus = 'pending' | 'allowed' | 'denied' | 'expired' | 'cancelled';

export type Origin = 'chat' | 'background' | 'routine' | 'trigger';

export interface Classification {
  actionClass: ActionClass;
  reason: string;
  hardDenyReason?: string;
  server?: string;
  tool?: string;
}

export interface PolicyDecision {
  decision: Decision;
  actionClass: ActionClass;
  reason: string;
  hardDenyReason?: string;
  ruleId?: string;
}

export interface RunEventBase {
  v: 1;
  seq: number;
  runId: string;
  ts: string;
}

export type RunEvent = RunEventBase &
  (
    | { type: 'run.started'; botId: string; sessionId?: string; mode: RunMode; cwd: string }
    | { type: 'assistant.delta'; text: string }
    | { type: 'reasoning.delta'; text: string }
    | { type: 'tool.use'; toolCallId: string; name: string; input: unknown }
    | { type: 'tool.result'; toolCallId: string; name?: string; ok: boolean; summary: string }
    | { type: 'usage'; inputTokens?: number; outputTokens?: number; totalTokens?: number }
    | { type: 'status'; message: string }
    | { type: 'error'; code: string; message: string; retryable?: boolean }
    | {
        type: 'run.finished';
        exitCode: number | null;
        sessionId?: string;
        response?: string;
        error?: string;
      }
    | { type: 'unknown'; raw: unknown }
  );

export interface BotRecord {
  id: string;
  slug: string;
  name: string;
  workspacePath: string;
  persona?: string;
  tagline?: string;
  model?: string;
  avatarPath?: string;
  avatarUpdatedAt?: string;
  isPrimary?: boolean;
  disabledTools?: string[];
  createdAt: string;
  archivedAt?: string;
}

export interface BotLastChatSummary {
  sessionId: string;
  title: string;
  messageCount: number;
  lastActiveAt: string;
}

export type BotLiveStatus = 'idle' | 'working' | 'needs_you';

export interface BotSummary {
  id: string;
  slug: string;
  name: string;
  workspace_path: string;
  tagline: string | null;
  model: string | null;
  is_primary: number;
  isPrimary: boolean;
  hasAvatar: boolean;
  avatar_updated_at: string | null;
  avatarUpdatedAt: string | null;
  created_at: string;
  lastChat: BotLastChatSummary | null;
  status: BotLiveStatus;
  pendingCount: number;
}

export interface BotWizardProposal {
  name: string;
  slug: string;
  tagline: string;
  personalityMd: string;
  purposeMd: string;
  recommendedDisabledTools: string[];
  mascotBrief: string;
}

export interface BotFileEntry {
  folder: 'files' | 'outputs';
  name: string;
  relativePath: string;
  size: number;
  mtime: string;
}

export interface SessionRecord {
  id: string;
  botId: string;
  zcodeSessionId?: string;
  title: string;
  status: string;
  createdAt: string;
  lastActiveAt: string;
}

export interface RunRecord {
  id: string;
  sessionId: string;
  botId: string;
  taskId?: string;
  mode: RunMode;
  prompt: string;
  status: 'running' | 'completed' | 'failed' | 'cancelled';
  exitCode?: number;
  startedAt: string;
  endedAt?: string;
  errorCode?: string;
  errorText?: string;
  usageJson?: string;
  pid?: number;
}

export interface ApprovalRecord {
  id: string;
  taskId?: string;
  runId?: string;
  toolCallId?: string;
  toolName: string;
  actionClass: ActionClass;
  argsRedactedJson: string;
  argsHash: string;
  riskSummary: string;
  origin: Origin;
  status: ApprovalStatus;
  decidedBy?: string;
  decidedAt?: string;
  expiresAt?: string;
  reason?: string;
  resumeAttempts: number;
  createdAt: string;
}

export interface RuleRecord {
  id: string;
  scope: 'global' | 'bot' | 'task';
  botId?: string;
  taskId?: string;
  effect: 'allow' | 'ask';
  matchJson: string;
  label: string;
  source: 'user' | 'auto';
  createdAt: string;
  expiresAt?: string;
}

export interface TaskRecord {
  id: string;
  botId: string;
  sessionId?: string;
  parentTaskId?: string;
  title: string;
  goal: string;
  planMd?: string;
  autonomy: 'auto_review' | 'elevated';
  status: TaskStatus;
  origin: Origin;
  createdAt: string;
  updatedAt: string;
  dueAt?: string;
  error?: string;
}

export interface WaitRecord {
  id: string;
  taskId: string;
  stepId?: string;
  kind: string;
  specJson: string;
  status: 'pending' | 'fired' | 'expired' | 'cancelled';
  createdAt: string;
  expiresAt?: string;
  firedAt?: string;
}

export interface AuditEntry {
  id: string;
  ts: string;
  /** D-V14: paired-phone actors are attributed as `phone:<device-id>`. */
  actor: 'owner' | 'bot' | 'routine' | 'system' | `phone:${string}`;
  botId?: string;
  taskId?: string;
  runId?: string;
  toolCallId?: string;
  toolName?: string;
  actionClass?: string;
  decision?: string;
  ruleId?: string;
  approvalId?: string;
  argsHash?: string;
  argsRedactedJson?: string;
  resultSummary?: string;
  durationMs?: number;
}

export interface MemoryRecord {
  id: string;
  botId: string;
  kind: 'fact' | 'preference' | 'contact' | 'procedure';
  content: string;
  source?: string;
  confidence?: number;
  createdAt: string;
  updatedAt: string;
  lastUsedAt?: string;
}

export interface ChatMessage {
  id: string;
  sessionId: string;
  role: 'user' | 'assistant' | 'system';
  content: string;
  createdAt: string;
  runId?: string;
  pending?: boolean;
  /** Owner message parked while a run was active (HW-7; phone shows a queued badge). */
  queued?: boolean;
  /**
   * Computed at read time (HW-7): the row is the host's pending sentinel, not real
   * content. Clients should render it as a waiting shimmer, not the literal text.
   * The stored content is unchanged — the desktop renderer keeps matching its string.
   */
  placeholder?: boolean;
}

export interface HostState {
  ok: boolean;
  version: string;
  bots: BotRecord[];
  activeBotId?: string;
  pendingApprovals: number;
}
