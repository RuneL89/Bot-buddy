import { useCallback, useEffect, useRef, useState } from 'react';
import { ConfirmDialog } from './ConfirmDialog';

const api = window.botbuddy;

/**
 * Settings ▸ Vault manager (docs/VAULT_PLAN.md §7.1, V-01…V-06): six category tabs —
 * Logins · Cards · Addresses · Personal info · Secure notes · IDs & documents — with
 * search, per-kind add/edit forms, masked secret inputs, confirm-gated reveal and
 * confirm-gated delete. Data rides the §4.1 unified routes (`/vault/items`) plus the
 * existing `/addresses` CRUD (D-V12: addresses stay their own table; unified in the UIs
 * only). Secrets are never prefilled into forms and never rendered outside a confirmed
 * reveal; reveals re-mask on Hide or after 30 s.
 */

type VaultTab = 'login' | 'card' | 'address' | 'personal' | 'note' | 'id';

const TABS: Array<{ id: VaultTab; label: string }> = [
  { id: 'login', label: 'Logins' },
  { id: 'card', label: 'Cards' },
  { id: 'address', label: 'Addresses' },
  { id: 'personal', label: 'Personal info' },
  { id: 'note', label: 'Secure notes' },
  { id: 'id', label: 'IDs & documents' },
];

/** The one secret an entry is allowed to give back, formatted for the reveal box. */
type Revealed = Record<string, string>;

interface ConfirmAsk {
  kind: 'reveal' | 'delete';
  id: string;
  name: string;
}

/** "4111111111111111" → "4111 1111 1111 1111" (display only; stored stripped). */
function groupCardNumber(digits: string): string {
  return digits.replace(/(\d{4})(?=\d)/g, '$1 ');
}

/** "MM/YY" | "MM/YYYY" → { expMonth, expYear } or null. */
function parseExpiry(text: string): { expMonth: number; expYear: number } | null {
  const match = text.trim().match(/^(\d{1,2})\s*\/\s*(\d{2,4})$/);
  if (!match) return null;
  const month = Number(match[1]);
  if (month < 1 || month > 12) return null;
  return { expMonth: month, expYear: match[2].length === 2 ? 2000 + Number(match[2]) : Number(match[2]) };
}

function cardExpiryText(row: { expMonth?: number; expYear?: number }): string {
  if (!row.expMonth || !row.expYear) return '';
  return `${String(row.expMonth).padStart(2, '0')}/${String(row.expYear).slice(-2)}`;
}

/** A masked-only name for confirms and toasts — never a secret value. */
function rowName(tab: VaultTab, row: any): string {
  switch (tab) {
    case 'login':
      return `login for ${row.site ?? row.label ?? 'site'}`;
    case 'card':
      return `card ••${row.last4 ?? '????'}`;
    case 'personal':
      return `personal info “${row.label ?? ''}”`;
    case 'note':
      return `note “${row.label ?? ''}”`;
    case 'id':
      return `ID “${row.label ?? ''}”`;
    case 'address':
      return `address “${row.label ?? ''}”`;
  }
}

function rowMatches(tab: VaultTab, row: any, q: string): boolean {
  if (!q) return true;
  const haystack =
    tab === 'login'
      ? [row.label, row.site, row.username]
      : tab === 'card'
        ? [row.label, row.brand, row.holder, row.last4]
        : tab === 'address'
          ? [row.label, row.street, row.number, row.city, row.country, row.postalCode]
          : tab === 'personal'
            ? [row.label, ...Object.entries(row.fields ?? {}).flat()]
            : tab === 'note'
              ? [row.label]
              : [row.label, row.idType, row.holder, row.expires];
  return (haystack ?? []).some((value) => String(value ?? '').toLowerCase().includes(q));
}

