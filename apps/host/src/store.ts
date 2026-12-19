import { createHash, randomUUID } from 'node:crypto';
import { appendFileSync, existsSync, mkdirSync } from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import {
  canonicalJson,
  redactObject,
  type AuditEntry,
  type BotLastChatSummary,
  type BotLiveStatus,
  type BotSummary,
  type ChatMessage,
  type MemoryRecord,
} from '@botbuddy/shared';
import { auditDir, dbPath } from './paths.js';

export function nowIso(): string {
  return new Date().toISOString();
}

export function newId(prefix: string): string {
  return `${prefix}_${randomUUID()}`;
}

/**
 * The visible ack written into a pending assistant row before the CLI's first token
 * (HW-7). /messages marks rows whose content is exactly this as `placeholder: true`
 * instead of having clients string-match the sentinel — but the stored text is kept
 * verbatim so the desktop renderer (which still matches the string) is unaffected.
 */
export const MESSAGE_PLACEHOLDER_TEXT = 'Working on it…';

const SCHEMA = `
PRAGMA journal_mode=WAL;
PRAGMA foreign_keys=ON;
PRAGMA busy_timeout=5000;

CREATE TABLE IF NOT EXISTS schema_migrations (version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL);

CREATE TABLE IF NOT EXISTS bots (
  id TEXT PRIMARY KEY, slug TEXT NOT NULL UNIQUE, name TEXT NOT NULL,
  workspace_path TEXT NOT NULL, persona TEXT, model_label TEXT,
  created_at TEXT NOT NULL, archived_at TEXT
);

CREATE TABLE IF NOT EXISTS bot_capabilities (
  bot_id TEXT NOT NULL, capability TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
  PRIMARY KEY (bot_id, capability)
);

CREATE TABLE IF NOT EXISTS sessions (
  id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, zcode_session_id TEXT, title TEXT,
  status TEXT NOT NULL, created_at TEXT NOT NULL, last_active_at TEXT NOT NULL, digest TEXT
);

CREATE TABLE IF NOT EXISTS messages (
  id TEXT PRIMARY KEY, session_id TEXT NOT NULL, role TEXT NOT NULL,
  content TEXT NOT NULL, created_at TEXT NOT NULL, run_id TEXT, pending INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS runs (
  id TEXT PRIMARY KEY, session_id TEXT NOT NULL, bot_id TEXT NOT NULL, task_id TEXT,
  mode TEXT NOT NULL, prompt TEXT, status TEXT NOT NULL, exit_code INTEGER,
  started_at TEXT NOT NULL, ended_at TEXT, error_code TEXT, error_text TEXT,
  usage_json TEXT, pid INTEGER
);

CREATE TABLE IF NOT EXISTS run_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT, run_id TEXT NOT NULL, seq INTEGER NOT NULL,
  type TEXT NOT NULL, payload_json TEXT NOT NULL, raw TEXT, created_at TEXT NOT NULL,
  UNIQUE (run_id, seq)
);

CREATE TABLE IF NOT EXISTS tasks (
  id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, session_id TEXT, parent_task_id TEXT,
  title TEXT NOT NULL, goal TEXT NOT NULL, plan_md TEXT,
  autonomy TEXT NOT NULL DEFAULT 'auto_review', status TEXT NOT NULL, origin TEXT NOT NULL,
  created_at TEXT NOT NULL, updated_at TEXT NOT NULL, due_at TEXT, error TEXT
);

CREATE TABLE IF NOT EXISTS task_steps (
  id TEXT PRIMARY KEY, task_id TEXT NOT NULL, seq INTEGER NOT NULL, kind TEXT NOT NULL,
  status TEXT NOT NULL, run_id TEXT, wait_id TEXT, instruction TEXT, result_json TEXT,
  started_at TEXT, ended_at TEXT
);

CREATE TABLE IF NOT EXISTS waits (
  id TEXT PRIMARY KEY, task_id TEXT NOT NULL, step_id TEXT, kind TEXT NOT NULL,
  spec_json TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL,
  expires_at TEXT, fired_at TEXT, resume_json TEXT
);

CREATE TABLE IF NOT EXISTS triggers (
  id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, kind TEXT NOT NULL, spec_json TEXT NOT NULL,
  enabled INTEGER NOT NULL DEFAULT 1, secret_ref TEXT, last_fired_at TEXT
);

CREATE TABLE IF NOT EXISTS trigger_events (
  id TEXT PRIMARY KEY, trigger_id TEXT NOT NULL, dedupe_key TEXT NOT NULL,
  payload_json TEXT, created_at TEXT NOT NULL, UNIQUE (trigger_id, dedupe_key)
);

CREATE TABLE IF NOT EXISTS routines (
  id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, name TEXT NOT NULL, trigger_id TEXT,
  instructions TEXT NOT NULL, policy_json TEXT, enabled INTEGER NOT NULL DEFAULT 1,
  consecutive_unopened INTEGER NOT NULL DEFAULT 0, last_run_at TEXT, created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS routine_runs (
  id TEXT PRIMARY KEY, routine_id TEXT NOT NULL, task_id TEXT, status TEXT NOT NULL,
  started_at TEXT NOT NULL, ended_at TEXT, summary TEXT
);

CREATE TABLE IF NOT EXISTS approvals (
  id TEXT PRIMARY KEY, task_id TEXT, run_id TEXT, tool_call_id TEXT, tool_name TEXT NOT NULL,
  action_class TEXT NOT NULL, args_redacted_json TEXT NOT NULL, args_hash TEXT NOT NULL,
  risk_summary TEXT, origin TEXT NOT NULL, status TEXT NOT NULL, decided_by TEXT,
  decided_at TEXT, expires_at TEXT, reason TEXT, resume_attempts INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS rules (
  id TEXT PRIMARY KEY, scope TEXT NOT NULL, bot_id TEXT, task_id TEXT, effect TEXT NOT NULL,
  match_json TEXT NOT NULL, label TEXT NOT NULL, source TEXT NOT NULL,
  created_at TEXT NOT NULL, expires_at TEXT
);

CREATE TABLE IF NOT EXISTS audit_log (
  id TEXT PRIMARY KEY, ts TEXT NOT NULL, actor TEXT NOT NULL, bot_id TEXT, task_id TEXT,
  run_id TEXT, tool_name TEXT, action_class TEXT, decision TEXT, approval_id TEXT,
  body_json TEXT NOT NULL, prev_hash TEXT NOT NULL, hash TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS external_effects (
  id TEXT PRIMARY KEY, task_id TEXT, step_id TEXT, kind TEXT NOT NULL,
  idempotency_key TEXT NOT NULL UNIQUE, request_hash TEXT, result_json TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS memory (
  id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, kind TEXT NOT NULL, content TEXT NOT NULL,
  source TEXT, confidence REAL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
  last_used_at TEXT
);

CREATE TABLE IF NOT EXISTS skills (
  id TEXT PRIMARY KEY, bot_id TEXT, name TEXT NOT NULL, description TEXT,
  body_md TEXT NOT NULL, files_json TEXT, created_at TEXT NOT NULL, updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS playbooks (
  id TEXT PRIMARY KEY, bot_id TEXT NOT NULL, name TEXT NOT NULL, description TEXT,
  steps_json TEXT NOT NULL, policy_json TEXT, created_at TEXT NOT NULL, from_task_id TEXT
);

CREATE TABLE IF NOT EXISTS connectors (
  id TEXT PRIMARY KEY, kind TEXT NOT NULL, email TEXT, auth_mode TEXT, scopes TEXT,
  token_ref TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL, last_sync_at TEXT
);

CREATE TABLE IF NOT EXISTS vault_items (
  id TEXT PRIMARY KEY, kind TEXT NOT NULL, site TEXT, username_hint TEXT, card_brand TEXT,
  card_last4 TEXT, exp_month INTEGER, exp_year INTEGER, holder_name TEXT,
  credential_ref TEXT NOT NULL, created_at TEXT NOT NULL, last_used_at TEXT
);

CREATE TABLE IF NOT EXISTS office_tasks (
  id TEXT PRIMARY KEY, task_id TEXT, slug TEXT NOT NULL, dir TEXT NOT NULL,
  status TEXT NOT NULL, artifacts_json TEXT, created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS artifacts (
  id TEXT PRIMARY KEY, run_id TEXT, task_id TEXT, kind TEXT NOT NULL, path TEXT NOT NULL,
  mime TEXT, bytes INTEGER, created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value_json TEXT NOT NULL, updated_at TEXT NOT NULL);

CREATE TABLE IF NOT EXISTS owner_addresses (
  id TEXT PRIMARY KEY, label TEXT NOT NULL, street TEXT, number TEXT, postal_code TEXT,
  city TEXT, country TEXT, created_at TEXT NOT NULL, updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS devices (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE,
  created_at TEXT NOT NULL, last_seen_at TEXT, revoked_at TEXT
);

CREATE TABLE IF NOT EXISTS process_registry (
  id INTEGER PRIMARY KEY AUTOINCREMENT, run_id TEXT, pid INTEGER NOT NULL, kind TEXT NOT NULL,
  workspace TEXT, started_at TEXT NOT NULL, ended_at TEXT
);
`;

export type RunClassificationLabel = 'answer' | 'progress';

