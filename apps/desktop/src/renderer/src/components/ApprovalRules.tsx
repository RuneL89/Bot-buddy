import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { api } from '../api';
import { ConfirmDialog } from './ConfirmDialog';
import { formatRelativeTime, parseHostError } from './botTypes';

/**
 * Settings ▸ Approval rules (docs/APPROVAL_POLICY_PLAN.md §5, AP-3): lists standing
 * allow / ask-first rules from `GET /rules`, deletes behind ConfirmDialog and adds
 * rules scoped to all bots or one bot. Match types mirror the host contract:
 * tool, pathPrefix, domain, commandPattern, recipient. All host traffic goes through
 * the preload bridge (`api.request`).
 */

interface RuleRow {
  id: string;
  scope: string;
  botId?: string | null;
  botName?: string | null;
  effect: string;
  match: unknown;
  label?: string | null;
  source?: string;
  createdAt?: string | null;
  expiresAt?: string | null;
}

interface BotRow {
  id: string;
  name: string;
}

type MatchType = 'tool' | 'pathPrefix' | 'domain' | 'commandPattern' | 'recipient';

const MATCH_TYPES: Array<{ id: MatchType; label: string; placeholder: string; hint: string }> = [
  {
    id: 'tool',
    label: 'Tool',
    placeholder: 'e.g. Bash or mcp__gmail__send_email',
    hint: 'Matches that tool name (or its short name after the last __).',
  },
  {
    id: 'pathPrefix',
    label: 'Path prefix',
    placeholder: 'e.g. C:\\Users\\you\\Documents\\Bot Buddy\\Office',
    hint: 'Matches file paths that start with this prefix.',
  },
  {
    id: 'domain',
    label: 'Domain',
    placeholder: 'e.g. example.com',
    hint: 'Matches URLs containing this domain (no scheme or path).',
  },
  {
    id: 'commandPattern',
    label: 'Command pattern',
    placeholder: 'e.g. ^rm\\s+temp\\b',
    hint: 'Regular expression tested against the tool arguments.',
  },
  {
    id: 'recipient',
    label: 'Recipient',
    placeholder: 'e.g. bob@example.com',
    hint: 'Matches email recipients (to, cc, attendees), case-insensitive.',
  },
];

function ruleMatch(match: unknown): Record<string, unknown> {
  if (match && typeof match === 'object') return match as Record<string, unknown>;
  if (typeof match === 'string') {
    try {
      const parsed = JSON.parse(match);
      if (parsed && typeof parsed === 'object') return parsed as Record<string, unknown>;
    } catch {
      /* fall through */
    }
  }
  return {};
}

function matchSummary(match: unknown): string {
  const parts = Object.entries(ruleMatch(match))
    .filter(([, value]) => value !== undefined && value !== null && String(value).trim() !== '')
    .map(([key, value]) => {
      const text = typeof value === 'string' ? value : JSON.stringify(value);
      return `${key}: ${text.length > 60 ? `${text.slice(0, 57)}…` : text}`;
    });
  return parts.length ? parts.join(' · ') : 'any';
}

function scopeLabel(rule: RuleRow): string {
  if (rule.scope === 'global') return 'All bots';
  if (rule.scope === 'bot') return rule.botName || 'Bot';
  if (rule.scope === 'task') return 'One task';
  return rule.scope;
}

function validateValue(type: MatchType, raw: string): string {
  const value = raw.trim();
  if (!value) return 'Enter a value for the match.';
  switch (type) {
    case 'tool':
      if (/\s/.test(value)) return 'Tool names do not contain spaces.';
      return '';
    case 'pathPrefix':
      if (/[\r\n]/.test(value) || !/[\\/]/.test(value)) {
        return 'Enter a path prefix like C:\\Users\\you\\Documents.';
      }
      return '';
    case 'domain':
      if (
        /^[a-z][a-z0-9+.-]*:\/\//i.test(value) ||
        /[\s/\\]/.test(value) ||
        !/^[a-z0-9.-]+(?::\d+)?$/i.test(value)
      ) {
        return 'Enter a domain like example.com — no scheme, path or spaces.';
      }
      return '';
    case 'commandPattern':
      try {
        new RegExp(value, 'i');
      } catch {
        return 'Command pattern must be a valid regular expression.';
      }
      return '';
    case 'recipient':
      return '';
  }
}

