import { useEffect, useMemo, useState } from 'react';

const api = window.botbuddy;

/**
 * In-chat vault capture card (docs/VAULT_PLAN.md §7.2, V-07): the agent hit a vault gap
 * mid-task and asked for information via `botbuddy-vault/request_entry`. The host parked
 * the task on a `vault_request` wait and broadcast `vault.requested`; this card collects
 * exactly the requested field names (masked where secret), fulfills
 * `POST /vault/requests/:id/fulfill` (host auto-saves the entry, D-V1) or denies via
 * `/deny`. Titles/sites come from agent runs — rendered as data, never instructions.
 * Values live only in component state; nothing here touches localStorage or logs.
 */

export interface VaultRequest {
  requestId: string;
  taskId: string;
  runId?: string;
  kind: 'login' | 'card' | 'personal' | 'note' | 'id' | 'address';
  site?: string;
  title: string;
  fields: string[];
  createdAt?: string;
  /** Added in Round B: 'chat' | 'phone' | 'background' | 'routine' | 'trigger'. */
  origin?: string;
  /** Only for background-family origins (D-V3); chat/phone requests never expire. */
  expiresAt?: string | null;
}

const BACKGROUND_ORIGINS = new Set(['background', 'routine', 'trigger']);

/** Per-kind field rendering: label + masked flag; unknown names fall back to plain text. */
const KIND_FIELDS: Record<VaultRequest['kind'], Record<string, { label: string; masked?: boolean }>> = {
  login: {
    username: { label: 'Username' },
    password: { label: 'Password', masked: true },
  },
  card: {
    number: { label: 'Card number', masked: true },
    expMonth: { label: 'Expiry (MM/YY)' },
    expYear: { label: 'Expiry (MM/YY)' },
    cvv: { label: 'CVV', masked: true },
    holder: { label: 'Name on card (optional)' },
    brand: { label: 'Brand (optional)' },
  },
  address: {
    label: { label: 'Name (Home, Work…)' },
    street: { label: 'Street' },
    number: { label: 'Number' },
    postalCode: { label: 'Postal code' },
    city: { label: 'City' },
    country: { label: 'Country' },
  },
  personal: {},
  note: {
    label: { label: 'Note name' },
    text: { label: 'Secret text', masked: true },
  },
  id: {
    label: { label: 'Name (e.g. Passport)' },
    idType: { label: "Type (passport, driver's license…)" },
    number: { label: 'Document number', masked: true },
    expires: { label: 'Expires (optional)' },
    holder: { label: 'Holder (optional)' },
  },
};

/** Requested-but-truly-optional fields may be left blank; everything else is required. */
const OPTIONAL_FIELDS = new Set(['holder', 'brand', 'expires']);

/** "MM/YY" | "MM/YYYY" → { expMonth, expYear } or null. */
function parseExpiry(text: string): { expMonth: number; expYear: number } | null {
  const match = text.trim().match(/^(\d{1,2})\s*\/\s*(\d{2,4})$/);
  if (!match) return null;
  const month = Number(match[1]);
  if (month < 1 || month > 12) return null;
  return { expMonth: month, expYear: match[2].length === 2 ? 2000 + Number(match[2]) : Number(match[2]) };
}

function kindTone(kind: VaultRequest['kind']): string {
  return kind === 'card' ? 'warn' : 'cyan';
}

/** mm:ss until expiresAt; ticks every second while mounted. */
function Countdown({ expiresAt }: { expiresAt: string }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  const remaining = new Date(expiresAt).getTime() - now;
  if (remaining <= 0) return <span className="vault-exp expired">expired</span>;
  const total = Math.floor(remaining / 1000);
  const minutes = Math.floor(total / 60);
  const seconds = String(total % 60).padStart(2, '0');
  return (
    <span className="vault-exp">
      expires in {minutes}:{seconds}
    </span>
  );
}