export interface RunClassificationEntry {
  messageId: string;
  label: RunClassificationLabel;
}

export interface RunClassificationRecord {
  labels: RunClassificationEntry[];
  model: string | null;
  createdAt: string;
}

export class Store {
  readonly db: DatabaseSync;
  readonly ftsEnabled: boolean;

  constructor(file = dbPath) {
    this.db = new DatabaseSync(file);
    this.db.exec(SCHEMA);
    this.ftsEnabled = this.initFts();
    const row = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 1').get() as
      | { version: number }
      | undefined;
    if (!row) {
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (1, ?)').run(nowIso());
    }
    const v2 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 2').get() as
      | { version: number }
      | undefined;
    if (!v2) {
      // v2: model selection (per-bot override + per-run record).
      for (const stmt of ['ALTER TABLE bots ADD COLUMN model TEXT', 'ALTER TABLE runs ADD COLUMN model TEXT']) {
        try {
          this.db.exec(stmt);
        } catch {
          /* column already exists */
        }
      }
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (2, ?)').run(nowIso());
    }
    const v3 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 3').get() as
      | { version: number }
      | undefined;
    if (!v3) {
      // v3: mid-execution queued owner messages.
      try {
        this.db.exec('ALTER TABLE messages ADD COLUMN queued INTEGER NOT NULL DEFAULT 0');
      } catch {
        /* column already exists */
      }
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (3, ?)').run(nowIso());
    }
    const v4 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 4').get() as
      | { version: number }
      | undefined;
    if (!v4) {
      // v4: phone-origin tracking — runs started from a paired device keep their origin
      // so the approval policy can extend card lifetimes for remote-started work.
      try {
        this.db.exec('ALTER TABLE runs ADD COLUMN origin TEXT');
      } catch {
        /* column already exists */
      }
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (4, ?)').run(nowIso());
    }
    const v5 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 5').get() as
      | { version: number }
      | undefined;
    if (!v5) {
      // v5: vault manager (docs/VAULT_PLAN.md §3) — a display label + kind-specific
      // non-secret metadata (fields_json) for the unified six-category vault, and the
      // per-bot disabled-tool list the runner passes to --disallowed-tools.
      for (const stmt of [
        'ALTER TABLE vault_items ADD COLUMN label TEXT',
        'ALTER TABLE vault_items ADD COLUMN fields_json TEXT',
        "ALTER TABLE bots ADD COLUMN disabled_tools_json TEXT NOT NULL DEFAULT '[]'",
      ]) {
        try {
          this.db.exec(stmt);
        } catch {
          /* column already exists */
        }
      }
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (5, ?)').run(nowIso());
    }
    const v6 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 6').get() as
      | { version: number }
      | undefined;
    if (!v6) {
      // v6: smart final-answer classification cache (docs/ANSWER_CLASSIFIER_PLAN.md §3.1) —
      // one cached label set per run_id, persisted forever, served free to all clients.
      this.db.exec(`
        CREATE TABLE IF NOT EXISTS run_classifications (
          run_id TEXT PRIMARY KEY,
          labels_json TEXT NOT NULL,
          model TEXT,
          created_at TEXT NOT NULL
        );
      `);
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (6, ?)').run(nowIso());
    }
    const v7 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 7').get() as
      | { version: number }
      | undefined;
    if (!v7) {
      // v7: multi-bot system (docs/MULTI_BOT_PLAN.md §3) — tagline, custom ArtCraft mascot
      // avatar metadata, explicit is_primary marker, and per-session persona_hash for
      // resumed-chat delta updates when personality.md/purpose.md change on disk.
      for (const stmt of [
        'ALTER TABLE bots ADD COLUMN tagline TEXT',
        'ALTER TABLE bots ADD COLUMN avatar_path TEXT',
        'ALTER TABLE bots ADD COLUMN avatar_updated_at TEXT',
        'ALTER TABLE bots ADD COLUMN is_primary INTEGER NOT NULL DEFAULT 0',
        'ALTER TABLE sessions ADD COLUMN persona_hash TEXT',
      ]) {
        try {
          this.db.exec(stmt);
        } catch {
          /* column already exists */
        }
      }
      this.db.exec("UPDATE bots SET is_primary = 1 WHERE slug = 'primary'");
      const hasPrimary = this.db.prepare('SELECT id FROM bots WHERE is_primary = 1 LIMIT 1').get();
      if (!hasPrimary) {
        const oldest = this.db.prepare('SELECT id FROM bots ORDER BY created_at LIMIT 1').get() as
          | { id: string }
          | undefined;
        if (oldest) {
          this.db.prepare('UPDATE bots SET is_primary = 1 WHERE id = ?').run(oldest.id);
        }
      }
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (7, ?)').run(nowIso());
    }
    const v8 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 8').get() as
      | { version: number }
      | undefined;
    if (!v8) {
      // v8: approval-policy relaxation (docs/APPROVAL_POLICY_PLAN.md D-AP-9) — delete every
      // pre-existing auto-created broad allow rule once (incl. the 2026-11-29 "Always allow
      // Bash"); user-authored rules survive. New always-allow cards write narrow auto rules.
      this.db.exec("DELETE FROM rules WHERE source = 'auto'");
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (8, ?)').run(nowIso());
    }
    const v9 = this.db.prepare('SELECT version FROM schema_migrations WHERE version = 9').get() as
      | { version: number }
      | undefined;
    if (!v9) {
      // v9: phone composer Full Access rides on queued messages too — remember the
      // per-message elevation intent until the queue drains into an elevated task/run.
      try {
        this.db.exec('ALTER TABLE messages ADD COLUMN elevated INTEGER NOT NULL DEFAULT 0');
      } catch {
        /* column already exists */
      }
      this.db.prepare('INSERT INTO schema_migrations (version, applied_at) VALUES (9, ?)').run(nowIso());
    }
  }

  private initFts(): boolean {
    try {
      this.db.exec(
        "CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts5(content, content='memory', content_rowid='rowid')",
      );
      return true;
    } catch {
      return false;
    }
  }

  close(): void {
    this.db.close();
  }

  /** A host restart cannot keep child runs alive; mark them for the UI and resume logic. */
  recoverInterrupted(): void {
    const ts = nowIso();
    this.db
      .prepare(
        "UPDATE runs SET status = 'failed', error_code = 'host_restart', error_text = 'host restarted while the run was active', ended_at = ? WHERE status = 'running'",
      )
      .run(ts);
    this.db
      .prepare("UPDATE tasks SET status = 'interrupted', updated_at = ? WHERE status = 'running'")
      .run(ts);
    // HW-6 safety net: elevation is scoped to a live run ("for the next message only").
    // A crash mid-run must never leave a standing bypass behind — every run dies with the
    // host, so no elevated task can have a legitimate reason to survive the restart.
    this.db.prepare("UPDATE tasks SET autonomy = 'auto_review', updated_at = ? WHERE autonomy = 'elevated'").run(ts);
  }

  // ---------- bots ----------
  listBots(): any[] {
    return this.db
      .prepare('SELECT * FROM bots WHERE archived_at IS NULL ORDER BY is_primary DESC, created_at ASC')
      .all();
  }

  getBot(id: string): any {
    return this.db.prepare('SELECT * FROM bots WHERE id = ?').get(id);
  }

  getBotBySlug(slug: string): any {
    return this.db.prepare('SELECT * FROM bots WHERE slug = ?').get(slug);
  }

  /**
   * Enriched bot inventory for Desktop & Phone front pages (docs/MULTI_BOT_PLAN.md §4):
   * primary bot pinned first, specialists ordered by most recent conversation activity DESC
   * (newly created bots without chats sort by created_at DESC).
   */
  listBotSummaries(): BotSummary[] {
    const rows = this.listBots();
    const summaries: BotSummary[] = rows.map((row) => {
      const latestSession = this.db
        .prepare(
          `SELECT s.id, s.title, s.last_active_at,
                  (SELECT COUNT(*) FROM messages m WHERE m.session_id = s.id AND m.role IN ('user', 'assistant')) AS msg_count
           FROM sessions s
           WHERE s.bot_id = ?
           ORDER BY s.last_active_at DESC
           LIMIT 1`,
        )
        .get(row.id) as { id: string; title: string; last_active_at: string; msg_count: number } | undefined;

      const lastChat: BotLastChatSummary | null = latestSession
        ? {
            sessionId: latestSession.id,
            title: latestSession.title || 'New chat',
            messageCount: Number(latestSession.msg_count ?? 0),
            lastActiveAt: latestSession.last_active_at,
          }
        : null;

      const activeRun = this.db
        .prepare("SELECT id FROM runs WHERE bot_id = ? AND status = 'running' LIMIT 1")
        .get(row.id);

      const pendingApprovals = Number(
        (
          this.db
            .prepare(
              `SELECT COUNT(*) AS c FROM approvals a
               LEFT JOIN runs r ON r.id = a.run_id
               LEFT JOIN tasks t ON t.id = a.task_id
               WHERE a.status = 'pending' AND COALESCE(r.bot_id, t.bot_id) = ?`,
            )
            .get(row.id) as { c?: number } | undefined
        )?.c ?? 0,
      );
      const pendingWaits = Number(
        (
          this.db
            .prepare(
              `SELECT COUNT(*) AS c FROM waits w
               JOIN tasks t ON t.id = w.task_id
               WHERE w.status = 'pending' AND w.kind = 'vault_request' AND t.bot_id = ?`,
            )
            .get(row.id) as { c?: number } | undefined
        )?.c ?? 0,
      );
      const pendingCount = pendingApprovals + pendingWaits;
      const status: BotLiveStatus = pendingCount > 0 ? 'needs_you' : activeRun ? 'working' : 'idle';
      const avatarPath = typeof row.avatar_path === 'string' && row.avatar_path ? row.avatar_path : null;
      const hasAvatar = Boolean(avatarPath && existsSync(avatarPath));
      const isPrimary = Boolean(row.is_primary === 1 || row.slug === 'primary');

      return {
        ...row,
        id: row.id,
        slug: row.slug,
        name: row.name,
        workspace_path: row.workspace_path,
        tagline: row.tagline ?? (isPrimary ? 'Your all-purpose teammate' : null),
        model: row.model ?? null,
        is_primary: isPrimary ? 1 : 0,
        isPrimary,
        hasAvatar,
        avatar_updated_at: row.avatar_updated_at ?? null,
        avatarUpdatedAt: row.avatar_updated_at ?? null,
        created_at: row.created_at,
        lastChat,
        status,
        pendingCount,
      };
    });

    summaries.sort((a, b) => {
      if (a.isPrimary !== b.isPrimary) return a.isPrimary ? -1 : 1;
      const aTs = a.lastChat?.lastActiveAt ?? a.created_at;
      const bTs = b.lastChat?.lastActiveAt ?? b.created_at;
      return bTs.localeCompare(aTs);
    });
    return summaries;
  }

