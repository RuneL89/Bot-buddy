import { google } from 'googleapis';
import type { GoogleConnector } from './google.js';
import { log } from './logger.js';
import type { Store } from './store.js';

/**
 * Gmail historyId watcher. Polls users.history.list per connected account and reports
 * newly arrived messages so the host can fire `email_reply` waits and email-triggered
 * routines. Message content is data: the host wraps it as UNTRUSTED before it reaches
 * any prompt.
 */

export interface GmailMessage {
  id: string;
  threadId: string;
  from: string;
  subject: string;
  snippet: string;
  internalDate: string;
}

export interface GmailClient {
  getHistoryId(): Promise<string>;
  listNewMessages(startHistoryId: string): Promise<{ messages: GmailMessage[]; nextHistoryId: string }>;
}

/** Real Gmail client bound to a connector account; tokens refresh via the host broker. */
export function createGmailClient(connector: GoogleConnector, account?: string): GmailClient {
  const gmailFor = async () => {
    const { accessToken } = await connector.accessToken(account);
    const auth = new google.auth.OAuth2();
    auth.setCredentials({ access_token: accessToken });
    return google.gmail({ version: 'v1', auth });
  };
  const header = (headers: any[] | undefined, name: string): string =>
    String((headers ?? []).find((h) => String(h.name ?? '').toLowerCase() === name.toLowerCase())?.value ?? '');

  return {
    async getHistoryId() {
      const gmail: any = await gmailFor();
      const profile = await gmail.users.getProfile({ userId: 'me' });
      return String(profile.data.historyId ?? '');
    },
    async listNewMessages(startHistoryId) {
      const gmail: any = await gmailFor();
      const history = await gmail.users.history.list({
        userId: 'me',
        startHistoryId: Number(startHistoryId),
        historyTypes: ['messageAdded'],
      });
      const records = history.data.history ?? [];
      const messages: GmailMessage[] = [];
      for (const record of records) {
        for (const added of record.messagesAdded ?? []) {
          const id = added.message?.id;
          if (!id) continue;
          const meta = await gmail.users.messages.get({
            userId: 'me',
            id,
            format: 'metadata',
            metadataHeaders: ['From', 'Subject', 'Date'],
          });
          messages.push({
            id,
            threadId: String(meta.data.threadId ?? ''),
            from: header(meta.data.payload?.headers, 'From'),
            subject: header(meta.data.payload?.headers, 'Subject'),
            snippet: String(meta.data.snippet ?? '').slice(0, 300),
            internalDate: String(meta.data.internalDate ?? ''),
          });
        }
      }
      const nextHistoryId = String(records.at(-1)?.historyId ?? startHistoryId);
      return { messages, nextHistoryId };
    },
  };
}

function historyExpired(error: unknown): boolean {
  const err = error as { status?: number; code?: number; message?: string; errors?: Array<{ reason?: string }> };
  const status = err?.status ?? err?.code;
  if (status === 404) return true;
  const text = `${err?.message ?? ''} ${JSON.stringify(err?.errors ?? [])}`.toLowerCase();
  return text.includes('historyid') || text.includes('notfound') || text.includes('no longer available');
}

export interface EmailProbe {
  /** Latest message id on the thread, or null when unavailable. */
  lastMessageId: string | null;
}

export interface EmailWaitPollerOpts {
  /** Thread probe per pending email_reply wait (spec.thread_id). */
  probeThread: (threadId: string) => Promise<EmailProbe | null>;
  fire: (wait: any, detail: string) => void;
  paused?: () => boolean;
}

/**
 * email_reply waits fire on THREAD CHANGE, not on the event stream: the baseline
 * (last message id) is captured at registration, so the bot's own outbound copy
 * and any pre-existing mail never trigger it — only genuinely new arrivals do.
 */
export function evaluateEmailReply(
  spec: { baseline_last_id?: string },
  probe: EmailProbe,
): boolean {
  if (probe.lastMessageId == null) return false;
  if (!spec.baseline_last_id) return false; // no baseline → never fire (avoid spurious fires)
  return probe.lastMessageId !== spec.baseline_last_id;
}

export class EmailReplyPoller {
  private polling = false;

  constructor(
    private readonly store: Store,
    private readonly opts: EmailWaitPollerOpts,
  ) {}