export function ApprovalRules({ onToast }: { onToast: (message: string) => void }) {
  const [rules, setRules] = useState<RuleRow[]>([]);
  const [bots, setBots] = useState<BotRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [botsError, setBotsError] = useState('');
  const [busy, setBusy] = useState(false);
  const [deleteAsk, setDeleteAsk] = useState<RuleRow | null>(null);
  const [scope, setScope] = useState('global');
  const [effect, setEffect] = useState<'allow' | 'ask'>('allow');
  const [matchType, setMatchType] = useState<MatchType>('tool');
  const [value, setValue] = useState('');
  const [label, setLabel] = useState('');
  const [formError, setFormError] = useState('');

  const loadRules = useCallback(async () => {
    setLoading(true);
    try {
      const list = await api.request({ path: '/rules' });
      setRules(Array.isArray(list) ? list : []);
      setLoadError('');
    } catch (error) {
      setLoadError(parseHostError(error, 'Could not load rules'));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadBots = useCallback(async () => {
    try {
      const list = (await api.request({ path: '/bots' })) ?? [];
      if (Array.isArray(list)) {
        setBots(list.map((bot: BotRow) => ({ id: bot.id, name: bot.name })));
      }
      setBotsError('');
    } catch (error) {
      setBotsError(parseHostError(error, 'Could not load bots'));
    }
  }, []);

  useEffect(() => {
    void loadRules();
    void loadBots();
  }, [loadRules, loadBots]);

  const saveRule = async () => {
    if (busy) return;
    const trimmedValue = value.trim();
    const invalid = validateValue(matchType, trimmedValue);
    if (invalid) {
      setFormError(invalid);
      return;
    }
    const botId = scope.startsWith('bot:') ? scope.slice(4) : '';
    if (scope !== 'global' && !botId) {
      setFormError('Pick a bot for a bot-scoped rule.');
      return;
    }
    setBusy(true);
    setFormError('');
    try {
      const body: {
        scope: 'global' | 'bot';
        botId?: string;
        effect: 'allow' | 'ask';
        match: Record<string, string>;
        label?: string;
      } = {
        scope: scope === 'global' ? 'global' : 'bot',
        effect,
        match: { [matchType]: trimmedValue },
      };
      if (body.scope === 'bot') body.botId = botId;
      const trimmedLabel = label.trim();
      if (trimmedLabel) body.label = trimmedLabel;
      await api.request({ path: '/rules', method: 'POST', body });
      setValue('');
      setLabel('');
      await loadRules();
      onToast('Approval rule saved');
    } catch (error) {
      const message = parseHostError(error, 'Could not save rule');
      setFormError(message);
      onToast(message);
    } finally {
      setBusy(false);
    }
  };

  const deleteRule = async (rule: RuleRow) => {
    setBusy(true);
    try {
      await api.request({ path: `/rules/${encodeURIComponent(rule.id)}`, method: 'DELETE' });
      setDeleteAsk(null);
      await loadRules();
      onToast('Rule deleted');
    } catch (error) {
      onToast(parseHostError(error, 'Could not delete rule'));
      setDeleteAsk(null);
    } finally {
      setBusy(false);
    }
  };

  const activeType = MATCH_TYPES.find((entry) => entry.id === matchType) ?? MATCH_TYPES[0];

  return (
    <div className="approval-rules">
      {loading && rules.length === 0 ? <div className="muted">Loading rules…</div> : null}
      {loadError ? (
        <p className="bad-text">
          Could not load rules: {loadError}{' '}
          <button className="link-btn" disabled={loading} onClick={() => void loadRules()}>
            retry
          </button>
        </p>
      ) : null}
      <div className="memory-list">
        {rules.map((rule) => (
          <div key={rule.id} className="memory-item">
            <Badge tone={rule.effect === 'ask' ? 'warn' : rule.effect === 'allow' ? 'cyan' : undefined}>
              {rule.effect === 'ask' ? 'Ask first' : rule.effect === 'allow' ? 'Allow' : rule.effect}
            </Badge>
            <span className="approval-rule-main">
              <strong>{rule.label || 'Unnamed rule'}</strong>
              <span className="muted">
                {' '}
                · {scopeLabel(rule)} · {matchSummary(rule.match)}
                {rule.createdAt ? ` · ${formatRelativeTime(rule.createdAt)}` : ''}
              </span>
            </span>
            <button
              className="link-btn danger"
              disabled={busy}
              aria-label={`Delete rule ${rule.label || 'Unnamed rule'}`}
              onClick={() => setDeleteAsk(rule)}
            >
              delete
            </button>
          </div>
        ))}
      </div>
      {!loading && !loadError && rules.length === 0 ? <div className="muted">No standing rules yet.</div> : null}

      <form
        className="approval-rules-form"
        onSubmit={(event) => {
          event.preventDefault();
          void saveRule();
        }}
      >
        <div className="sub-title">Add rule</div>
        <div className="row wrap">
          <select
            className="mode-select"
            aria-label="Rule scope"
            value={scope}
            onChange={(event) => setScope(event.target.value)}
          >
            <option value="global">All bots</option>
            {bots.map((bot) => (
              <option key={bot.id} value={`bot:${bot.id}`}>
                {bot.name}
              </option>
            ))}
          </select>
          <select
            className="mode-select"
            aria-label="Rule effect"
            value={effect}
            onChange={(event) => setEffect(event.target.value as 'allow' | 'ask')}
          >
            <option value="allow">Allow</option>
            <option value="ask">Ask first</option>
          </select>
          <select
            className="mode-select"
            aria-label="Match type"
            value={matchType}
            onChange={(event) => {
              setMatchType(event.target.value as MatchType);
              setFormError('');
            }}
          >
            {MATCH_TYPES.map((entry) => (
              <option key={entry.id} value={entry.id}>
                {entry.label}
              </option>
            ))}
          </select>
        </div>
        {botsError ? (
          <p className="muted" style={{ margin: 0 }}>
            Could not load bots — only All-bots rules can be picked.{' '}
            <button type="button" className="link-btn" disabled={busy} onClick={() => void loadBots()}>
              retry
            </button>
          </p>
        ) : null}
        <div className="row wrap">
          <input
            aria-label={activeType.label}
            value={value}
            placeholder={activeType.placeholder}
            onChange={(event) => {
              setValue(event.target.value);
              setFormError('');
            }}
          />
          <input
            aria-label="Rule label"
            value={label}
            placeholder="Label (optional)"
            onChange={(event) => setLabel(event.target.value)}
          />
          <button type="submit" className="btn primary" disabled={busy}>
            {busy ? 'Saving…' : 'Save rule'}
          </button>
        </div>
        <p className="muted" style={{ margin: 0 }}>
          {activeType.hint} Ask-first rules always win; payments and the hard deny list are never overridden.
        </p>
        {formError ? <p className="bad-text">{formError}</p> : null}
      </form>

      {deleteAsk ? (
        <ConfirmDialog
          title={`Delete rule "${deleteAsk.label || 'Unnamed rule'}"?`}
          body="This standing approval will stop applying."
          confirmLabel="Delete rule"
          tone="danger"
          busy={busy}
          onConfirm={() => void deleteRule(deleteAsk)}
          onCancel={() => setDeleteAsk(null)}
        />
      ) : null}
    </div>
  );
}

function Badge({ children, tone }: { children: ReactNode; tone?: string }) {
  return <span className={tone ? `badge badge-${tone}` : 'badge'}>{children}</span>;
}