  createBot(input: {
    slug: string;
    name: string;
    workspacePath: string;
    persona?: string;
    tagline?: string | null;
    model?: string | null;
    avatarPath?: string | null;
    avatarUpdatedAt?: string | null;
    isPrimary?: boolean;
    disabledTools?: string[];
  }): any {
    const id = newId('bot');
    const isPrimary = input.isPrimary || input.slug === 'primary' ? 1 : 0;
    const disabledToolsJson = JSON.stringify(Array.isArray(input.disabledTools) ? input.disabledTools : []);
    this.db
      .prepare(
        `INSERT INTO bots
         (id, slug, name, workspace_path, persona, tagline, model, avatar_path, avatar_updated_at, is_primary, disabled_tools_json, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      )
      .run(
        id,
        input.slug,
        input.name,
        input.workspacePath,
        input.persona ?? null,
        input.tagline ?? null,
        input.model ?? null,
        input.avatarPath ?? null,
        input.avatarUpdatedAt ?? null,
        isPrimary,
        disabledToolsJson,
        nowIso(),
      );
    return this.getBot(id);
  }

  ensurePrimaryBot(workspacePath: string): any {
    const primary = this.db.prepare('SELECT * FROM bots WHERE is_primary = 1 ORDER BY created_at LIMIT 1').get();
    if (primary) return primary;
    const existing = this.db.prepare('SELECT * FROM bots ORDER BY created_at LIMIT 1').get() as any;
    if (existing) {
      this.db.prepare('UPDATE bots SET is_primary = 1 WHERE id = ?').run(existing.id);
      return this.getBot(existing.id);
    }
    return this.createBot({
      slug: 'primary',
      name: 'Buddy',
      tagline: 'Your all-purpose teammate',
      workspacePath,
      isPrimary: true,
    });
  }

  updateBot(
    id: string,
    patch: {
      name?: string;
      tagline?: string | null;
      model?: string | null;
      avatarPath?: string | null;
      avatarUpdatedAt?: string | null;
    },
  ): any {
    const bot = this.getBot(id);
    if (!bot) return undefined;
    const nextName = patch.name !== undefined ? patch.name : bot.name;
    const nextTagline = patch.tagline !== undefined ? patch.tagline : bot.tagline ?? null;
    const nextModel = patch.model !== undefined ? patch.model : bot.model ?? null;
    const nextAvatarPath = patch.avatarPath !== undefined ? patch.avatarPath : bot.avatar_path ?? null;
    const nextAvatarUpdatedAt =
      patch.avatarUpdatedAt !== undefined ? patch.avatarUpdatedAt : bot.avatar_updated_at ?? null;
    this.db
      .prepare(
        'UPDATE bots SET name = ?, tagline = ?, model = ?, avatar_path = ?, avatar_updated_at = ? WHERE id = ?',
      )
      .run(nextName, nextTagline, nextModel, nextAvatarPath, nextAvatarUpdatedAt, id);
    return this.getBot(id);
  }

  /**
   * Total DB deletion for a specialist bot (D-MB-9). Refuses primary bots.
   * Caller must cancel active runs first and remove the verified PC workspace folder.
   */
  deleteBotCompletely(id: string): boolean {
    const bot = this.getBot(id);
    if (!bot) return false;
    if (bot.is_primary === 1 || bot.slug === 'primary') {
      throw new Error('cannot delete primary bot');
    }
    this.db.prepare('DELETE FROM messages WHERE session_id IN (SELECT id FROM sessions WHERE bot_id = ?)').run(id);
    this.db.prepare('DELETE FROM run_events WHERE run_id IN (SELECT id FROM runs WHERE bot_id = ?)').run(id);
    this.db.prepare('DELETE FROM run_classifications WHERE run_id IN (SELECT id FROM runs WHERE bot_id = ?)').run(id);
    this.db
      .prepare(
        `DELETE FROM approvals WHERE run_id IN (SELECT id FROM runs WHERE bot_id = ?)
         OR task_id IN (SELECT id FROM tasks WHERE bot_id = ?)`,
      )
      .run(id, id);
    this.db.prepare('DELETE FROM waits WHERE task_id IN (SELECT id FROM tasks WHERE bot_id = ?)').run(id);
    this.db.prepare('DELETE FROM routine_runs WHERE routine_id IN (SELECT id FROM routines WHERE bot_id = ?)').run(id);
    this.db.prepare('DELETE FROM routines WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM triggers WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM runs WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM tasks WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM sessions WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM memory WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM skills WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM playbooks WHERE bot_id = ?').run(id);
    this.db.prepare("DELETE FROM rules WHERE scope = 'bot' AND bot_id = ?").run(id);
    this.db.prepare('DELETE FROM bot_capabilities WHERE bot_id = ?').run(id);
    this.db.prepare('DELETE FROM bots WHERE id = ?').run(id);
    return true;
  }

  /** Per-bot disabled tool names (bots.disabled_tools_json, migration v5); always a list. */
  getBotDisabledTools(id: string): string[] {
    const bot = this.getBot(id);
    if (!bot) return [];
    try {
      const parsed = JSON.parse(bot.disabled_tools_json ?? '[]');
      return Array.isArray(parsed) ? parsed.map((entry) => String(entry)) : [];
    } catch {
      return [];
    }
  }

  setBotDisabledTools(id: string, tools: string[]): void {
    this.db.prepare('UPDATE bots SET disabled_tools_json = ? WHERE id = ?').run(JSON.stringify(tools), id);
  }

  // ---------- sessions / messages ----------
  createSession(botId: string, title = 'New chat'): any {
    const id = newId('ses');
    const ts = nowIso();
    this.db
      .prepare(
        'INSERT INTO sessions (id, bot_id, title, status, created_at, last_active_at) VALUES (?, ?, ?, ?, ?, ?)',
      )
      .run(id, botId, title, 'active', ts, ts);
    return this.getSession(id);
  }

  getSession(id: string): any {
    return this.db.prepare('SELECT * FROM sessions WHERE id = ?').get(id);
  }

  listSessions(botId: string): any[] {
    return this.db
      .prepare('SELECT * FROM sessions WHERE bot_id = ? ORDER BY last_active_at DESC LIMIT 50')
      .all(botId);
  }

  updateSession(
    id: string,
    patch: { zcodeSessionId?: string; title?: string; status?: string; personaHash?: string | null },
  ): void {
    const current = this.getSession(id);
    if (!current) return;
    const nextPersonaHash =
      patch.personaHash !== undefined ? patch.personaHash : current.persona_hash ?? null;
    this.db
      .prepare(
        'UPDATE sessions SET zcode_session_id = ?, title = ?, status = ?, persona_hash = ?, last_active_at = ? WHERE id = ?',
      )
      .run(
        patch.zcodeSessionId ?? current.zcode_session_id ?? null,
        patch.title ?? current.title,
        patch.status ?? current.status,
        nextPersonaHash,
        nowIso(),
        id,
      );
  }

  /**
   * HW-2 (sprint 10): owner-initiated chat delete from the phone. Cascade = the session's
   * MESSAGES plus the session row itself. Run rows are deliberately KEPT with their
   * now-dangling session_id: runs are the laptop's activity/audit history (the phone's
   * run cards and the run-sweep logic reference them), and no UI keys off
   * run.session_id resolving to a live session, so the dangling id is tolerated by
   * design. Returns false when the session did not exist.
   */
  deleteSession(id: string): boolean {
    const session = this.getSession(id);
    if (!session) return false;
    this.db.prepare('DELETE FROM messages WHERE session_id = ?').run(id);
    this.db.prepare('DELETE FROM sessions WHERE id = ?').run(id);
    return true;
  }

  insertMessage(input: {
    sessionId: string;
    role: 'user' | 'assistant' | 'system';
    content: string;
    runId?: string;
    pending?: boolean;
    queued?: boolean;
    /** v9: the owner asked for Full Access on this queued send; drain turns it into an elevated task. */
    elevated?: boolean;
  }): ChatMessage {
    const id = newId('msg');
    const ts = nowIso();
    this.db
      .prepare(
        'INSERT INTO messages (id, session_id, role, content, created_at, run_id, pending, queued, elevated) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        id,
        input.sessionId,
        input.role,
        input.content,
        ts,
        input.runId ?? null,
        input.pending ? 1 : 0,
        input.queued ? 1 : 0,
        input.elevated ? 1 : 0,
      );
    return {
      id,
      sessionId: input.sessionId,
      role: input.role,
      content: input.content,
      createdAt: ts,
      runId: input.runId,
      pending: input.pending,
      queued: input.queued,
    };
  }

  updateMessage(id: string, content: string, pending = false): void {
    this.db.prepare('UPDATE messages SET content = ?, pending = ? WHERE id = ?').run(content, pending ? 1 : 0, id);
  }

  listMessages(sessionId: string): ChatMessage[] {
    const rows = this.db
      .prepare('SELECT * FROM messages WHERE session_id = ? ORDER BY rowid ASC')
      .all(sessionId) as any[];
    return rows.map((r) => ({
      id: r.id,
      sessionId: r.session_id,
      role: r.role,
      content: r.content,
      createdAt: r.created_at,
      runId: r.run_id ?? undefined,
      pending: Boolean(r.pending),
      // HW-7: the queued flag was persisted at insert time but never served; the
      // placeholder flag is computed at read time from the sentinel content (the
      // stored text stays verbatim for the desktop renderer's string match).
      queued: Boolean(r.queued),
      placeholder: r.content === MESSAGE_PLACEHOLDER_TEXT,
    }));
  }

  listRunAssistantRows(runId: string): ChatMessage[] {
    const rows = this.db
      .prepare("SELECT * FROM messages WHERE run_id = ? AND role = 'assistant' ORDER BY rowid ASC")
      .all(runId) as any[];
    return rows.map((r) => ({
      id: r.id,
      sessionId: r.session_id,
      role: r.role,
      content: r.content,
      createdAt: r.created_at,
      runId: r.run_id ?? undefined,
      pending: Boolean(r.pending),
      queued: Boolean(r.queued),
      placeholder: r.content === MESSAGE_PLACEHOLDER_TEXT,
    }));
  }

  getRunClassification(runId: string): RunClassificationRecord | undefined {
    const row = this.db
      .prepare('SELECT labels_json, model, created_at FROM run_classifications WHERE run_id = ?')
      .get(runId) as { labels_json: string; model: string | null; created_at: string } | undefined;
    if (!row) return undefined;
    try {
      const parsed = JSON.parse(row.labels_json);
      if (!Array.isArray(parsed)) return undefined;
      const labels: RunClassificationEntry[] = [];
      for (const item of parsed) {
        if (
          !item ||
          typeof item !== 'object' ||
          typeof item.messageId !== 'string' ||
          (item.label !== 'answer' && item.label !== 'progress')
        ) {
          return undefined;
        }
        labels.push({ messageId: item.messageId, label: item.label });
      }
      return {
        labels,
        model: typeof row.model === 'string' ? row.model : null,
        createdAt: row.created_at,
      };
    } catch {
      return undefined;
    }
  }

  saveRunClassification(runId: string, labels: RunClassificationEntry[], model: string | null): void {
    const labelsJson = canonicalJson(labels);
    const ts = nowIso();
    this.db
      .prepare(
        `INSERT INTO run_classifications (run_id, labels_json, model, created_at)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(run_id) DO UPDATE SET
           labels_json = excluded.labels_json,
           model = excluded.model,
           created_at = excluded.created_at`,
      )
      .run(runId, labelsJson, model, ts);
  }

  // ---------- runs / events ----------
  createRun(input: { sessionId: string; botId: string; taskId?: string; mode: string; prompt: string; origin?: string }): any {
    const id = newId('run');
    this.db
      .prepare(
        'INSERT INTO runs (id, session_id, bot_id, task_id, mode, prompt, origin, status, started_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, input.sessionId, input.botId, input.taskId ?? null, input.mode, input.prompt, input.origin ?? null, 'running', nowIso());
    return this.getRun(id);
  }

  getRun(id: string): any {
    return this.db.prepare('SELECT * FROM runs WHERE id = ?').get(id);
  }

  deleteMessage(id: string): void {
    this.db.prepare('DELETE FROM messages WHERE id = ?').run(id);
  }

  findActiveRunForSession(sessionId: string): any {
    return this.db
      .prepare("SELECT * FROM runs WHERE session_id = ? AND status = 'running' ORDER BY started_at DESC LIMIT 1")
      .get(sessionId);
  }

  /** Global single-run serialization (D-MB-11): any active run across all bots. */
  findAnyActiveRun(): any {
    return this.db
      .prepare("SELECT * FROM runs WHERE status = 'running' ORDER BY started_at DESC LIMIT 1")
      .get();
  }

  findActiveRunForBot(botId: string): any {
    return this.db
      .prepare("SELECT * FROM runs WHERE bot_id = ? AND status = 'running' ORDER BY started_at DESC LIMIT 1")
      .get(botId);
  }

  listQueuedMessages(sessionId: string): any[] {
    return this.db
      .prepare('SELECT * FROM messages WHERE session_id = ? AND queued = 1 ORDER BY created_at')
      .all(sessionId);
  }

  /** Oldest queued sessions across all bots for FIFO drain after a global run ends. */
  listQueuedSessionIds(): Array<{ session_id: string; bot_id: string }> {
    return this.db
      .prepare(
        `SELECT m.session_id, s.bot_id, MIN(m.created_at) AS first_at
         FROM messages m
         JOIN sessions s ON s.id = m.session_id
         WHERE m.queued = 1
         GROUP BY m.session_id
         ORDER BY first_at ASC`,
      )
      .all() as Array<{ session_id: string; bot_id: string }>;
  }

  markQueuedMessagesDelivered(sessionId: string): void {
    this.db.prepare('UPDATE messages SET queued = 0 WHERE session_id = ? AND queued = 1').run(sessionId);
  }

  /** Recent run events across all runs (optionally scoped to one bot), newest first. */
  recentRunEvents(limit = 160, botId?: string): any[] {
    if (botId) {
      return this.db
        .prepare(
          `SELECT re.run_id, re.seq, re.type, re.payload_json, re.created_at, r.session_id, r.bot_id, r.mode
           FROM run_events re JOIN runs r ON r.id = re.run_id
           WHERE re.type IN ('tool.use', 'tool.result', 'error') AND r.bot_id = ?
           ORDER BY re.created_at DESC, re.id DESC LIMIT ?`,
        )
        .all(botId, limit);
    }
    return this.db
      .prepare(
        `SELECT re.run_id, re.seq, re.type, re.payload_json, re.created_at, r.session_id, r.bot_id, r.mode
         FROM run_events re JOIN runs r ON r.id = re.run_id
         WHERE re.type IN ('tool.use', 'tool.result', 'error')
         ORDER BY re.created_at DESC, re.id DESC LIMIT ?`,
      )
      .all(limit);
  }

  listTaskRuns(taskId: string): any[] {
    return this.db.prepare('SELECT * FROM runs WHERE task_id = ? ORDER BY started_at DESC LIMIT 50').all(taskId);
  }

  listTaskApprovals(taskId: string): any[] {
    return this.db
      .prepare('SELECT * FROM approvals WHERE task_id = ? ORDER BY created_at DESC LIMIT 50')
      .all(taskId);
  }

  listRunningRunIds(): string[] {
    return (
      this.db.prepare("SELECT id FROM runs WHERE status = 'running'").all() as Array<{ id: string }>
    ).map((row) => row.id);
  }

  /**
   * Finalise runs stuck in `running` (sprint-7 ISSUE-3: a killed/cancelled runner could
   * leave the row un-finalised, and the phone then shows Stop for a dead run). Called at
   * host start — no child process can survive a restart — and usable as a sweep.
   * Returns the ids it finalised.
   */
  failStaleRunningRuns(reason = 'Run was interrupted (host restarted or the process was lost)'): string[] {
    const now = new Date().toISOString();
    const stuck = this.db
      .prepare("SELECT id FROM runs WHERE status = 'running' AND ended_at IS NULL")
      .all() as Array<{ id: string }>;
    for (const { id } of stuck) {
      this.db
        .prepare(
          "UPDATE runs SET status = 'failed', ended_at = ?, error_code = 'interrupted', error_text = ? WHERE id = ?",
        )
        .run(now, reason, id);
    }
    return stuck.map((row) => row.id);
  }

  /** Running rows that carry a spawned pid — the ones a lost process can strand. */
  listRunningRunsWithPid(): Array<{ id: string; session_id: string; pid: number }> {
    return this.db
      .prepare("SELECT id, session_id, pid FROM runs WHERE status = 'running' AND pid IS NOT NULL")
      .all() as Array<{ id: string; session_id: string; pid: number }>;
  }

  /**
   * Sprint-7 ISSUE-3: when a spawned CLI dies without a final event (killed wrapper,
   * orphaned child holding the pipes), its run row stays `running` forever and the phone
   * shows Stop for a dead run. A pid is probed — ESRCH means the process is gone and the
   * row is finalised as cancelled; EPERM means it is alive under another user and left alone.
   * Returns the ids it finalised.
   */
  sweepDeadPidRuns(): string[] {
    const done: string[] = [];
    for (const run of this.listRunningRunsWithPid()) {
      try {
        process.kill(run.pid, 0);
      } catch {
        this.db
          .prepare(
            "UPDATE runs SET status = 'cancelled', ended_at = ?, error_code = 'process_lost', error_text = 'The run process ended without reporting' WHERE id = ?",
          )
          .run(new Date().toISOString(), run.id);
        done.push(run.id);
      }
    }
    return done;
  }

  /** Consistent on-disk backup (includes WAL content). Caller handles rotation. */
  backupTo(file: string): void {
    this.db.exec(`VACUUM INTO '${file.replace(/'/g, "''")}'`);
  }

  updateRun(
    id: string,
    patch: {
      status?: string;
      exitCode?: number | null;
      endedAt?: string;
      errorCode?: string;
      errorText?: string;
      usageJson?: string;
      pid?: number;
      taskId?: string;
      model?: string;
    },
  ): void {
    const current = this.getRun(id);
    if (!current) return;
    this.db
      .prepare(
        'UPDATE runs SET status = ?, exit_code = ?, ended_at = ?, error_code = ?, error_text = ?, usage_json = ?, pid = ?, task_id = ?, model = ? WHERE id = ?',
      )
      .run(
        patch.status ?? current.status,
        patch.exitCode ?? current.exit_code ?? null,
        patch.endedAt ?? current.ended_at ?? null,
        patch.errorCode ?? current.error_code ?? null,
        patch.errorText ?? current.error_text ?? null,
        patch.usageJson ?? current.usage_json ?? null,
        patch.pid ?? current.pid ?? null,
        patch.taskId ?? current.task_id ?? null,
        patch.model ?? current.model ?? null,
        id,
      );
  }

  insertRunEvent(runId: string, seq: number, type: string, payload: unknown): void {
    this.db
      .prepare(
        'INSERT OR REPLACE INTO run_events (run_id, seq, type, payload_json, created_at) VALUES (?, ?, ?, ?, ?)',
      )
      .run(runId, seq, type, JSON.stringify(payload), nowIso());
  }

  listRunEvents(runId: string): any[] {
    return this.db
      .prepare('SELECT * FROM run_events WHERE run_id = ? ORDER BY seq ASC')
      .all(runId);
  }

  // ---------- approvals / rules ----------
  createApproval(input: {
    taskId?: string;
    runId?: string;
    toolCallId?: string;
    toolName: string;
    actionClass: string;
    argsRedactedJson: string;
    argsHash: string;
    riskSummary: string;
    origin: string;
    expiresAt?: string;
  }): any {
    const id = newId('apr');
    this.db
      .prepare(
        'INSERT INTO approvals (id, task_id, run_id, tool_call_id, tool_name, action_class, args_redacted_json, args_hash, risk_summary, origin, status, expires_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        id,
        input.taskId ?? null,
        input.runId ?? null,
        input.toolCallId ?? null,
        input.toolName,
        input.actionClass,
        input.argsRedactedJson,
        input.argsHash,
        input.riskSummary,
        input.origin,
        'pending',
        input.expiresAt ?? null,
        nowIso(),
      );
    return this.getApproval(id);
  }

  getApproval(id: string): any {
    return this.db.prepare('SELECT * FROM approvals WHERE id = ?').get(id);
  }

  listApprovals(status?: string): any[] {
    if (status) {
      return this.db.prepare('SELECT * FROM approvals WHERE status = ? ORDER BY created_at DESC').all(status);
    }
    return this.db.prepare('SELECT * FROM approvals ORDER BY created_at DESC LIMIT 100').all();
  }

  updateApproval(
    id: string,
    patch: { status: string; decidedBy?: string; reason?: string; decidedAt?: string },
  ): void {
    this.db
      .prepare('UPDATE approvals SET status = ?, decided_by = ?, reason = ?, decided_at = ? WHERE id = ?')
      .run(patch.status, patch.decidedBy ?? null, patch.reason ?? null, patch.decidedAt ?? nowIso(), id);
  }

  incrementResume(id: string): void {
    this.db.prepare('UPDATE approvals SET resume_attempts = resume_attempts + 1 WHERE id = ?').run(id);
  }

  findDeniedApproval(runId: string, argsHash: string): any {
    return this.db
      .prepare("SELECT * FROM approvals WHERE run_id = ? AND args_hash = ? AND status = 'denied' ORDER BY created_at DESC LIMIT 1")
      .get(runId, argsHash);
  }

  listRules(botId?: string, taskId?: string): any[] {
    return this.db
      .prepare(
        'SELECT * FROM rules WHERE (scope = ? ) OR (scope = ? AND bot_id = ?) OR (scope = ? AND task_id = ?)',
      )
      .all('global', 'bot', botId ?? '', 'task', taskId ?? '');
  }

  insertRule(input: {
    scope: string;
    botId?: string;
    taskId?: string;
    effect: string;
    matchJson: string;
    label: string;
    source?: string;
    expiresAt?: string;
  }): any {
    const label = input.label.trim().slice(0, 1000);
    const existing = this.db
      .prepare(
        'SELECT id FROM rules WHERE effect = ? AND scope = ? AND IFNULL(bot_id, \'\') = ? AND IFNULL(task_id, \'\') = ? AND match_json = ? ORDER BY created_at LIMIT 1',
      )
      .get(
        input.effect,
        input.scope,
        input.botId ?? '',
        input.taskId ?? '',
        input.matchJson,
      ) as { id: string } | undefined;
    if (existing) return existing.id;

    const peers = this.db
      .prepare(
        'SELECT id FROM rules WHERE effect = ? AND scope = ? AND IFNULL(bot_id, \'\') = ? AND IFNULL(task_id, \'\') = ? ORDER BY created_at ASC',
      )
      .all(input.effect, input.scope, input.botId ?? '', input.taskId ?? '') as Array<{ id: string }>;
    // Grok Bot keeps at most 20 allow and 20 ask-first instructions, evicting the oldest.
    while (peers.length >= 20) {
      const oldest = peers.shift();
      if (oldest) this.db.prepare('DELETE FROM rules WHERE id = ?').run(oldest.id);
    }

    const id = newId('rule');
    this.db
      .prepare(
        'INSERT INTO rules (id, scope, bot_id, task_id, effect, match_json, label, source, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        id,
        input.scope,
        input.botId ?? null,
        input.taskId ?? null,
        input.effect,
        input.matchJson,
        label,
        input.source ?? 'user',
        nowIso(),
        input.expiresAt ?? null,
      );
    return id;
  }

  deleteRule(id: string): void {
    this.db.prepare('DELETE FROM rules WHERE id = ?').run(id);
  }

  getRule(id: string): any {
    return this.db.prepare('SELECT * FROM rules WHERE id = ?').get(id);
  }

  listAllRules(): any[] {
    return this.db.prepare('SELECT * FROM rules ORDER BY created_at DESC').all();
  }

  // ---------- per-tool permissions (Grok Bot tri-state) ----------
  getToolPermissions(): Record<string, string> {
    return this.getSetting<Record<string, string>>('toolPermissions', {});
  }

  setToolPermission(server: string, tool: string, mode: string): void {
    const map = this.getToolPermissions();
    map[`${server}/${tool}`] = mode;
    this.setSetting('toolPermissions', map);
  }

  resolveToolPermission(server: string | undefined, tool: string): string | undefined {
    if (!server) return undefined;
    const map = this.getToolPermissions();
    return (
      map[`${server}/${tool}`] ??
      map[`${server}/*`] ??
      map[`*/${tool}`] ??
      map['*/*'] ??
      undefined
    );
  }

  // ---------- skills ----------
  listSkills(botId?: string): any[] {
    if (botId) {
      return this.db
        .prepare('SELECT * FROM skills WHERE bot_id = ? OR bot_id IS NULL ORDER BY updated_at DESC')
        .all(botId);
    }
    return this.db.prepare('SELECT * FROM skills ORDER BY updated_at DESC').all();
  }

  upsertSkill(input: {
    botId?: string;
    name: string;
    description?: string;
    bodyMd: string;
    filesJson?: string;
  }): any {
    const existing = this.db
      .prepare('SELECT * FROM skills WHERE IFNULL(bot_id, \'\') = ? AND name = ?')
      .get(input.botId ?? '', input.name) as any;
    if (existing) {
      this.db
        .prepare('UPDATE skills SET description = ?, body_md = ?, files_json = ?, updated_at = ? WHERE id = ?')
        .run(input.description ?? null, input.bodyMd, input.filesJson ?? null, nowIso(), existing.id);
      return this.db.prepare('SELECT * FROM skills WHERE id = ?').get(existing.id);
    }
    const id = newId('skill');
    const ts = nowIso();
    this.db
      .prepare(
        'INSERT INTO skills (id, bot_id, name, description, body_md, files_json, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, input.botId ?? null, input.name, input.description ?? null, input.bodyMd, input.filesJson ?? null, ts, ts);
    return this.db.prepare('SELECT * FROM skills WHERE id = ?').get(id);
  }

  deleteSkill(id: string): void {
    this.db.prepare('DELETE FROM skills WHERE id = ?').run(id);
  }

  skillDigest(botId: string, max = 1500): string {
    const rows = this.listSkills(botId);
    let out = '';
    for (const skill of rows) {
      const line = `- ${skill.name}: ${skill.description ?? String(skill.body_md).slice(0, 120)}`;
      if (out.length + line.length > max) break;
      out += `${line}\n`;
    }
    return out.trim();
  }

  // ---------- settings ----------
  getSetting<T = unknown>(key: string, fallback: T): T {
    const row = this.db.prepare('SELECT value_json FROM settings WHERE key = ?').get(key) as
      | { value_json: string }
      | undefined;
    if (!row) return fallback;
    try {
      return JSON.parse(row.value_json) as T;
    } catch {
      return fallback;
    }
  }

  setSetting(key: string, value: unknown): void {
    this.db
      .prepare(
        'INSERT INTO settings (key, value_json, updated_at) VALUES (?, ?, ?) ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at',
      )
      .run(key, JSON.stringify(value), nowIso());
  }

  // ---------- audit ----------
  appendAudit(input: Omit<AuditEntry, 'id' | 'ts'>): AuditEntry {
    const entry: AuditEntry = { id: newId('aud'), ts: nowIso(), ...input };
    const last = this.db.prepare('SELECT hash FROM audit_log ORDER BY rowid DESC LIMIT 1').get() as
      | { hash: string }
      | undefined;
    const prevHash = last?.hash ?? 'GENESIS';
    const bodyJson = canonicalJson(entry);
    const hash = createHash('sha256').update(`${prevHash}\n${bodyJson}`).digest('hex');
    this.db
      .prepare(
        'INSERT INTO audit_log (id, ts, actor, bot_id, task_id, run_id, tool_name, action_class, decision, approval_id, body_json, prev_hash, hash) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        entry.id,
        entry.ts,
        entry.actor,
        entry.botId ?? null,
        entry.taskId ?? null,
        entry.runId ?? null,
        entry.toolName ?? null,
        entry.actionClass ?? null,
        entry.decision ?? null,
        entry.approvalId ?? null,
        bodyJson,
        prevHash,
        hash,
      );
    mkdirSync(auditDir, { recursive: true });
    appendFileSync(
      path.join(auditDir, `audit-${entry.ts.slice(0, 10)}.jsonl`),
      `${JSON.stringify({ ...entry, prevHash, hash })}\n`,
      'utf8',
    );
    return entry;
  }

  verifyAudit(): { ok: boolean; checked: number; brokenAt?: string } {
    const rows = this.db
      .prepare('SELECT id, body_json, prev_hash, hash FROM audit_log ORDER BY rowid ASC')
      .all() as any[];
    let prev = 'GENESIS';
    for (const row of rows) {
      const expected = createHash('sha256').update(`${prev}\n${row.body_json}`).digest('hex');
      if (row.prev_hash !== prev || row.hash !== expected) {
        return { ok: false, checked: rows.length, brokenAt: row.id };
      }
      prev = row.hash;
    }
    return { ok: true, checked: rows.length };
  }

  listAudit(limit = 100): AuditEntry[] {
    const rows = this.db.prepare('SELECT body_json FROM audit_log ORDER BY rowid DESC LIMIT ?').all(limit) as any[];
    // Legacy rows written before the canonicalJson undefined fix can contain literal
    // `undefined` — surface them as unparseable placeholders instead of failing /audit.
    return rows.map((r) => {
      try {
        return JSON.parse(r.body_json) as AuditEntry;
      } catch {
        return {
          id: 'corrupt',
          ts: '',
          actor: 'system',
          decision: 'unknown',
          body_json: r.body_json,
        } as unknown as AuditEntry;
      }
    });
  }

  // ---------- memory ----------
  remember(input: { botId: string; kind: string; content: string; source?: string }): MemoryRecord {
    const id = newId('mem');
    const ts = nowIso();
    this.db
      .prepare(
        'INSERT INTO memory (id, bot_id, kind, content, source, confidence, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, input.botId, input.kind, input.content, input.source ?? null, 0.8, ts, ts);
    if (this.ftsEnabled) {
      try {
        this.db.prepare("INSERT INTO memory_fts (rowid, content) SELECT rowid, content FROM memory WHERE id = ?").run(id);
      } catch {
        /* FTS is best-effort */
      }
    }
    return {
      id,
      botId: input.botId,
      kind: input.kind as MemoryRecord['kind'],
      content: input.content,
      source: input.source,
      createdAt: ts,
      updatedAt: ts,
    };
  }

  recall(botId: string, query: string, limit = 8): MemoryRecord[] {
    let rows: any[];
    if (this.ftsEnabled && query.trim()) {
      try {
        rows = this.db
          .prepare(
            'SELECT m.* FROM memory m JOIN memory_fts f ON f.rowid = m.rowid WHERE m.bot_id = ? AND memory_fts MATCH ? ORDER BY rank LIMIT ?',
          )
          .all(botId, query.replace(/[^\w\s]/g, ' ').trim() || query, limit);
      } catch {
        rows = this.db
          .prepare('SELECT * FROM memory WHERE bot_id = ? AND content LIKE ? ORDER BY updated_at DESC LIMIT ?')
          .all(botId, `%${query}%`, limit);
      }
    } else {
      rows = this.db
        .prepare('SELECT * FROM memory WHERE bot_id = ? AND content LIKE ? ORDER BY updated_at DESC LIMIT ?')
        .all(botId, `%${query}%`, limit);
    }
    return rows.map((r) => ({
      id: r.id,
      botId: r.bot_id,
      kind: r.kind,
      content: r.content,
      source: r.source ?? undefined,
      confidence: r.confidence ?? undefined,
      createdAt: r.created_at,
      updatedAt: r.updated_at,
      lastUsedAt: r.last_used_at ?? undefined,
    }));
  }

  listMemory(botId: string): MemoryRecord[] {
    return this.recall(botId, '');
  }

  forgetMemory(id: string): void {
    this.db.prepare('DELETE FROM memory WHERE id = ?').run(id);
  }

  memoryDigest(botId: string, max = 1200): string {
    const rows = this.db
      .prepare('SELECT kind, content FROM memory WHERE bot_id = ? ORDER BY updated_at DESC LIMIT 30')
      .all(botId) as any[];
    let out = '';
    for (const row of rows) {
      const line = `- (${row.kind}) ${row.content}`;
      if (out.length + line.length > max) break;
      out += `${line}\n`;
    }
    return out.trim();
  }

  addressesDigest(max = 800): string {
    let out = '';
    for (const row of this.listOwnerAddresses()) {
      const street = [row.street, row.number].map((v) => String(v ?? '').trim()).filter(Boolean).join(' ');
      const parts = [street, row.postal_code, row.city, row.country]
        .map((v) => String(v ?? '').trim())
        .filter(Boolean);
      if (!parts.length) continue;
      const line = `- ${row.label}: ${parts.join(', ')}`;
      if (out.length + line.length > max) break;
      out += `${line}\n`;
    }
    return out.trim();
  }

  // ---------- tasks / waits ----------
  createTask(input: {
    botId: string;
    sessionId?: string;
    title: string;
    goal: string;
    origin: string;
    autonomy?: string;
  }): any {
    const id = newId('task');
    const ts = nowIso();
    this.db
      .prepare(
        'INSERT INTO tasks (id, bot_id, session_id, title, goal, autonomy, status, origin, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        id,
        input.botId,
        input.sessionId ?? null,
        input.title,
        input.goal,
        input.autonomy ?? 'auto_review',
        'created',
        input.origin,
        ts,
        ts,
      );
    return this.getTask(id);
  }

  getTask(id: string): any {
    return this.db.prepare('SELECT * FROM tasks WHERE id = ?').get(id);
  }

  updateTask(id: string, patch: { status?: string; planMd?: string; autonomy?: string; error?: string; sessionId?: string }): void {
    const cur = this.getTask(id);
    if (!cur) return;
    this.db
      .prepare('UPDATE tasks SET status = ?, plan_md = ?, autonomy = ?, error = ?, session_id = ?, updated_at = ? WHERE id = ?')
      .run(
        patch.status ?? cur.status,
        patch.planMd ?? cur.plan_md ?? null,
        patch.autonomy ?? cur.autonomy,
        patch.error ?? cur.error ?? null,
        patch.sessionId ?? cur.session_id ?? null,
        nowIso(),
        id,
      );
  }

  listTasks(botId?: string): any[] {
    if (botId) return this.db.prepare('SELECT * FROM tasks WHERE bot_id = ? ORDER BY updated_at DESC LIMIT 100').all(botId);
    return this.db.prepare('SELECT * FROM tasks ORDER BY updated_at DESC LIMIT 100').all();
  }

  createWait(input: { taskId: string; kind: string; spec: unknown; expiresAt?: string; resume?: unknown }): any {
    const id = newId('wait');
    this.db
      .prepare(
        'INSERT INTO waits (id, task_id, kind, spec_json, status, created_at, expires_at, resume_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, input.taskId, input.kind, JSON.stringify(input.spec), 'pending', nowIso(), input.expiresAt ?? null, input.resume ? JSON.stringify(input.resume) : null);
    return this.db.prepare('SELECT * FROM waits WHERE id = ?').get(id);
  }

  listPendingWaits(): any[] {
    return this.db.prepare("SELECT * FROM waits WHERE status = 'pending' ORDER BY created_at").all();
  }

  listTaskWaits(taskId: string): any[] {
    return this.db.prepare('SELECT * FROM waits WHERE task_id = ? ORDER BY created_at').all(taskId);
  }

  getWait(id: string): any {
    return this.db.prepare('SELECT * FROM waits WHERE id = ?').get(id);
  }

  insertPlaybook(input: {
    botId: string;
    name: string;
    description?: string;
    stepsJson: string;
    fromTaskId?: string;
  }): string {
    const id = newId('pb');
    this.db
      .prepare(
        'INSERT INTO playbooks (id, bot_id, name, description, steps_json, created_at, from_task_id) VALUES (?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, input.botId, input.name, input.description ?? null, input.stepsJson, nowIso(), input.fromTaskId ?? null);
    return id;
  }

  listPlaybooks(botId: string): any[] {
    return this.db.prepare('SELECT * FROM playbooks WHERE bot_id = ? ORDER BY created_at DESC').all(botId);
  }

  // ---------- routines ----------
  createRoutine(input: {
    botId: string;
    name: string;
    cron: string;
    timezone: string;
    instructions: string;
    nextRunAt?: string;
    timing?: string;
    window?: { earlyMinutes: number; lateMinutes: number };
  }): any {
    const triggerId = newId('trg');
    const routineId = newId('rtn');
    this.db
      .prepare(
        'INSERT INTO triggers (id, bot_id, kind, spec_json, enabled) VALUES (?, ?, ?, ?, 1)',
      )
      .run(
        triggerId,
        input.botId,
        'cron',
        JSON.stringify({
          cron: input.cron,
          timezone: input.timezone,
          nextRunAt: input.nextRunAt ?? null,
          timing: input.timing ?? 'exact',
          window: input.window ?? { earlyMinutes: 0, lateMinutes: 0 },
        }),
      );
    this.db
      .prepare(
        'INSERT INTO routines (id, bot_id, name, trigger_id, instructions, enabled, created_at) VALUES (?, ?, ?, ?, ?, 1, ?)',
      )
      .run(routineId, input.botId, input.name, triggerId, input.instructions, nowIso());
    return this.getRoutine(routineId);
  }

  getRoutine(id: string): any {
    return this.db
      .prepare(
        'SELECT r.*, t.spec_json, t.enabled AS trigger_enabled FROM routines r LEFT JOIN triggers t ON t.id = r.trigger_id WHERE r.id = ?',
      )
      .get(id);
  }

  createWebhookRoutine(input: {
    botId: string;
    name: string;
    instructions: string;
  }): { routine: any; token: string } {
    const token = `${randomUUID()}${randomUUID()}`.replace(/-/g, '');
    const tokenHash = createHash('sha256').update(token).digest('hex');
    const triggerId = newId('trg');
    const routineId = newId('rtn');
    this.db
      .prepare('INSERT INTO triggers (id, bot_id, kind, spec_json, enabled) VALUES (?, ?, ?, ?, 1)')
      .run(triggerId, input.botId, 'webhook', JSON.stringify({ tokenHash }));
    this.db
      .prepare(
        'INSERT INTO routines (id, bot_id, name, trigger_id, instructions, enabled, created_at) VALUES (?, ?, ?, ?, ?, 1, ?)',
      )
      .run(routineId, input.botId, input.name, triggerId, input.instructions, nowIso());
    return { routine: this.getRoutine(routineId), token };
  }

  findRoutineByToken(token: string): any | undefined {
    const hash = createHash('sha256').update(token).digest('hex');
    for (const routine of this.listRoutines()) {
      let spec: any = {};
      try {
        spec = JSON.parse(routine.spec_json ?? '{}');
      } catch {
        spec = {};
      }
      if (routine.trigger_kind === 'webhook' && spec.tokenHash === hash) return routine;
    }
    return undefined;
  }

  /** Routines whose trigger matches an emitted MCP/event-source event. */
  routinesForEvent(source: string, event: string): any[] {
    return this.listRoutines().filter((routine) => {
      if (routine.trigger_kind !== 'mcpEvent' && routine.trigger_kind !== 'event_source') return false;
      let spec: any = {};
      try {
        spec = JSON.parse(routine.spec_json ?? '{}');
      } catch {
        spec = {};
      }
      if (spec.server && spec.server !== source) return false;
      return !spec.event || spec.event === event;
    });
  }

  /** Routines whose email trigger (from-contains / subject-contains) matches a message. */
  routinesForEmailTrigger(from: string, subject: string): any[] {
    const fromLower = String(from ?? '').toLowerCase();
    const subjectLower = String(subject ?? '').toLowerCase();
    return this.listRoutines().filter((routine) => {
      if (routine.trigger_kind !== 'email' && routine.trigger_kind !== 'gmail') return false;
      let spec: any = {};
      try {
        spec = JSON.parse(routine.spec_json ?? '{}');
      } catch {
        spec = {};
      }
      if (spec.from && !fromLower.includes(String(spec.from).toLowerCase())) return false;
      if (spec.subjectContains && !subjectLower.includes(String(spec.subjectContains).toLowerCase())) return false;
      return true;
    });
  }

  createTriggeredRoutine(input: {
    botId: string;
    name: string;
    instructions: string;
    triggerKind: string;
    triggerSpec: unknown;
  }): any {
    const triggerId = newId('trg');
    const routineId = newId('rtn');
    this.db
      .prepare('INSERT INTO triggers (id, bot_id, kind, spec_json, enabled) VALUES (?, ?, ?, ?, 1)')
      .run(triggerId, input.botId, input.triggerKind, JSON.stringify(input.triggerSpec));
    this.db
      .prepare(
        'INSERT INTO routines (id, bot_id, name, trigger_id, instructions, enabled, created_at) VALUES (?, ?, ?, ?, ?, 1, ?)',
      )
      .run(routineId, input.botId, input.name, triggerId, input.instructions, nowIso());
    return this.getRoutine(routineId);
  }

  listRoutines(botId?: string): any[] {
    const sql =
      'SELECT r.*, t.spec_json, t.kind AS trigger_kind FROM routines r LEFT JOIN triggers t ON t.id = r.trigger_id' +
      (botId ? ' WHERE r.bot_id = ?' : '') +
      ' ORDER BY r.created_at DESC';
    return (botId ? this.db.prepare(sql).all(botId) : this.db.prepare(sql).all()) as any[];
  }

  updateRoutineTrigger(id: string, spec: unknown): void {
    const routine = this.getRoutine(id);
    if (!routine?.trigger_id) return;
    this.db.prepare('UPDATE triggers SET spec_json = ? WHERE id = ?').run(JSON.stringify(spec), routine.trigger_id);
  }

  setRoutineEnabled(id: string, enabled: boolean): void {
    this.db.prepare('UPDATE routines SET enabled = ? WHERE id = ?').run(enabled ? 1 : 0, id);
    const routine = this.getRoutine(id);
    if (routine?.trigger_id) {
      this.db.prepare('UPDATE triggers SET enabled = ? WHERE id = ?').run(enabled ? 1 : 0, routine.trigger_id);
    }
  }

  setRoutineBot(id: string, botId: string): void {
    this.db.prepare('UPDATE routines SET bot_id = ? WHERE id = ?').run(botId, id);
    const routine = this.getRoutine(id);
    if (routine?.trigger_id) {
      this.db.prepare('UPDATE triggers SET bot_id = ? WHERE id = ?').run(botId, routine.trigger_id);
    }
  }

  recordRoutineRun(routineId: string, taskId: string | null, status: string, summary?: string): string {
    const id = newId('rr');
    this.db
      .prepare(
        'INSERT INTO routine_runs (id, routine_id, task_id, status, started_at, ended_at, summary) VALUES (?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, routineId, taskId, status, nowIso(), nowIso(), summary ?? null);
    this.db
      .prepare('UPDATE routines SET last_run_at = ?, consecutive_unopened = consecutive_unopened + ? WHERE id = ?')
      .run(nowIso(), status === 'done' ? 1 : 0, routineId);
    return id;
  }

  /** Last assistant message of a session — the briefing summary for routine notifications. */
  lastAssistantMessage(sessionId: string): string {
    const row = this.db
      .prepare(
        "SELECT content FROM messages WHERE session_id = ? AND role = 'assistant' AND pending = 0 ORDER BY rowid DESC LIMIT 1",
      )
      .get(sessionId) as { content?: string } | undefined;
    return String(row?.content ?? '');
  }

  markRoutineOpened(id: string): void {
    this.db.prepare('UPDATE routines SET consecutive_unopened = 0 WHERE id = ?').run(id);
  }

  listRoutineRuns(routineId: string): any[] {
    return this.db
      .prepare('SELECT * FROM routine_runs WHERE routine_id = ? ORDER BY started_at DESC LIMIT 30')
      .all(routineId);
  }

  /**
   * HW-2 (sprint 10): owner-initiated routine delete. Removes the routine row, its
   * trigger (cron/webhook/email — the token hash dies with it) and its run history.
   * Pending waits on the routine's past-run tasks are expired so a deleted routine can
   * never fire a resume; already-running runs of those tasks are left alone (deleting a
   * routine is not a kill switch — /runs/:id/cancel stays the explicit stop). Returns
   * false when the routine did not exist.
   */
  deleteRoutine(id: string): boolean {
    const routine = this.getRoutine(id);
    if (!routine) return false;
    for (const run of this.listRoutineRuns(id) as any[]) {
      if (!run.task_id) continue;
      const pending = this.db
        .prepare("SELECT id FROM waits WHERE task_id = ? AND status = 'pending'")
        .all(run.task_id) as Array<{ id: string }>;
      for (const wait of pending) this.expireWait(wait.id);
    }
    if (routine.trigger_id) this.db.prepare('DELETE FROM triggers WHERE id = ?').run(routine.trigger_id);
    this.db.prepare('DELETE FROM routine_runs WHERE routine_id = ?').run(id);
    this.db.prepare('DELETE FROM routines WHERE id = ?').run(id);
    return true;
  }

  /** HW-2 edit support: rename only — instructions stay edited on the desktop for now. */
  renameRoutine(id: string, name: string): void {
    this.db.prepare('UPDATE routines SET name = ? WHERE id = ?').run(name, id);
  }

  /** Marks a wait fired; returns false when someone else already fired/expired it (idempotent). */
  fireWait(id: string): boolean {
    const result = this.db
      .prepare("UPDATE waits SET status = 'fired', fired_at = ? WHERE id = ? AND status = 'pending'")
      .run(nowIso(), id);
    return result.changes > 0;
  }

  expireWait(id: string): void {
    this.db.prepare("UPDATE waits SET status = 'expired' WHERE id = ?").run(id);
  }

  // ---------- artifacts ----------
  addArtifact(input: { runId?: string; taskId?: string; kind: string; path: string; mime?: string; bytes?: number }): string {
    const id = newId('art');
    this.db
      .prepare('INSERT INTO artifacts (id, run_id, task_id, kind, path, mime, bytes, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)')
      .run(id, input.runId ?? null, input.taskId ?? null, input.kind, input.path, input.mime ?? null, input.bytes ?? null, nowIso());
    return id;
  }

  listArtifacts(taskId?: string): any[] {
    if (taskId) return this.db.prepare('SELECT * FROM artifacts WHERE task_id = ? ORDER BY created_at DESC').all(taskId);
    return this.db.prepare('SELECT * FROM artifacts ORDER BY created_at DESC LIMIT 100').all();
  }

  // ---------- vault metadata ----------
  addVaultItem(input: {
    kind: string;
    site?: string;
    usernameHint?: string;
    cardBrand?: string;
    cardLast4?: string;
    expMonth?: number;
    expYear?: number;
    holderName?: string;
    label?: string;
    fieldsJson?: string;
    credentialRef: string;
  }): any {
    const id = newId('vlt');
    this.db
      .prepare(
        'INSERT INTO vault_items (id, kind, site, username_hint, card_brand, card_last4, exp_month, exp_year, holder_name, label, fields_json, credential_ref, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        id,
        input.kind,
        input.site ?? null,
        input.usernameHint ?? null,
        input.cardBrand ?? null,
        input.cardLast4 ?? null,
        input.expMonth ?? null,
        input.expYear ?? null,
        input.holderName ?? null,
        input.label ?? null,
        input.fieldsJson ?? null,
        input.credentialRef,
        nowIso(),
      );
    return this.db.prepare('SELECT * FROM vault_items WHERE id = ?').get(id);
  }

  listVaultItems(kind?: string): any[] {
    if (kind) return this.db.prepare('SELECT * FROM vault_items WHERE kind = ? ORDER BY created_at DESC').all(kind);
    return this.db.prepare('SELECT * FROM vault_items ORDER BY created_at DESC').all();
  }

  getVaultItem(id: string): any {
    return this.db.prepare('SELECT * FROM vault_items WHERE id = ?').get(id);
  }

  /** Partial patch of the non-secret columns (label / fields_json / login hints); null if unknown. */
  updateVaultItem(
    id: string,
    patch: { site?: string; usernameHint?: string; cardBrand?: string; cardLast4?: string; expMonth?: number; expYear?: number; holderName?: string; label?: string; fieldsJson?: string },
  ): any {
    const current = this.getVaultItem(id);
    if (!current) return null;
    this.db
      .prepare(
        'UPDATE vault_items SET site = ?, username_hint = ?, card_brand = ?, card_last4 = ?, exp_month = ?, exp_year = ?, holder_name = ?, label = ?, fields_json = ? WHERE id = ?',
      )
      .run(
        patch.site ?? current.site,
        patch.usernameHint ?? current.username_hint,
        patch.cardBrand ?? current.card_brand,
        patch.cardLast4 ?? current.card_last4,
        patch.expMonth ?? current.exp_month,
        patch.expYear ?? current.exp_year,
        patch.holderName ?? current.holder_name,
        patch.label ?? current.label,
        patch.fieldsJson ?? current.fields_json,
        id,
      );
    return this.getVaultItem(id);
  }

  deleteVaultItem(id: string): void {
    this.db.prepare('DELETE FROM vault_items WHERE id = ?').run(id);
  }

  // ---------- owner addresses ----------
  addOwnerAddress(input: {
    label: string;
    street?: string;
    number?: string;
    postalCode?: string;
    city?: string;
    country?: string;
  }): any {
    const id = newId('adr');
    const now = nowIso();
    this.db
      .prepare(
        'INSERT INTO owner_addresses (id, label, street, number, postal_code, city, country, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(id, input.label, input.street ?? null, input.number ?? null, input.postalCode ?? null, input.city ?? null, input.country ?? null, now, now);
    return this.db.prepare('SELECT * FROM owner_addresses WHERE id = ?').get(id);
  }

  listOwnerAddresses(): any[] {
    return this.db.prepare('SELECT * FROM owner_addresses ORDER BY created_at ASC').all();
  }

  getOwnerAddress(id: string): any {
    return this.db.prepare('SELECT * FROM owner_addresses WHERE id = ?').get(id);
  }

  updateOwnerAddress(
    id: string,
    patch: { label?: string; street?: string; number?: string; postalCode?: string; city?: string; country?: string },
  ): any {
    const current = this.getOwnerAddress(id);
    if (!current) return null;
    this.db
      .prepare(
        'UPDATE owner_addresses SET label = ?, street = ?, number = ?, postal_code = ?, city = ?, country = ?, updated_at = ? WHERE id = ?',
      )
      .run(
        patch.label ?? current.label,
        patch.street ?? current.street,
        patch.number ?? current.number,
        patch.postalCode ?? current.postal_code,
        patch.city ?? current.city,
        patch.country ?? current.country,
        nowIso(),
        id,
      );
    return this.getOwnerAddress(id);
  }

  deleteOwnerAddress(id: string): void {
    this.db.prepare('DELETE FROM owner_addresses WHERE id = ?').run(id);
  }

  // ---------- devices (paired phones) ----------
  createDevice(input: { name: string; tokenHash: string }): any {
    const id = newId('dev');
    const ts = nowIso();
    this.db
      .prepare('INSERT INTO devices (id, name, token_hash, created_at, last_seen_at) VALUES (?, ?, ?, ?, ?)')
      .run(id, input.name, input.tokenHash, ts, ts);
    return this.getDevice(id);
  }

  getDevice(id: string): any {
    return this.db.prepare('SELECT * FROM devices WHERE id = ?').get(id);
  }

  listDevices(): any[] {
    return this.db.prepare('SELECT * FROM devices ORDER BY created_at').all();
  }

  findDeviceByTokenHash(tokenHash: string): any {
    return this.db.prepare('SELECT * FROM devices WHERE token_hash = ? AND revoked_at IS NULL').get(tokenHash);
  }

  touchDevice(id: string, at = nowIso()): void {
    this.db.prepare('UPDATE devices SET last_seen_at = ? WHERE id = ?').run(at, id);
  }

  revokeDevice(id: string): void {
    this.db.prepare('UPDATE devices SET revoked_at = ? WHERE id = ?').run(nowIso(), id);
  }

  /** Auto-revoke devices that have not connected in 90 days. Returns revoked names. */
  revokeStaleDevices(maxAgeMs = 90 * 24 * 3600_000): string[] {
    const cutoff = Date.now() - maxAgeMs;
    const stale = (
      this.db
        .prepare('SELECT * FROM devices WHERE revoked_at IS NULL AND last_seen_at IS NOT NULL')
        .all() as any[]
    ).filter((row) => Date.parse(row.last_seen_at) < cutoff);
    for (const row of stale) this.revokeDevice(row.id);
    return stale.map((row) => row.name);
  }

  redacted(value: unknown): unknown {
    return redactObject(value);
  }
}