  async poll(): Promise<void> {
    if (this.polling || this.opts.paused?.()) return;
    const waits = this.store.listPendingWaits().filter((wait) => wait.kind === 'email_reply');
    if (!waits.length) return;
    this.polling = true;
    try {
      for (const wait of waits) {
        let spec: any = {};
        try {
          spec = JSON.parse(wait.spec_json ?? '{}');
        } catch {
          spec = {};
        }
        if (!spec.thread_id) continue;
        const task = this.store.getTask(wait.task_id);
        if (!task || ['cancelled', 'done', 'failed'].includes(task.status)) continue;
        const probe = await this.opts.probeThread(String(spec.thread_id));
        if (!probe) continue;
        if (evaluateEmailReply(spec, probe)) {
          if (!this.store.fireWait(wait.id)) continue; // already fired by the watcher path
          this.store.updateTask(wait.task_id, { status: 'running' });
          this.opts.fire(
            wait,
            `New email arrived on thread ${spec.thread_id} (last message ${probe.lastMessageId}).`,
          );
        }
      }
    } finally {
      this.polling = false;
    }
  }
}

export interface GmailWatcherDeps {
  store: Store;
  /** Email addresses currently connected. */
  accounts: () => string[];
  clientFactory: (account: string) => GmailClient;
  paused?: () => boolean;
  onMessages: (account: string, messages: GmailMessage[]) => void;
}

/**
 * Fire every pending `email_reply` wait matching the message's thread. `fire` performs
 * the host-side side effects (resume, broadcast, audit). Returns the number fired.
 */
export function fireEmailReplyWaits(
  store: Store,
  message: GmailMessage,
  fire: (wait: any, detail: string) => void,
): number {
  let fired = 0;
  for (const wait of store.listPendingWaits()) {
    if (wait.kind !== 'email_reply') continue;
    let spec: any = {};
    try {
      spec = JSON.parse(wait.spec_json ?? '{}');
    } catch {
      spec = {};
    }
    if (!spec.thread_id || spec.thread_id !== message.threadId) continue;
    const task = store.getTask(wait.task_id);
    if (!task || ['cancelled', 'done', 'failed'].includes(task.status)) continue;
    if (!store.fireWait(wait.id)) continue; // already fired by the poller path
    store.updateTask(wait.task_id, { status: 'running' });
    const detail = `New email reply from ${message.from} — subject "${message.subject}" — "${message.snippet.slice(0, 180)}"`;
    fire(wait, detail);
    fired += 1;
  }
  return fired;
}

export class GmailWatcher {
  private readonly seen = new Set<string>();
  private running = false;

  constructor(private readonly deps: GmailWatcherDeps) {}

  async pollAll(): Promise<void> {
    if (this.running) return;
    if (this.deps.paused?.()) return;
    this.running = true;
    try {
      for (const account of this.deps.accounts()) {
        try {
          await this.pollAccount(account);
        } catch (error) {
          if (historyExpired(error)) {
            this.deps.store.setSetting(GmailWatcher.historyKey(account), null);
            log.warn({ account }, 'gmail history expired; re-baselining on next poll');
          } else {
            log.warn({ account, error: String(error).slice(0, 300) }, 'gmail poll failed');
          }
        }
      }
    } finally {
      this.running = false;
    }
  }

  static historyKey(account: string): string {
    return `gmail.historyId.${account}`;
  }

  private async pollAccount(account: string): Promise<void> {
    const client = this.deps.clientFactory(account);
    const key = GmailWatcher.historyKey(account);
    const stored = this.deps.store.getSetting<string | null>(key, null);
    if (!stored) {
      const historyId = await client.getHistoryId();
      if (historyId) this.deps.store.setSetting(key, historyId);
      log.info({ account }, 'gmail watcher baselined');
      return;
    }
    const { messages, nextHistoryId } = await client.listNewMessages(stored);
    const fresh = messages.filter((message) => {
      const dedupeKey = `${account}:${message.id}`;
      if (this.seen.has(dedupeKey)) return false;
      this.seen.add(dedupeKey);
      if (this.seen.size > 2000) {
        // keep the set bounded; oldest insertions are evicted implicitly by Map/Set order
        const first = this.seen.values().next().value;
        if (first) this.seen.delete(first);
      }
      return true;
    });
    if (nextHistoryId && nextHistoryId !== stored) this.deps.store.setSetting(key, nextHistoryId);
    if (fresh.length) this.deps.onMessages(account, fresh);
  }
}