export function VaultRequestCard({
  request,
  onSettled,
  onToast,
}: {
  request: VaultRequest;
  onSettled: (requestId: string) => void;
  onToast: (message: string) => void;
}) {
  const [values, setValues] = useState<Record<string, string>>({});
  const [expiry, setExpiry] = useState(''); // one MM/YY input serves expMonth/expYear
  const [siteDraft, setSiteDraft] = useState(''); // only when the request carries no site
  const [labelDraft, setLabelDraft] = useState(request.title); // personal items need a label
  const [busy, setBusy] = useState(false);

  const fieldSpec = KIND_FIELDS[request.kind] ?? {};
  const wantsExpiry = request.fields.includes('expMonth') || request.fields.includes('expYear');
  // `label` is requested data for note/id/address (render it); elsewhere it is either
  // handled specially (personal's labelDraft) or not a field at all (login/card).
  const labelIsField = request.kind === 'note' || request.kind === 'id' || request.kind === 'address';
  const cardRows = useMemo(
    () =>
      request.fields.filter(
        (name) =>
          name !== 'expYear' && !(name === 'expMonth' && wantsExpiry) && !(name === 'label' && !labelIsField),
      ),
    [request.fields, wantsExpiry, labelIsField],
  );

  const setField = (name: string, value: string) => {
    setValues((prev) => ({ ...prev, [name]: value }));
  };

  /** Values keyed by the requested field names (§4.2); returns null after toasting why not. */
  const buildValues = (): Record<string, unknown> | null => {
    const out: Record<string, unknown> = {};
    if (request.kind === 'personal') {
      // The host fulfill validator pins a FLAT payload — { label, <requested field>: value }
      // at the top level (vault-capture.test.ts). The earlier nested { label, fields } shape
      // was never a host contract. Blank inner values are valid for personal (the host's
      // §4.1-optional exemption accepts omitted or '').
      if (!labelDraft.trim()) {
        onToast('Give the entry a name');
        return null;
      }
      out.label = labelDraft.trim();
      for (const name of request.fields) {
        if (name === 'label') continue;
        out[name] = (values[name] ?? '').trim();
      }
      return out;
    }
    // A login request without a site must collect one (dispatch: editable only when absent).
    if (request.kind === 'login' && !request.site) {
      if (!siteDraft.trim()) {
        onToast('Enter the site');
        return null;
      }
      out.site = siteDraft.trim();
    }
    for (const name of request.fields) {
      if ((name === 'label' && !labelIsField) || name === 'expMonth' || name === 'expYear') continue;
      const spec = fieldSpec[name];
      const raw = (values[name] ?? '').trim();
      if (request.kind === 'card' && name === 'number') {
        const digits = raw.replace(/\D/g, '');
        if (digits.length < 13 || digits.length > 19) {
          onToast('Enter the card number (13–19 digits)');
          return null;
        }
        out.number = digits;
        continue;
      }
      if (name === 'cvv' && request.kind === 'card' && !raw) {
        onToast('Enter the CVV');
        return null;
      }
      if (!raw && !OPTIONAL_FIELDS.has(name)) {
        onToast(`Enter ${spec?.label ?? name}`);
        return null;
      }
      if (raw) out[name] = raw;
    }
    if (wantsExpiry) {
      const parsed = parseExpiry(expiry);
      if (!parsed) {
        onToast('Enter a valid MM/YY expiry');
        return null;
      }
      if (request.fields.includes('expMonth')) out.expMonth = parsed.expMonth;
      if (request.fields.includes('expYear')) out.expYear = parsed.expYear;
    }
    return out;
  };

  /** 409/404 mean the request was answered elsewhere — treat as resolved (dispatch). */
  const settledError = (error: unknown, prefix: string) => {
    const message = String((error as Error).message ?? error);
    setBusy(false);
    if (/409|404|already resolved|not found/i.test(message)) {
      onSettled(request.requestId);
      onToast('That request was already answered');
      return;
    }
    onToast(`${prefix}: ${message.slice(0, 120)}`);
  };

  const submit = async () => {
    const payload = buildValues();
    if (!payload || busy) return;
    setBusy(true);
    try {
      await api.request({
        path: `/vault/requests/${request.requestId}/fulfill`,
        method: 'POST',
        body: { values: payload },
      });
      setBusy(false);
      onSettled(request.requestId);
      onToast('Saved — Buddy continues');
    } catch (error) {
      settledError(error, 'Save failed');
    }
  };

  const deny = async () => {
    if (busy) return;
    setBusy(true);
    try {
      await api.request({ path: `/vault/requests/${request.requestId}/deny`, method: 'POST' });
      setBusy(false);
      onSettled(request.requestId);
      onToast('Declined — Buddy continues without it');
    } catch (error) {
      settledError(error, 'Decline failed');
    }
  };

  const isMasked = (name: string) => Boolean(fieldSpec[name]?.masked);
  const fieldValue = (name: string) => values[name] ?? '';
  const showOrigin = request.origin && BACKGROUND_ORIGINS.has(request.origin);

  return (
    <div className="approval-card tone-cyan vault-request">
      <div className="approval-top">
        <div>
          <div className="approval-title">{request.title || 'Buddy needs vault information'}</div>
          <div className="approval-risk">
            {request.site ? <>Credentials will be used on <strong>{request.site}</strong>.</> : 'Nothing is saved until you fill this in.'}
          </div>
        </div>
        <Badge tone={kindTone(request.kind)}>{request.kind}</Badge>
      </div>

      <div className="approval-meta">
        {showOrigin ? <Badge tone="neutral">{request.origin} run</Badge> : null}
        {request.expiresAt && showOrigin ? <Countdown expiresAt={request.expiresAt} /> : null}
        {!showOrigin ? <span className="muted">waits for you</span> : null}
      </div>

      {/* login site: prefilled and fixed when known — editable only when absent */}
      {request.kind === 'login' ? (
        request.site ? (
          <div className="kv">
            <span>Site</span>
            <span>{request.site}</span>
          </div>
        ) : (
          <div className="row">
            <input
              value={siteDraft}
              placeholder="Site (e.g. amazon.com)"
              disabled={busy}
            onChange={(event) => setSiteDraft(event.target.value)}
            />
          </div>
        )
      ) : null}

      {request.kind === 'personal' ? (
        <div className="row">
          <input
            value={labelDraft}
            placeholder="Entry name"
            disabled={busy}
            onChange={(event) => setLabelDraft(event.target.value)}
          />
        </div>
      ) : null}

      {cardRows.map((name) => {
        const spec = fieldSpec[name] ?? { label: name };
        if (name === 'text') {
          return (
            <textarea
              key={name}
              className="coding-prompt vault-req-text"
              rows={3}
              value={fieldValue(name)}
              placeholder={spec.label}
              disabled={busy}
              onChange={(event) => setField(name, event.target.value)}
            />
          );
        }
        return (
          <div key={name} className="row vault-req-row">
            <input
              type={spec.masked ? 'password' : 'text'}
              autoComplete="off"
              value={fieldValue(name)}
              placeholder={spec.label}
              disabled={busy}
              onChange={(event) =>
                setField(name, name === 'number' && request.kind === 'card' ? event.target.value.replace(/\D/g, '').slice(0, 19) : event.target.value)
              }
            />
          </div>
        );
      })}

      {wantsExpiry ? (
        <div className="row vault-req-row">
          <input
            value={expiry}
            placeholder="Expiry MM/YY"
            disabled={busy}
            onChange={(event) => setExpiry(event.target.value)}
          />
        </div>
      ) : null}

      <div className="approval-actions">
        <button className="btn primary" disabled={busy} onClick={() => void submit()}>
          {busy ? 'Saving…' : 'Save & continue'}
        </button>
        <button className="btn ghost" disabled={busy} onClick={() => void deny()}>
          Not now
        </button>
      </div>
    </div>
  );
}

function Badge({ children, tone = 'neutral' }: { children: React.ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}