export function VaultManager({ onToast }: { onToast: (message: string) => void }) {
  const [tab, setTab] = useState<VaultTab>('login');
  const [rows, setRows] = useState<any[]>([]);
  const [search, setSearch] = useState('');
  const [loadError, setLoadError] = useState('');
  const [busy, setBusy] = useState(false);
  const [confirmAsk, setConfirmAsk] = useState<ConfirmAsk | null>(null);
  const [revealed, setRevealed] = useState<Revealed>({});
  const revealTimers = useRef(new Map<string, ReturnType<typeof setTimeout>>());

  // Logins (V-02)
  const [editingLogin, setEditingLogin] = useState('');
  const [loginSite, setLoginSite] = useState('');
  const [loginUser, setLoginUser] = useState('');
  const [loginPass, setLoginPass] = useState('');
  // Cards (V-02) — number/cvv are masked inputs and are never prefilled on edit.
  const [editingCard, setEditingCard] = useState('');
  const [cardNumber, setCardNumber] = useState('');
  const [cardExpiry, setCardExpiry] = useState('');
  const [cardCvv, setCardCvv] = useState('');
  const [cardHolder, setCardHolder] = useState('');
  const [cardBrand, setCardBrand] = useState('');
  const [cardLabel, setCardLabel] = useState('');
  // Addresses (V-03) — the editingAddress pattern from the old section.
  const [editingAddress, setEditingAddress] = useState('');
  const [addrLabel, setAddrLabel] = useState('');
  const [addrStreet, setAddrStreet] = useState('');
  const [addrNumber, setAddrNumber] = useState('');
  const [addrPostal, setAddrPostal] = useState('');
  const [addrCity, setAddrCity] = useState('');
  const [addrCountry, setAddrCountry] = useState('');
  // Personal info (V-04) — key/value rows; no secret exists, so no reveal affordance.
  const [editingPersonal, setEditingPersonal] = useState('');
  const [personalLabel, setPersonalLabel] = useState('');
  const [personalFields, setPersonalFields] = useState<Array<{ key: string; value: string }>>([]);
  // Secure notes (V-05) — list shows label only; text arrives only via reveal.
  const [editingNote, setEditingNote] = useState('');
  const [noteLabel, setNoteLabel] = useState('');
  const [noteText, setNoteText] = useState('');
  // IDs & documents (V-06) — number masked; expires/holder are clear metadata.
  const [editingId, setEditingId] = useState('');
  const [idLabel, setIdLabel] = useState('');
  const [idType, setIdType] = useState('');
  const [idNumber, setIdNumber] = useState('');
  const [idExpires, setIdExpires] = useState('');
  const [idHolder, setIdHolder] = useState('');

  const clearReveal = useCallback((id: string) => {
    const timer = revealTimers.current.get(id);
    if (timer) {
      clearTimeout(timer);
      revealTimers.current.delete(id);
    }
    setRevealed((prev) => {
      if (!prev[id]) return prev;
      const next = { ...prev };
      delete next[id];
      return next;
    });
  }, []);

  const clearAllReveals = useCallback(() => {
    for (const timer of revealTimers.current.values()) clearTimeout(timer);
    revealTimers.current.clear();
    setRevealed({});
  }, []);

  useEffect(() => () => clearAllReveals(), [clearAllReveals]);

  const activeLabel = TABS.find((entry) => entry.id === tab)?.label ?? '';

  const loadTab = useCallback(
    async (which: VaultTab) => {
      try {
        const list =
          which === 'address'
            ? await api.request({ path: '/addresses' })
            : await api.request({ path: `/vault/items?kind=${which}` });
        setRows(Array.isArray(list) ? list : []);
        setLoadError('');
      } catch (error) {
        setRows([]);
        setLoadError(`Vault service unavailable: ${String((error as Error).message ?? error).slice(0, 120)}`);
      }
    },
    [],
  );

  useEffect(() => {
    // W3 round-2 advisory: clear the previous tab's rows (and any stale error) before the
    // refetch, so the new kind never renders the old tab's rows for a frame.
    clearAllReveals();
    setConfirmAsk(null);
    setSearch('');
    closeForm();
    setRows([]);
    setLoadError('');
    void loadTab(tab);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tab, loadTab, clearAllReveals]);

  const closeForm = () => {
    setEditingLogin('');
    setLoginSite('');
    setLoginUser('');
    setLoginPass('');
    setEditingCard('');
    setCardNumber('');
    setCardExpiry('');
    setCardCvv('');
    setCardHolder('');
    setCardBrand('');
    setCardLabel('');
    setEditingAddress('');
    setAddrLabel('');
    setAddrStreet('');
    setAddrNumber('');
    setAddrPostal('');
    setAddrCity('');
    setAddrCountry('');
    setEditingPersonal('');
    setPersonalLabel('');
    setPersonalFields([]);
    setEditingNote('');
    setNoteLabel('');
    setNoteText('');
    setEditingId('');
    setIdLabel('');
    setIdType('');
    setIdNumber('');
    setIdExpires('');
    setIdHolder('');
  };

  const afterMutation = async (message: string) => {
    closeForm();
    clearAllReveals();
    await loadTab(tab);
    onToast(message);
  };

  const fail = (error: unknown, prefix: string) => {
    onToast(`${prefix}: ${String((error as Error).message ?? error).slice(0, 120)}`);
  };

  // ---- reveals (V-02/V-05/V-06) ----

  const runReveal = async (ask: ConfirmAsk) => {
    setBusy(true);
    try {
      const data = await api.request({ path: `/vault/items/${ask.id}/reveal`, method: 'POST', body: {} });
      let shown = '';
      if (tab === 'login') shown = `Password: ${data?.password ?? ''}`;
      else if (tab === 'card')
        shown = `Number: ${groupCardNumber(String(data?.number ?? ''))} · CVV: ${data?.cvv ?? ''}`;
      else if (tab === 'note') shown = String(data?.text ?? '');
      else if (tab === 'id') shown = `Number: ${data?.number ?? ''}`;
      clearReveal(ask.id);
      setRevealed((prev) => ({ ...prev, [ask.id]: shown }));
      revealTimers.current.set(
        ask.id,
        setTimeout(() => clearReveal(ask.id), 30000), // §7.1: re-mask after 30 s
      );
    } catch (error) {
      fail(error, 'Reveal failed');
    } finally {
      setBusy(false);
      setConfirmAsk(null);
    }
  };

  // ---- deletes ----

  const runDelete = async (ask: ConfirmAsk) => {
    setBusy(true);
    try {
      if (tab === 'address') {
        await api.request({ path: `/addresses/${ask.id}`, method: 'DELETE' });
        if (editingAddress === ask.id) closeForm();
      } else {
        await api.request({ path: `/vault/${ask.id}`, method: 'DELETE' });
      }
      await afterMutation('Removed from the vault');
    } catch (error) {
      fail(error, 'Remove failed');
    } finally {
      setBusy(false);
      setConfirmAsk(null);
    }
  };

  // ---- logins ----

  const saveLogin = async () => {
    if (!loginSite.trim() || !loginUser.trim() || (!editingLogin && !loginPass.trim())) {
      onToast('Enter site, username and password');
      return;
    }
    setBusy(true);
    try {
      if (editingLogin) {
        const body: Record<string, string> = { site: loginSite.trim(), username: loginUser.trim() };
        if (loginPass) body.password = loginPass; // blank = keep the stored secret
        await api.request({ path: `/vault/items/${editingLogin}`, method: 'PUT', body });
        await afterMutation('Login updated');
      } else {
        await api.request({
          path: '/vault/items',
          method: 'POST',
          body: { kind: 'login', site: loginSite.trim(), username: loginUser.trim(), password: loginPass },
        });
        await afterMutation('Login saved in the vault');
      }
    } catch (error) {
      fail(error, 'Login save failed');
    } finally {
      setBusy(false);
    }
  };

  const editLogin = (row: any) => {
    clearAllReveals();
    closeForm();
    setEditingLogin(row.id);
    setLoginSite(row.site ?? '');
    setLoginUser(row.username ?? '');
  };

  // ---- cards ----

  const saveCard = async () => {
    const digits = cardNumber.replace(/\D/g, '');
    const expiry = parseExpiry(cardExpiry);
    if (digits.length < 13 || digits.length > 19 || !expiry || !cardCvv.trim()) {
      onToast('Enter the number (13–19 digits), MM/YY expiry and CVV');
      return;
    }
    setBusy(true);
    try {
      const base = {
        number: digits,
        expMonth: expiry.expMonth,
        expYear: expiry.expYear,
        cvv: cardCvv.trim(),
        holder: cardHolder.trim(),
        brand: cardBrand.trim() || undefined,
        label: cardLabel.trim() || undefined,
      };
      if (editingCard) {
        // Contract §4.1: a card PUT re-collects number + expiry + cvv (masked UIs never
        // hold the full number, so an edit is a re-entry).
        await api.request({ path: `/vault/items/${editingCard}`, method: 'PUT', body: base });
        await afterMutation('Card updated');
      } else {
        await api.request({ path: '/vault/items', method: 'POST', body: { kind: 'card', ...base } });
        await afterMutation('Card saved in the vault');
      }
    } catch (error) {
      fail(error, 'Card save failed');
    } finally {
      setBusy(false);
    }
  };

  const editCard = (row: any) => {
    clearAllReveals();
    closeForm();
    setEditingCard(row.id);
    // Only the clear metadata prefills — never the number or CVV.
    setCardHolder(row.holder ?? '');
    setCardBrand(row.brand && row.brand !== 'card' ? row.brand : '');
    setCardLabel(row.label ?? '');
    setCardExpiry(cardExpiryText(row));
  };

  // ---- addresses ----

  const saveAddress = async () => {
    if (!addrLabel.trim()) {
      onToast('Give the place a name (Home, Work…)');
      return;
    }
    setBusy(true);
    const body = {
      label: addrLabel.trim(),
      street: addrStreet.trim(),
      number: addrNumber.trim(),
      postalCode: addrPostal.trim(),
      city: addrCity.trim(),
      country: addrCountry.trim(),
    };
    try {
      if (editingAddress) {
        await api.request({ path: `/addresses/${editingAddress}`, method: 'PUT', body });
        await afterMutation('Address updated');
      } else {
        await api.request({ path: '/addresses', method: 'POST', body });
        await afterMutation('Address saved — Buddy uses it for delivery questions');
      }
    } catch (error) {
      fail(error, 'Address save failed');
    } finally {
      setBusy(false);
    }
  };

  const editAddress = (row: any) => {
    closeForm();
    setEditingAddress(row.id);
    setAddrLabel(row.label ?? '');
    setAddrStreet(row.street ?? '');
    setAddrNumber(row.number ?? '');
    setAddrPostal(row.postalCode ?? '');
    setAddrCity(row.city ?? '');
    setAddrCountry(row.country ?? '');
  };

  // ---- personal info ----

  const savePersonal = async () => {
    if (!personalLabel.trim()) {
      onToast('Give the entry a name (e.g. Passport details contact)');
      return;
    }
    setBusy(true);
    try {
      const fields: Record<string, string> = {};
      for (const entry of personalFields) {
        const key = entry.key.trim();
        if (key) fields[key] = entry.value;
      }
      const body = { label: personalLabel.trim(), fields };
      if (editingPersonal) {
        await api.request({ path: `/vault/items/${editingPersonal}`, method: 'PUT', body });
        await afterMutation('Personal info updated');
      } else {
        await api.request({ path: '/vault/items', method: 'POST', body: { kind: 'personal', ...body } });
        await afterMutation('Personal info saved');
      }
    } catch (error) {
      fail(error, 'Personal info save failed');
    } finally {
      setBusy(false);
    }
  };

  const editPersonal = (row: any) => {
    closeForm();
    setEditingPersonal(row.id);
    setPersonalLabel(row.label ?? '');
    setPersonalFields(
      Object.entries(row.fields ?? {}).map(([key, value]) => ({ key, value: String(value ?? '') })),
    );
  };

  // ---- secure notes ----

  const saveNote = async () => {
    if (!noteLabel.trim() || (!editingNote && !noteText.trim())) {
      onToast('Enter a label and the note text');
      return;
    }
    setBusy(true);
    try {
      if (editingNote) {
        const body: Record<string, string> = { label: noteLabel.trim() };
        if (noteText) body.text = noteText; // blank = keep the stored text
        await api.request({ path: `/vault/items/${editingNote}`, method: 'PUT', body });
        await afterMutation('Note updated');
      } else {
        await api.request({
          path: '/vault/items',
          method: 'POST',
          body: { kind: 'note', label: noteLabel.trim(), text: noteText },
        });
        await afterMutation('Note saved in the vault');
      }
    } catch (error) {
      fail(error, 'Note save failed');
    } finally {
      setBusy(false);
    }
  };

  const editNote = (row: any) => {
    clearAllReveals();
    closeForm();
    setEditingNote(row.id);
    setNoteLabel(row.label ?? '');
  };

  // ---- IDs & documents ----

  const saveId = async () => {
    if (!idLabel.trim() || !idType.trim() || (!editingId && !idNumber.trim())) {
      onToast('Enter a label, document type and number');
      return;
    }
    setBusy(true);
    try {
      if (editingId) {
        const body: Record<string, string> = {
          label: idLabel.trim(),
          idType: idType.trim(),
          expires: idExpires.trim(),
          holder: idHolder.trim(),
        };
        if (idNumber) body.number = idNumber.trim(); // blank = keep the stored number
        await api.request({ path: `/vault/items/${editingId}`, method: 'PUT', body });
        await afterMutation('ID updated');
      } else {
        await api.request({
          path: '/vault/items',
          method: 'POST',
          body: {
            kind: 'id',
            label: idLabel.trim(),
            idType: idType.trim(),
            number: idNumber.trim(),
            expires: idExpires.trim() || undefined,
            holder: idHolder.trim() || undefined,
          },
        });
        await afterMutation('ID saved in the vault');
      }
    } catch (error) {
      fail(error, 'ID save failed');
    } finally {
      setBusy(false);
    }
  };

  const editId = (row: any) => {
    clearAllReveals();
    closeForm();
    setEditingId(row.id);
    setIdLabel(row.label ?? '');
    setIdType(row.idType ?? '');
    setIdExpires(row.expires ?? '');
    setIdHolder(row.holder ?? '');
  };

  const askDelete = (row: any) => {
    setConfirmAsk({ kind: 'delete', id: row.id, name: rowName(tab, row) });
  };

  const askReveal = (row: any) => {
    setConfirmAsk({ kind: 'reveal', id: row.id, name: rowName(tab, row) });
  };

  const filtered = rows.filter((row) => rowMatches(tab, row, search.trim().toLowerCase()));
  const canReveal = tab === 'login' || tab === 'card' || tab === 'note' || tab === 'id';

  const rowActions = (row: any) => (
    <span className="vault-actions">
      <button
        className="link-btn"
        onClick={() =>
          tab === 'login'
            ? editLogin(row)
            : tab === 'card'
              ? editCard(row)
              : tab === 'address'
                ? editAddress(row)
                : tab === 'personal'
                  ? editPersonal(row)
                  : tab === 'note'
                    ? editNote(row)
                    : editId(row)
        }
      >
        edit
      </button>
      {canReveal ? (
        <button className="link-btn" disabled={busy} onClick={() => askReveal(row)}>
          reveal
        </button>
      ) : null}
      <button className="link-btn danger" disabled={busy} onClick={() => askDelete(row)}>
        remove
      </button>
    </span>
  );

  const rowLine = (row: any) => {
    switch (tab) {
      case 'login':
        return (
          <>
            <Badge tone="cyan">login</Badge>
            <span>
              {row.site}
              {row.username ? ` · ${row.username}` : ''}
              {row.label ? ` · ${row.label}` : ''}
            </span>
          </>
        );
      case 'card':
        return (
          <>
            <Badge tone="warn">card ••{row.last4}</Badge>
            <span>
              {[row.brand && row.brand !== 'card' ? row.brand : '', `•••• ${row.last4 ?? ''}`, cardExpiryText(row), row.holder, row.label]
                .filter(Boolean)
                .join(' · ')}
            </span>
          </>
        );
      case 'address':
        return (
          <>
            <Badge tone="cyan">{row.label}</Badge>
            <span>
              {[
                [row.street, row.number].filter(Boolean).join(' '),
                row.postalCode,
                row.city,
                row.country,
              ]
                .filter(Boolean)
                .join(', ')}
            </span>
          </>
        );
      case 'personal':
        return (
          <>
            <Badge tone="cyan">{row.label}</Badge>
            <span>
              {Object.entries(row.fields ?? {})
                .map(([key, value]) => `${key}: ${String(value)}`)
                .join(' · ')}
            </span>
          </>
        );
      case 'note':
        return (
          <>
            <Badge tone="cyan">note</Badge>
            <span>{row.label}</span>
          </>
        );
      case 'id':
        return (
          <>
            <Badge tone="cyan">{row.idType || 'id'}</Badge>
            <span>{[row.label, row.expires ? `expires ${row.expires}` : '', row.holder].filter(Boolean).join(' · ')}</span>
          </>
        );
    }
  };

  return (
    <div className="vault">
      <div className="vault-tabs" role="tablist" aria-label="Vault categories">
        {TABS.map((entry) => (
          <button
            key={entry.id}
            role="tab"
            aria-selected={tab === entry.id}
            className={`vault-tab ${tab === entry.id ? 'active' : ''}`}
            onClick={() => setTab(entry.id)}
          >
            {entry.label}
          </button>
        ))}
      </div>

      <div className="row wrap">
        <input
          className="vault-search"
          value={search}
          placeholder={`Search ${activeLabel.toLowerCase()}…`}
          onChange={(event) => setSearch(event.target.value)}
          aria-label={`Search ${activeLabel.toLowerCase()}`}
        />
      </div>

      {loadError ? <p className="bad-text">{loadError}</p> : null}

      {/* ---- add / edit forms ---- */}
      {tab === 'login' ? (
        <div className="vault-form">
          <div className="row wrap">
            <input
              value={loginSite}
              placeholder="example.com"
              onChange={(event) => setLoginSite(event.target.value)}
            />
            <input
              value={loginUser}
              placeholder="Username"
              onChange={(event) => setLoginUser(event.target.value)}
            />
            <input
              type="password"
              autoComplete="new-password"
              value={loginPass}
              placeholder={editingLogin ? 'Password (leave blank to keep)' : 'Password'}
              onChange={(event) => setLoginPass(event.target.value)}
            />
            <button className="btn primary" disabled={busy} onClick={() => void saveLogin()}>
              {editingLogin ? 'Save changes' : 'Add login'}
            </button>
            {editingLogin ? (
              <button className="btn ghost" disabled={busy} onClick={closeForm}>
                Cancel
              </button>
            ) : null}
          </div>
        </div>
      ) : null}

      {tab === 'card' ? (
        <div className="vault-form">
          {editingCard ? (
            <p className="muted">
              Editing re-collects the number and CVV — the vault never stores or shows the full number; only
              brand, last4, expiry and holder stay readable.
            </p>
          ) : null}
          <div className="row wrap">
            <input
              type="password"
              autoComplete="off"
              value={cardNumber}
              placeholder="Card number"
              onChange={(event) => setCardNumber(event.target.value.replace(/\D/g, '').slice(0, 19))}
            />
            <input
              value={cardExpiry}
              placeholder="MM/YY"
              onChange={(event) => setCardExpiry(event.target.value)}
            />
            <input
              type="password"
              autoComplete="off"
              value={cardCvv}
              placeholder="CVV"
              onChange={(event) => setCardCvv(event.target.value.replace(/\D/g, '').slice(0, 4))}
            />
            <input
              value={cardHolder}
              placeholder="Name on card"
              onChange={(event) => setCardHolder(event.target.value)}
            />
            <input
              value={cardBrand}
              placeholder="Brand (optional)"
              onChange={(event) => setCardBrand(event.target.value)}
            />
            <input
              value={cardLabel}
              placeholder="Label (optional)"
              onChange={(event) => setCardLabel(event.target.value)}
            />
            <button className="btn primary" disabled={busy} onClick={() => void saveCard()}>
              {editingCard ? 'Save changes' : 'Add card'}
            </button>
            {editingCard ? (
              <button className="btn ghost" disabled={busy} onClick={closeForm}>
                Cancel
              </button>
            ) : null}
          </div>
        </div>
      ) : null}

      {tab === 'address' ? (
        <div className="vault-form">
          <div className="row wrap">
            <input
              value={addrLabel}
              placeholder="Place name (Home, Work…)"
              onChange={(event) => setAddrLabel(event.target.value)}
            />
            <input
              value={addrStreet}
              placeholder="Street"
              onChange={(event) => setAddrStreet(event.target.value)}
            />
            <input
              value={addrNumber}
              placeholder="Number"
              onChange={(event) => setAddrNumber(event.target.value)}
            />
            <input
              value={addrPostal}
              placeholder="Postal code"
              onChange={(event) => setAddrPostal(event.target.value)}
            />
            <input
              value={addrCity}
              placeholder="City"
              onChange={(event) => setAddrCity(event.target.value)}
            />
            <input
              value={addrCountry}
              placeholder="Country"
              onChange={(event) => setAddrCountry(event.target.value)}
            />
            <button className="btn primary" disabled={busy} onClick={() => void saveAddress()}>
              {editingAddress ? 'Save changes' : 'Add address'}
            </button>
            {editingAddress ? (
              <button className="btn ghost" disabled={busy} onClick={closeForm}>
                Cancel
              </button>
            ) : null}
          </div>
        </div>
      ) : null}

      {tab === 'personal' ? (
        <div className="vault-form">
          <div className="row wrap">
            <input
              value={personalLabel}
              placeholder="Entry name (e.g. Preferred contact)"
              onChange={(event) => setPersonalLabel(event.target.value)}
            />
            <button className="btn primary" disabled={busy} onClick={() => void savePersonal()}>
              {editingPersonal ? 'Save changes' : 'Add entry'}
            </button>
            {editingPersonal ? (
              <button className="btn ghost" disabled={busy} onClick={closeForm}>
                Cancel
              </button>
            ) : null}
          </div>
          {personalFields.map((field, index) => (
            <div key={index} className="row wrap">
              <input
                value={field.key}
                placeholder="Field (e.g. email)"
                onChange={(event) =>
                  setPersonalFields((prev) =>
                    prev.map((entry, i) => (i === index ? { ...entry, key: event.target.value } : entry)),
                  )
                }
              />
              <input
                value={field.value}
                placeholder="Value"
                onChange={(event) =>
                  setPersonalFields((prev) =>
                    prev.map((entry, i) => (i === index ? { ...entry, value: event.target.value } : entry)),
                  )
                }
              />
              <button
                className="link-btn danger"
                onClick={() => setPersonalFields((prev) => prev.filter((_, i) => i !== index))}
              >
                remove field
              </button>
            </div>
          ))}
          <button
            className="btn ghost"
            onClick={() => setPersonalFields((prev) => [...prev, { key: '', value: '' }])}
          >
            + field
          </button>
        </div>
      ) : null}

      {tab === 'note' ? (
        <div className="vault-form">
          <div className="row wrap">
            <input
              value={noteLabel}
              placeholder="Note name (e.g. Wi-Fi guest access)"
              onChange={(event) => setNoteLabel(event.target.value)}
            />
            <button className="btn primary" disabled={busy} onClick={() => void saveNote()}>
              {editingNote ? 'Save changes' : 'Add note'}
            </button>
            {editingNote ? (
              <button className="btn ghost" disabled={busy} onClick={closeForm}>
                Cancel
              </button>
            ) : null}
          </div>
          <textarea
            className="coding-prompt"
            rows={3}
            value={noteText}
            placeholder={editingNote ? 'New text (leave blank to keep the stored text)' : 'The secret text…'}
            onChange={(event) => setNoteText(event.target.value)}
          />
        </div>
      ) : null}

      {tab === 'id' ? (
        <div className="vault-form">
          <div className="row wrap">
            <input
              value={idLabel}
              placeholder="Name (e.g. Passport)"
              onChange={(event) => setIdLabel(event.target.value)}
            />
            <input
              value={idType}
              placeholder="Type (passport, driver's license…)"
              onChange={(event) => setIdType(event.target.value)}
            />
            <input
              type="password"
              autoComplete="off"
              value={idNumber}
              placeholder={editingId ? 'Number (leave blank to keep)' : 'Document number'}
              onChange={(event) => setIdNumber(event.target.value)}
            />
            <input
              value={idExpires}
              placeholder="Expires (optional)"
              onChange={(event) => setIdExpires(event.target.value)}
            />
            <input
              value={idHolder}
              placeholder="Holder (optional)"
              onChange={(event) => setIdHolder(event.target.value)}
            />
            <button className="btn primary" disabled={busy} onClick={() => void saveId()}>
              {editingId ? 'Save changes' : 'Add ID'}
            </button>
            {editingId ? (
              <button className="btn ghost" disabled={busy} onClick={closeForm}>
                Cancel
              </button>
            ) : null}
          </div>
        </div>
      ) : null}

      {/* ---- masked list ---- */}
      <div className="vault-list">
        {filtered.map((row) => (
          <div key={row.id} className="vault-item">
            <div className="memory-item">
              {rowLine(row)}
              {rowActions(row)}
            </div>
            {revealed[row.id] ? (
              <div className="vault-reveal">
                <span className="vault-reveal-value">{revealed[row.id]}</span>
                <button className="link-btn" onClick={() => clearReveal(row.id)}>
                  hide
                </button>
                <span className="muted">re-masks in 30 s</span>
              </div>
            ) : null}
          </div>
        ))}
        {filtered.length === 0 && !loadError ? (
          <p className="muted">
            {rows.length === 0 ? `No ${activeLabel.toLowerCase()} saved yet.` : 'Nothing matches the search.'}
          </p>
        ) : null}
      </div>

      {confirmAsk ? (
        <ConfirmDialog
          title={confirmAsk.kind === 'delete' ? 'Remove from the vault?' : 'Reveal this secret?'}
          body={
            confirmAsk.kind === 'delete'
              ? `${confirmAsk.name} will be deleted permanently, including its encrypted content.`
              : `${confirmAsk.name} will be decrypted and shown on screen. Every reveal is written to the audit log.`
          }
          confirmLabel={confirmAsk.kind === 'delete' ? 'Delete' : 'Reveal'}
          tone={confirmAsk.kind === 'delete' ? 'danger' : 'primary'}
          busy={busy}
          onConfirm={() => void (confirmAsk.kind === 'delete' ? runDelete(confirmAsk) : runReveal(confirmAsk))}
          onCancel={() => setConfirmAsk(null)}
        />
      ) : null}
    </div>
  );
}

function Badge({ children, tone = 'neutral' }: { children: React.ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}
