# Vault manager + dynamic in-task capture — canon contract (Phase 0)

Status: **contract — round 1 amendment applied 2026-12-07** (verifier round 1: FAIL, four
issues fixed per orchestrator rulings; report `.state/vault-phase0-verification.md`).
Phase 0 — docs only; no code exists for this loop yet.
Owner-locked plan approved 2026-12-07. This document is the law for every later
implementer and the cold `canon-verifier`. Item IDs (**V-xx**, **HW-9x**) are stable —
**never renumber**; partial deliveries are named, dropped items are recorded as deviations.

House style follows `docs/MOBILE_SPRINT_PLAN.md` (§12 decisions, §13 DoD, stable IDs) and
the design system is `docs/MOBILE_UX_PLAN.md` §5. Canon conventions: `.state/LOOP.md`.

---

## Contents

1. Goal and non-goals
2. Locked decisions
3. Data model (migration v5)
4. Host routes contract (exact shapes)
5. Tailnet allowlist additions
6. Agent tools and doctrine
7. Desktop UI contract
8. Phone UI contract
9. Workstreams and phases
10. Security acceptance criteria
11. Gates and definition of done
12. Item tables (V-01…V-15, HW-9…HW-19)
13. Operational cautions

---

## 1. Goal and non-goals

**Goal.** Bot Buddy learns to (a) give the owner a real **Vault manager** — view, add,
edit, delete, reveal for six categories (logins, credit cards, addresses, personal info,
secure notes, IDs & documents) on **desktop AND phone**, and (b) **ask for missing vault
information mid-task**: when a spawned agent run hits a gap (e.g. an Amazon login that was
never saved), it calls a new MCP tool, the host opens a `vault_request` wait, both UIs show
a capture card, the owner submits, the host **auto-saves** the entry to the vault (the
owner's explicit standing request) and resumes the run via `resumeTask`. Desktop-only:
a **Skills & plugins review screen** with per-bot enable toggles passed to spawns through
the runner's existing `--disallowed-tools`.

**Non-goals** (do not build, do not "temporarily" build):

| Non-goal | Why |
|---|---|
| No vault browse inside the phone's Hub ▸ Settings | Settings stays the read-only "Managed on the desktop" screen (`HubSettingsScreen` ~363); vault gets its own destination (§8) |
| No cloud sync | All state stays local (`AGENTS.md` charter); DPAPI secrets never leave the laptop except an explicit device-bearer reveal |
| No import/export | Out of scope; a future loop may add it behind cards |
| No master password | DPAPI is the secret store (`apps/host/src/vault.ts`); a master password changes the threat model and is not requested |
| No change to the payments flow | A5 approval + one-time `PaymentTokenVault` + total re-check + 3DS handoff are untouched (§2 D-V2) |
| No secret values in lists, chats, transcripts, SSE, audit args or logs | §10 AC-1 |

---

## 2. Locked decisions

Each decision below is owner-locked; implementers do not revisit them.

| ID | Decision | Rationale |
|---|---|---|
| **D-V1** | Capture **auto-saves** on fulfill, for every category including cards | The owner's explicit standing request: submitting the capture sheet both answers the agent and stores the entry; no second confirmation step |
| **D-V2** | Payments remain **always carded**: A5 approval + `PaymentTokenVault` (mint/consume, 120 s TTL, single-use, run-bound) + cart-total re-check + 3DS `request_handoff` are untouched by this loop | Storing a card (capture fulfill) is not using it; every use still goes through `/internal/payments/token` → `/internal/vault/card` (server.ts:1872-1934) |
| **D-V3** | `vault_request` waits **mirror the approvals expiry doctrine exactly**: chat/phone-origin waits **never expire**; waits from `BACKGROUND_ORIGINS` runs (background/routine/trigger) carry `expiresAt` = 30 min, and an expired wait resolves the request as `expired` (no partial writes) and `resumeTask`s with a polite "no response in time" message so background tasks never hang | Same lifetimes as approval cards (`apps/host/src/approvals.ts:15-17,83-85`): owner attention in an active chat/phone session is unbounded, unattended automation is not |
| **D-V4** | `/internal/*` and `/hooks/*` stay **hard-404** for device tokens (`tailnet.ts:200-205`) | The internal surface is loopback MCP-only; the new `POST /internal/vault/request` is called by `botbuddy-vault` over the loopback host token, never by a phone |
| **D-V5** | Every tailnet `ALLOWED` expansion carries an **owner-review comment** in `tailnet.ts` **and** a host test proving the rule admits exactly its route | Convention already in force (HW-2/3 sprint-10 block, `tailnet.ts:59-66`; `devices.test.ts`) |
| **D-V6** | `/internal/vault/login` is **hardened to dot-boundary domain matching** and gains a **per-release audit** entry; `evil-amazon.com` must NOT match a saved `amazon.com` | Today it is a substring match with no audit (`server.ts:1936-1951`, `.includes(domain)`) — an autofill-domain confusion hole this loop closes |
| **D-V7** | Secrets never appear in model context, transcripts, SSE payloads, audit args or logs — with the single contracted exception of `botbuddy-vault/read_entry` (notes/IDs only, A3-carded, §6) | Login passwords and card numbers flow exclusively through fill-only/release-only tools (`autofill_login`, payment-token release) and are **never** returned to any agent tool |
| **D-V8** | Pre-existing dirty files `apps/host/src/google.ts`, `servers/calendar/index.js`, `servers/gmail/index.js` are **not modified and not committed** by any workstream of this loop | They carry unrelated uncommitted owner state |
| **D-V9** | E2E/dev hosts run on a **different `tailnet.port`** while the desktop app is open | The desktop app's launch cleanup kills foreign Bot Buddy hosts (AGENTS.md, mobile note) |
| **D-V10** | The final phase makes **ONE local git commit** (never push), bumps the mobile version, and stages `botbuddy-<code>-<name>.apk` to `Documents\Bot Buddy\apks\` | Canon release discipline (LOOP.md git rules; `git -C` absolute targeting) |
| **D-V11** | `botbuddy-vault/read_entry` serves **only** `note` and `id` kinds, and is **A3-carded by default**; login passwords and card numbers are never readable by any agent tool | Reading a note/ID into the transcript is a disclosure of secret material — it requires an explicit owner card; the card args are redacted via `packages/shared/src/redact.ts` so the secret never lands in audit args |
| **D-V12** | Addresses keep their own table and routes (`owner_addresses`, `/addresses` CRUD, server.ts:1793-1868); the six-category tabs **unify them in the UIs only**; the phone gets **full parity** via `GET /addresses` + `PUT/DELETE /addresses/:id` device admission (orchestrator ruling 2026-12-07 — FULL PHONE PARITY, §5) | No data migration for addresses; existing routes and audit words (`address_add/update/delete`) keep working |
| **D-V13** | Per-bot tool toggles are a **desktop-only** surface (`/bots/:id/tools` is NOT device-admitted) | Tool policy is a laptop trust decision; the phone's permission chip (HW-6) is per-task elevation and stays as is |
| **D-V14** | Every vault write/audit attributes its **actor**: desktop bearer → `owner`, device bearer → `phone:<device-id>`, agent/system → `system` with runId | Audit must answer "who saved/revealed/deleted this, from where" |

---

## 3. Data model (migration v5)

### 3.1 Existing ground truth

- `vault_items` table: `apps/host/src/store.ts:152-156` — columns `id, kind, site,
  username_hint, card_brand, card_last4, exp_month, exp_year, holder_name,
  credential_ref (NOT NULL), created_at, last_used_at`.
- `owner_addresses` table: `store.ts:170-173`; CRUD `addOwnerAddress/listOwnerAddresses/
  getOwnerAddress/updateOwnerAddress/deleteOwnerAddress` (`store.ts:1357-1408`).
- Vault CRUD methods: `addVaultItem/listVaultItems/getVaultItem/deleteVaultItem`
  (`store.ts:1311-1354`).
- Migrations v1–v4 run in the `Store` constructor (`store.ts:194-238`) with the
  `schema_migrations` row + `ALTER`-inside-try/catch pattern.
- DPAPI secret store: `Vault` class (`apps/host/src/vault.ts`) — `put/get/delete/has`,
  refs shaped `card/<uuid>`, `login/<uuid>`; secrets are JSON blobs encrypted via
  PowerShell DPAPI.

### 3.2 Migration v5 (one migration, three concerns)

Follow the exact v2–v4 pattern (check `schema_migrations` for version 5; wrap every
`ALTER` in try/catch; insert the row last):

1. `ALTER TABLE vault_items ADD COLUMN label TEXT` — display name for
   personal/note/id (and optional friendly name for login/card).
2. `ALTER TABLE vault_items ADD COLUMN fields_json TEXT` — kind-specific non-secret
   metadata (JSON object; default `'{}'`).
3. `ALTER TABLE bots ADD COLUMN disabled_tools_json TEXT NOT NULL DEFAULT '[]'` —
   per-bot disabled tool list consumed by the runner (HW-13).

`kind` gains three new values (TEXT column, no constraint change needed):
`personal | note | id` alongside existing `login | card`.

### 3.3 Category field specs

| Kind | DPAPI ref holds (JSON) | Columns / `fields_json` | List response shows |
|---|---|---|---|
| `login` | `{ username, password }` (as today, server.ts:1772) | `site`, `username_hint` | site, username hint |
| `card` | `{ number, expMonth, expYear, cvv, holder }` (as today, server.ts:1734-1743) | `card_brand`, `card_last4`, `exp_month`, `exp_year`, `holder_name` | brand, last4, exp, holder |
| `address` | — (not a vault row; lives in `owner_addresses`, D-V12) | label, street, number, postal_code, city, country | all fields (not secret) |
| `personal` | `'{}'` placeholder so the NOT NULL `credential_ref` invariant and the uniform delete path hold | `label`; `fields_json` = `{ name?, email?, phone?, ... }` — **no DPAPI secret** | label + full fields (no secret exists) |
| `note` | `{ text }` | `label`; `fields_json` = `{}` | label only (no preview) |
| `id` | `{ number }` | `label`; `fields_json` = `{ id_type, expires?, holder? }` | label, id_type, expires |

Rules:

- **Every** row gets a real DPAPI ref via `vault.put` (placeholder `'{}'` for
  `personal`) so `DELETE /vault/:id` (server.ts:1783) keeps working unchanged for all kinds.
- Store methods gain `updateVaultItem(id, patch)` (label / fields_json / hints) —
  v5 keeps the existing add/list/get/delete signatures intact.
- Phone list views render masked values only (§8); the **masked-list rule** applies to
  secret-bearing kinds (`login`, `card`, `note`, `id`). `personal` has no DPAPI secret and
  `address` rows are not secret — both may render values in full (documented deviation
  from a literal "mask everything" reading, approved in the plan: the rule targets secrets).

---

## 4. Host routes contract (exact shapes)

All routes live in `apps/host/src/server.ts`. New JSON shapes are canonical; the verifier
cold-checks against this section.

### 4.1 Unified vault items

- **`GET /vault/items?kind=<login|card|personal|note|id>`** → bare array (matches the
  style of `GET /vault/cards`, server.ts:1708). Unknown `kind` → `400 { error }`.
  Without `kind`: all five kinds. Each element is **masked metadata**:
  - login: `{ id, kind:'login', site, username, label?, createdAt, lastUsedAt }`
  - card: `{ id, kind:'card', brand, last4, expMonth, expYear, holder, label?, createdAt, lastUsedAt }`
  - personal: `{ id, kind:'personal', label, fields: {…}, createdAt, lastUsedAt }`
  - note: `{ id, kind:'note', label, createdAt, lastUsedAt }`
  - id: `{ id, kind:'id', label, idType, expires?, createdAt, lastUsedAt }`
  No response element ever contains a password, card number, cvv, note text or ID number.
- **`POST /vault/items`** — kind-dispatched validation (one route, per-kind validators):
  - `login`: `{ kind:'login', site, username, password }` — all required (same rules as
    server.ts:1765-1781); site stored lowercased host-ish.
  - `card`: `{ kind:'card', number, expMonth, expYear, cvv, holder?, brand? }` — same
    validation as server.ts:1728-1732 (13–19 digits, month/year, cvv); last4 + metadata
    to columns, full JSON to DPAPI.
  - `personal`: `{ kind:'personal', label, fields }` — label required; `fields` object
    stored verbatim in `fields_json`; DPAPI `'{}'`.
  - `note`: `{ kind:'note', label, text }` — label + text required; text → DPAPI only.
  - `id`: `{ kind:'id', label, idType, number, expires?, holder? }` — label + idType +
    number required; number → DPAPI; the rest → `fields_json`.
  → `201 { id, <maskSummary> }` (e.g. `{ id, last4 }` for cards). Audit `vault_add`,
  actor per D-V14.
  `kind:'address'` → `400` (addresses go through `/addresses`, D-V12).
- **`PUT /vault/items/:id`** — partial patch for label/fields/hints. **Cards re-collect**:
  a card PUT body must carry fresh `number, expMonth, expYear, cvv` (same validation as
  POST) and re-puts the DPAPI blob — masked UIs never hold the full number, so an edit is
  a re-entry (§7). Login/note/id PUTs may omit the secret field to keep the existing
  DPAPI blob; providing it re-puts. Audit `vault_update`, actor per D-V14. 404 unknown id.
- **`DELETE /vault/:id`** — unchanged shape (server.ts:1783-1791) but now audits
  `vault_delete` (today it is silent) with the item kind + label/site mask in
  `resultSummary`, actor per D-V14. Deletes the DPAPI ref then the row (existing order).
- **`POST /vault/items/:id/reveal`** → decrypted secret fields:
  - login → `{ username, password }`; card → `{ number, expMonth, expYear, cvv, holder }`;
    note → `{ text }`; id → `{ number }`.
  - **`personal` → `400 { error: 'nothing to reveal' }`** (nothing encrypted; the list
    already carries its fields — keeps client logic uniform and the audit meaningful).
  - Allowed for **desktop bearer AND device bearer** (device route admitted, §5).
  - Audits `vault_reveal` on **successful** calls only (failed/unknown-id/no-op calls are
    not audited — §4.4): actor per D-V14, `resultSummary` names the kind +
    mask (e.g. `reveal login for amazon.com` / `reveal card ••4242`) — never the secret.
  - 404 unknown id / missing DPAPI blob (mirrors server.ts:1891-1895 wording).
- **Legacy kept working**: `GET/POST /vault/cards` (1708/1719), `GET/POST /vault/logins`
  (1757/1765) stay exactly as they are (desktop-only, not device-admitted). Their audits
  gain actor attribution per D-V14 (they currently hardcode `owner`, server.ts:1753/1779).
  `GET /addresses` CRUD (1793-1868) shapes unchanged; from this loop on `GET /addresses`,
  `PUT /addresses/:id` and `DELETE /addresses/:id` are device-admitted for full phone
  parity (§5, D-V12) with actor attribution per D-V14; `GET /internal/addresses` already
  exists (1870) and is consumed by the new `autofill_address` tool (§6).

### 4.2 Capture (dynamic in-task vault requests)

Backed by task waits: `store.createWait` (`store.ts:1026`), `POST /internal/waits`
(server.ts:1233-1298), `resumeTask` (server.ts:2409), SSE `broadcast()` (~2654).

- **`POST /internal/vault/request`** — loopback-internal (agent MCP only, D-V4).
  Body: `{ kind, site?, title, fields }` where `kind ∈ login|card|personal|note|id|address`,
  `title` is a human phrase ("Log in to Amazon"), `fields` = the wanted field **names**
  (e.g. `["username","password"]` or `{ username: true, password: true }`). No secret
  values ever arrive here — the agent does not have them.
  - `runId` from body or `process.env.BOTBUDDY_RUN_ID`; `botId` likewise (pattern of
    server.ts:1268-1269). `runId` + `kind` required (400 otherwise), run must exist (404).
  - Creates a wait `kind='vault_request'` with `spec = { requestKind, site, title, fields }`;
    `resume = { reason: title }`. **`expiresAt` mirrors the approvals doctrine (D-V3)**:
    resolve the origin from the owning run (`runs.origin` — `'phone'` for device-started
    runs, `'chat'` otherwise; routine/trigger-started runs carry `'routine'`/`'trigger'`,
    the same origin convention the approval policy sees). Origin in `BACKGROUND_ORIGINS`
    (`background|routine|trigger`) → `expiresAt = now + 30 min` (parity with
    `BACKGROUND_TTL_MS`, approvals.ts:17); chat/phone origin → **omitted, never expires**.
  - Task → `waiting`; audit `wait` entry (actor `bot`, pattern server.ts:1288-1295).
  - Broadcasts **`vault.requested`** `{ requestId (=wait.id), taskId, runId, kind, site,
    title, fields }` plus the existing `task.updated { status:'waiting' }`.
  - → `{ requestId, taskId, status:'waiting' }`.
- **`GET /vault/requests`** → pending `vault_request` waits, **masked spec**:
  `[{ requestId, taskId, runId, kind, site?, title, fields, createdAt }]` (field names
  only; there are no values by construction). Device-admitted (§5).
- **`POST /vault/requests/:id/fulfill`** — body `{ values: {…} }` **keyed by the requested
  field names verbatim** (both UIs keep sending whatever names the request asked for —
  e.g. `email` when the agent asked for `fields: ['email','password']`); the host
  **canonicalizes** them through the alias table below before validation and storage.
  Desktop bearer AND device bearer (§5).
  1. Canonicalize + validate: map `values` keys to canonical fields via the table; a key
     that matches neither a canonical field nor an alias → 400 (`unknown field`);
     required canonical fields still missing after canonicalization → 400 **naming the
     canonical field(s)** (e.g. `password required`). Validation then runs the same kind
     rules as `POST /vault/items`.
  1b. **Site injection**: for `login` (and `address` label semantics), `site` comes from
     `body.site` when present, otherwise from the stored request spec (`spec.site`) — the
     agent's request pre-fills the site, so the owner never retypes it.
  2. **Auto-save** to the vault via the kind-dispatched path (D-V1). `kind:'address'`
     creates an `owner_addresses` row instead. Audits `vault_add` with actor per D-V14 and
     `resultSummary` noting the capture (`… saved from vault request for task <taskId>`).
  3. Mark the wait completed; broadcast **`vault.resolved`**
     `{ requestId, taskId, outcome:'fulfilled' }`.
  4. `resumeTask(taskId, resumeMessage)` — the resume message **contains no secret
     values** and wraps context as UNTRUSTED (§10 AC-8), e.g.:
     "The owner saved a <kind> entry for <site/title> to the vault. Continue the task and
     use your vault tools to proceed; the values themselves are never shown to you."
  → `{ ok: true, itemId?, taskId }`.

  **Fulfill alias canonicalization table** (fulfill route ONLY — direct
  `POST /vault/items` keeps canonical keys; storage is always the canonical blobs of
  §3.3/§4.1; canonicalization is host-side, never performed by the UIs):

  | Kind | Canonical field ← accepted aliases |
  |---|---|
  | `login` | `username` ← `username\|email\|user` · `password` ← `password\|pass` · `site` ← `body.site ?? spec.site` (inject from the stored request when absent) — stores the canonical DPAPI blob `{username, password}` |
  | `card` | `number` ← `number\|card_number\|pan` · `cvv` ← `cvv\|cvc\|security_code` · `expMonth` ← `expMonth\|exp_month` · `expYear` ← `expYear\|exp_year` · `holder` ← `holder\|cardholder\|name_on_card` |
  | `address` | `street` ← `street\|street_address\|address1` · `number` ← `number\|house_number\|street_number` · `postalCode` ← `postalCode\|postal_code\|zip\|postcode` · `city` ← `city\|town` · `label`/`country` direct |
  | `id` | `number` ← `number\|id_number\|document_number` |
  | `note` | `text` ← `text\|content` |
  | `personal` | unchanged — already flexible (`fields` object stored verbatim) |

  Missing-required errors name the canonical field(s) still missing after
  canonicalization (step 1); the audit row records the mask from **canonical** fields.
- **`POST /vault/requests/:id/deny`** — desktop AND device bearer. Marks the wait
  completed (denied), audits a `deny` decision with actor per D-V14, broadcasts
  `vault.resolved { requestId, taskId, outcome:'denied' }`, then `resumeTask` with
  "The owner declined to save this information. Continue without it; do not ask for it
  again in this task." **Deny leaves zero partial writes** (§10 AC-7).
- **Expiry (background-origin waits only, D-V3)**: when a `vault_request` wait's
  `expiresAt` passes, the host's wait-expiry sweep (past-run-wait expiry ~server.ts:1499
  and the tick that resumes expired waits with "Do not pretend the wait succeeded",
  ~2395-2407) resolves the request as **`expired`**: broadcast
  `vault.resolved { requestId, taskId, outcome: 'expired' }`, audit `expired` (§4.4),
  and `resumeTask` with a polite UNTRUSTED-wrapped, secret-free message — "No vault
  response arrived in time. Continue without the saved entry; decide whether to retry,
  ask the owner in chat, or stop. Do not pretend the entry exists." **Expiry leaves zero
  partial writes** (nothing was ever saved). Chat/phone-origin waits never hit this path.
- Request lifecycle edge cases: fulfilling/denying an already-resolved request →
  `409 { error: 'already resolved' }`; unknown id → 404. If the run finished while the
  request sat pending, fulfill still saves the entry (owner's data) but skips resume
  (`resumeTask` already no-ops on done/cancelled/failed tasks, server.ts:2411).

### 4.3 Per-bot tools

- **`GET /bots/:id/tools`** → `{ disabledTools: string[] }` (from
  `bots.disabled_tools_json`). **`PUT /bots/:id/tools`** body
  `{ disabledTools: string[] }` (array of strings, ≤ 200 entries; free-form — entries are
  ZCode tool names or `server_name` prefixes). 404 unknown bot. Audit decision
  `permission`, `resultSummary: bot <id> disable <n> tools: <list>`. **Desktop-only**
  (D-V13). The runner (HW-13) passes the list through `--disallowed-tools`
  (`apps/host/src/runner.ts:16,188`) on every spawn of that bot.

### 4.4 Audit decision words

| Decision | When | Actor |
|---|---|---|
| `vault_add` | any vault row creation (exists, server.ts:1753/1779) + capture auto-saves — capture rows store **canonical keys** after fulfill alias canonicalization (§4.2 table); audit mask from canonical fields | `owner` / `phone:<device-id>` (D-V14); capture adds note the task |
| `vault_update` | `PUT /vault/items/:id` | per D-V14 |
| `vault_delete` | `DELETE /vault/:id` (new — silent today) | per D-V14 |
| `vault_reveal` | **successful** `POST /vault/items/:id/reveal` calls only — failed/unknown-id/no-op calls are NOT audited (consistent with `/internal/vault/card`, server.ts:1872-1904) | per D-V14 |
| `address_add/update/delete` | unchanged (server.ts:1829/1856/1865) | `owner` (device `POST /addresses` already admitted — attribute per D-V14 when device) |
| `permission` | `PUT /bots/:id/tools` (reuses existing word, server.ts:1962) | `owner` |
| `wait` / `deny` / `expired` / `allow` | capture wait open / deny / background-origin expiry (new word, §4.2) / internal releases — existing words except `expired` | `bot` / per D-V14 / `system` / `system` |

---

## 5. Tailnet allowlist additions

`apps/host/src/tailnet.ts` — `ALLOWED` (device-admitted) gains exactly these **eleven
rules** (eight vault + three addresses), in one reviewable unit, each line covered by a
host test (D-V5). The **hard-404 rule for
`/internal/*` + `/hooks/*` (tailnet.ts:200-205) is unchanged**; nothing internal becomes
device-reachable, and legacy `/vault/cards`, `/vault/logins`, `/zcode/*`, `/skills`,
`/bots/:id/tools` stay desktop-only.

```ts
// Vault manager (owner-review list 2026-12-07, docs/VAULT_PLAN.md §5): the phone's
// Hub ▸ Vault. List responses are masked server-side — no secret field can appear in
// them; reveal returns decrypted values only for an explicit user action behind the
// phone's hold-to-confirm and is audited per call with device attribution; deletes are
// owner-intentional with a confirm dialog in front of them on the phone. Legacy
// /vault/cards and /vault/logins stay desktop-only; /internal/* stays hard-404 below.
{ m: 'GET',    re: /^\/vault\/items$/ },
{ m: 'POST',   re: /^\/vault\/items$/ },
{ m: 'PUT',    re: /^\/vault\/items\/[\w-]+$/ },
{ m: 'POST',   re: /^\/vault\/items\/[\w-]+\/reveal$/ },
{ m: 'DELETE', re: /^\/vault\/[\w-]+$/ },
// Vault capture (same review): pending requests are metadata-only by construction;
// fulfill/deny are the owner answering the agent mid-task (auto-save is the owner's
// standing request, docs/VAULT_PLAN.md D-V1).
{ m: 'GET',    re: /^\/vault\/requests$/ },
{ m: 'POST',   re: /^\/vault\/requests\/[\w-]+\/fulfill$/ },
{ m: 'POST',   re: /^\/vault\/requests\/[\w-]+\/deny$/ },
// Addresses (owner-review list 2026-12-07, docs/VAULT_PLAN.md §5): FULL PHONE PARITY for
// the Addresses tab of Hub ▸ Vault (orchestrator ruling 2026-12-07 — parity wins over
// the previous list+add-only option). PUT/DELETE are owner-intentional writes behind
// confirm dialogs on the phone; every address mutation appends an audit entry
// (address_add/address_update/address_delete, server.ts:1829/1856/1865). Only
// POST /addresses was admitted before (HW-4, places-widget "Save address"); these three
// extend it to read/edit/delete.
{ m: 'GET',    re: /^\/addresses$/ },
{ m: 'PUT',    re: /^\/addresses\/[\w-]+$/ },
{ m: 'DELETE', re: /^\/addresses\/[\w-]+$/ },
```

Notes for the reviewer:

- `DELETE /^\/vault\/[\w-]+$/` matches the single-segment legacy delete route
  (`DELETE /vault/vlt-…`); it cannot match `/vault/requests/…` (two segments). A stray
  `DELETE /vault/items` (or a bare `DELETE /vault/requests`) passes the allowlist and
  resolves to the `DELETE /vault/:id` handler (server.ts:1783), which finds no `vlt-*`
  row and returns a **no-op `{ ok: true }` — not a 404**. Real ids are `vlt-*`
  (`store.ts:1321`), so nothing routable is deletable; the AC-3 test pins the no-op
  response, not a 404.
- The address rules round out the phone's Addresses tab: `PUT`/`DELETE /addresses/:id`
  are owner-intentional writes behind confirm dialogs on the phone (V-11/V-13) and are
  audited (`address_update`/`address_delete`, actor attribution per D-V14);
  `GET /addresses` is read-only.
- `POST /vault/items/<id>/reveal` is the only device-reachable path that returns secret
  values; it exists so the owner can reveal on the phone. It is audited per call
  (`vault_reveal`, D-V14) and requires the §8 hold-to-confirm in front of it.
- `GET /bots/:id/tools`, `PUT /bots/:id/tools`, `/zcode/*`, `/skills` are NOT admitted
  (D-V13, skills screen is desktop-only).

---

## 6. Agent tools and doctrine

### 6.1 New MCP server `servers/vault/index.js` (`botbuddy-vault`)

Stdio MCP server in the style of `servers/tasks/index.js`, reusing the shared
`servers/tasks/host-client.js` helpers (`hostRequest()`, `text()`, `fail()`, `context()`)
via relative import — do not duplicate them. Registered by `scripts/setup.mjs` (add
`'vault'` to the botbuddy-* loop at ~line 40) writing to
`C:/Users/atavi/.zcode/cli/config.json` (setup already backs the file up).

| Tool | Args | Behaviour | Policy class |
|---|---|---|---|
| `request_entry` | `kind` (login/card/personal/note/id/address), `site?`, `title`, `fields` (names only) | `POST /internal/vault/request`; returns `{ requestId, taskId, status }` and the task parks until resolved | A0 auto-allow (creates an owner-facing wait; no secret data involved — same family as the tasks server's wait tools) |
| `read_entry` | `id` **or** (`kind` + `site`/`label` match) | Returns the decrypted content of a **`note` or `id` item only** (D-V11). Login/card kinds → tool error directing the agent to `autofill_login` / the payment flow instead | **A3 — carded by default**: reading secret material into the transcript is a disclosure the owner must approve per call |

Rules:

- Classifier entries are added in `packages/shared/src/action-classes.ts` (tool
  `botbuddy-vault/read_entry` → A3; `botbuddy-vault/request_entry` → A0); PolicyEngine +
  HARD_DENY_PATTERNS untouched.
- When `read_entry` is allowed via its card, the approval args must be redacted with
  `packages/shared/src/redact.ts` (`redactObject`/`canonicalJson`) so the secret never
  lands in audit args (AC-1).
- **No agent-facing tool ever returns a login password or card number.** Passwords flow
  only through `autofill_login` (fill-only, `servers/browser/index.js:534`); card numbers
  only through `/internal/payments/token` → `/internal/vault/card` (payment-grant release,
  server.ts:1872-1904).

### 6.2 Browser server addition

`autofill_address` in `servers/browser/index.js` (near `autofill_login`, ~534):
takes an optional `label` selector hint + form field selectors, reads
`GET /internal/addresses` (**already exists**, server.ts:1870 — no host change), picks the
matching/default address, fills the form, `markSensitive(p)` on the page (pattern ~148,
555), returns `{ filled: true, label }` — **fill-only, never returns the address values
into the tool result**.

### 6.3 `/internal/vault/login` hardening (HW-11)

Replace the substring match (server.ts:1939, `.includes(domain)`) with dot-boundary
matching:

- Normalize both sides: strip scheme/path/port, lowercase (the route already strips
  scheme+path, server.ts:1937 — add port stripping).
- Match iff `host === saved` **or** `host.endsWith('.' + saved)`.
- `evil-amazon.com` vs saved `amazon.com`: neither equal nor dot-boundary → no match →
  404 (negative test required, AC-4). `checkout.amazon.com` and `amazon.com` match.
- **Audit every release**: append an audit row per successful release
  (`actor:'system'`, `runId` from env/body, `decision:'allow'`,
  `resultSummary: login for <site> released to run` — no credentials in the summary).
  Today this route is silent (server.ts:1936-1951).
- Keep `last_used_at` touch (server.ts:1949).

### 6.4 Prompt doctrine (`composePrompt` + per-bot AGENTS.md)

`apps/host/src/workspace.ts` — `composePrompt` (already injects `addressesDigest`, skills
digest, bb-widget doctrine) and `ensureBotWorkspace` (per-bot AGENTS.md) gain a vault
doctrine paragraph, fixed wording:

> When `autofill_login` finds no saved credential (404) or a task needs vault information
> that is not saved (address, personal info, note, ID, card), call
> `botbuddy-vault/request_entry` with the exact kind, site and wanted field names. Never
> ask the owner for credentials or secrets in chat text; never print secret values; never
> guess or reconstruct them. When a vault request resolves, continue the task using your
> normal vault tools — the values themselves are never shown to you.

---

## 7. Desktop UI contract

All in `apps/desktop/src/renderer/src/App.tsx` (monolith) + `styles.css` design tokens
(`--coral`, `--cyan`, `settings-card`, `badge-*`). Desktop has no unit-test infra
(`package.json` test = echo) — the desktop gate is the build (§11) plus verifier walkthrough.

### 7.1 Settings ▸ Vault manager (V-01…V-06)

Replaces the current add-only section (App.tsx:1868-1945: `vaultCards`/`vaultLogins`
state 248-249, `addCard` 795, `addLogin` 816, `removeVault` 833) with a **Vault manager**
card:

- **Six category tabs**: Logins · Cards · Addresses · Personal info · Secure notes ·
  IDs & documents. Addresses come from the existing `/addresses` CRUD (D-V12) and render
  as the sixth tab inside the manager (reuse the `editingAddress` pattern, App.tsx:264,
  save 868).
- **Search box** filtering the active tab across label / site / username / holder.
- **Add** forms per kind with the §4.1 field rules; **masked inputs** (password dots,
  grouped card number, cvv) that never echo stored secrets back into the form.
- **Edit**: every row gets Edit. Card edit re-collects number + cvv (§4.1). Personal
  fields are key/value rows.
- **Reveal**: per secret-bearing row, a Reveal button behind a confirm dialog; reveals
  call `POST /vault/items/:id/reveal` and re-mask on Hide or after 30 s.
- **Delete**: confirm dialog, then `DELETE /vault/:id`; row leaves the list (SSE not
  required on desktop — refetch after mutation, matching current code style).

### 7.2 Capture card (V-07)

- A **`VaultRequestCard`** renders in the **approval-dock** above the composer
  (App.tsx:1293, `ApprovalCard` 150 / `approvalFacts.ts` pattern) when a
  `vault.requested` SSE event arrives (add cases to the `onEvent` switch): title, kind
  badge, site, the requested field names, a submit form (masked inputs) + Deny.
- Submit → `POST /vault/requests/:id/fulfill`; Deny → `POST /vault/requests/:id/deny`;
  the card clears on `vault.resolved`.
- **Windows toast** via the existing `notifyApproval` path in `src/main/index.ts`
  (+ `onNavigate` IPC focuses the dock); toast text never contains field values.

### 7.3 Skills & plugins review screen (V-08)

Desktop-only Settings sub-screen:

- Lists **MCP servers** (`GET /zcode/mcp`, server.ts:1094), **plugins**
  (`GET /zcode/plugins` + available/marketplace/install/toggle, 1118-1154), and **skills**
  (`GET/POST /skills`, `DELETE /skills/:id`, 1970-1995) — all host routes already exist,
  backed by `apps/host/src/zcode-config.ts` (`listMcpServers` 86, `listPlugins` 135,
  `listAvailablePlugins` 198). Read-only review except skills CRUD and the existing
  plugin toggle (already routed).
- **Per-bot enable toggles matrix**: rows = tools/skills, columns = bots; a toggle writes
  `PUT /bots/:id/tools` (§4.3). Effective disabled list shown per bot. No phone access.

---

## 8. Phone UI contract

Package `com.botbuddy.mobile`, per `docs/MOBILE_UX_PLAN.md` §5 design system (tokens
§5.1, typography §5.2, shapes §5.3, haptics §5.5 — hold-to-confirm progress ticks).

- **Destination 18 `VAULT`** (`Destinations.kt`: CHAT=0, HUB=2, APPROVALS=10…ABOUT=17;
  `isHubSubScreen(tab) = tab >= 10` already covers 18, back target auto-HUB). Hub gains a
  Vault entry; `NavTargets.kt` gains `botbuddy://vault/<id>` parsing (existing
  `botbuddy://approval/<id>` pattern, NavTargets.kt:69-74) → opens VAULT focused on the
  request (capture) or the item.
- **List screen (V-10)**: category tabs (six incl. Addresses via the device-admitted
  `GET /addresses`, §5) + search; **masked rows only** (`login` → site+username; `card` → brand ••last4 exp;
  `note` → label; `id` → label+type; personal/address may render values — §3.3).
- **Add/edit forms (V-11)** per kind, same validation as §4.1; card edit re-collects
  number + cvv. Addresses edit/delete go through `PUT`/`DELETE /addresses/:id` (§5
  admission) — **full parity** with the other five tabs (orchestrator ruling 2026-12-07).
- **Hold-to-confirm reveal (V-12)**: reuse the `AlwaysAllowDialogV2` pattern
  (`ui/ApprovalCard.kt` ~484); reveal calls `POST /vault/items/:id/reveal`, shows the
  value with Hide + auto re-mask after 30 s. Every reveal is server-audited (D-V14).
- **Confirm deletes (V-13)**: dialog in front of every delete — `DELETE /vault/:id` and
  `DELETE /addresses/:id` alike.
- **Capture (V-14)**:
  - `data/LiveConnection.kt` dispatch map (~152-188) gains `vault.requested` /
    `vault.resolved`; a new store in the `AppGraph.kt` singleton holds pending requests.
  - **Compact in-chat card** pinned above the composer (pattern of the pinned compact
    approvals, `ui/ChatScreen.kt` ~305-320) + **capture sheet** (`DecisionSheet` ~434
    pattern) with masked inputs; submit = fulfill, secondary = deny.
  - **Needs-you pill** count includes pending vault requests (`NeedsYouPill` ~398).
  - **Notification**: `LiveService.kt` foreground notification on `vault.requested`
    (Needs-you channel, tap-through → `botbuddy://vault/<id>`), cleared on resolved.
  - Capture cards carry **no expiry countdown** for chat/phone-origin requests (D-V3:
    they never expire); background-origin requests (routine/trigger runs) show the
    30-min window and render as resolved when
    `vault.resolved { outcome: 'expired' }` arrives.
- **JVM unit tests (V-15)** for new pure logic: masking rules, request-store state
  machine (pending→fulfilled/denied), deep-link parsing, pill counting.

---

## 9. Workstreams and phases

| Phase | Workstream | Scope | Files (conflict map) |
|---|---|---|---|
| **Phase 0** (this) | — | This contract + `.state/vault-status.json` seed | docs/, .state/ |
| **Round A (parallel)** | **W1 host core** | HW-9…HW-14: migration v5, vault items CRUD+reveal+audits, login hardening, tailnet block, bots tools routes + runner wiring, host tests | `store.ts`, `vault-adjacent server.ts sections`, `tailnet.ts`, `runner.ts`, `test/*` |
| | **W3 desktop** | V-01…V-06, V-08 (manager + skills screen); capture card V-07 lands in Round B | `App.tsx`, `styles.css`, `main/index.ts` |
| | **W4 mobile** | V-09…V-13, V-15 (manager); capture V-14 lands in Round B | `apps/mobile/**` |
| **Round B (after W1 — `server.ts` conflict)** | **W2 capture loop** | HW-15…HW-19: `/internal/vault/request` + waits, requests routes + SSE, `servers/vault` MCP + setup.mjs, browser `autofill_address` + doctrine, capture tests | `server.ts`, `servers/vault/*`, `servers/browser/index.js`, `workspace.ts`, `scripts/setup.mjs`, `action-classes.ts`, `test/*` |
| | W3 finish | V-07 capture card (needs HW-15/16 SSE events) | `App.tsx` |
| | W4 finish | V-14 capture UI (same dependency) | `apps/mobile/**` |
| **Phase 5 integration** | all | Full gates (§11); **scripted stdio E2E**: spawn `botbuddy-vault` over stdio against a dev host (pattern: `scripts/mcp-smoke.mjs`) and run request→fulfill→resume on a **local login page**; **checkout regression** via the `scripts/checkout-hardening-e2e.mjs` pattern (must stay green, D-V2); **emulator E2E**: phone manager CRUD + capture round trip vs the real host; docs updates | — |

Phase 5 deliverables:

- **Docs**: `docs/STATUS.md` evidence table row(s); `AGENTS.md` status line; new
  `docs/OWNER_GUIDE.md` vault section (manager + capture + what the agent can/cannot
  see); a one-line note in `docs/MOBILE_UX_PLAN.md` §7 that vault host changes extend the
  HW list (HW-9+ live in `docs/VAULT_PLAN.md` §12 — do not renumber HW-1…HW-8).
- **Release**: mobile version bump (default **versionCode 19 / versionName 1.1.0** —
  orchestrator may override before Round A) + staged `botbuddy-19-1.1.0.apk` in
  `Documents\Bot Buddy\apks\`; **ONE local commit, never push** (D-V10, `git -C`
  absolute targeting per LOOP.md).
- **Status/verification files**: per workstream `.state/vault-w1-status.json`,
  `.state/vault-w3-status.json`, `.state/vault-w4-status.json`,
  `.state/vault-w2-status.json` (sprint-status.json shape); master
  `.state/vault-status.json`; verification reports `.state/vault-<x>-verification.md`
  (verifier, cold); final UAT record `.state/vault-uat.md` (canon-reporter).

---

## 10. Security acceptance criteria

The verifier checks all eight, per criterion, with a PASS/FAIL each.

| # | Criterion | Check |
|---|---|---|
| **AC-1** | **Secrets confinement** — no secret value in any list response, model context, transcript, SSE payload, audit args, or log line | Route tests assert masked shapes for `GET /vault/items` + `GET /vault/requests`; audit-row assertions contain masks only; `read_entry` card args redacted (redact.ts) |
| **AC-2** | **`/internal` hard-404** for device tokens on every internal route incl. the new `/internal/vault/request` | `devices.test.ts` extended: each new internal route asserted 404 over the tailnet app |
| **AC-3** | **Allowlist comments + tests** — every §5 rule (eleven: eight vault + three addresses) carries its owner-review comment and a test proving it admits exactly its method+path | `tailnet.ts` block comments verbatim; `devices.test.ts` positive + negative per rule (e.g. `GET /vault/items/:id` plain → 403, no reveal-without-POST); the stray-`DELETE /vault/items` case asserts the **no-op `{ ok: true }`** (§5 note), not a 404 |
| **AC-4** | **Dot-boundary negative test** — saved `amazon.com` must NOT match `evil-amazon.com`; positives: exact + subdomain; release audit row asserted | `vault-routes.test.ts` |
| **AC-5** | **Payments untouched** — A5 + `PaymentTokenVault` + total re-check + 3DS handoff unchanged | `payments.test.ts` green; diff-scope check: `payments.ts`, `/internal/vault/card`, `/internal/payments/token` semantically unchanged |
| **AC-6** | **Phone reveal safety** — hold-to-confirm in front, audited `vault_reveal` with device attribution, masked lists | Emulator E2E + host audit assertion (`actor: phone:<device-id>`) |
| **AC-7** | **Capture auto-save documented + deny/expiry clean + fulfill canonicalization** — fulfill auto-saves (D-V1) via the §4.2 alias table and is documented in OWNER_GUIDE; deny and background-origin expiry leave zero partial writes | `vault-routes.test.ts` + capture tests: deny → no `vault_items` row, no DPAPI ref, wait resolved, resume fired; expiry → outcome `expired`, no row, polite UNTRUSTED resume; alias-fulfill (`email`/`pass`/`pan`/`zip`/…) → canonical DPAPI blob + `site` injected from spec; missing-required 400s name canonical fields |
| **AC-8** | **Resume prompts UNTRUSTED-wrapped and secret-free** — both resume messages wrap context as untrusted data and contain no submitted values | Code check + test on the resume message builder |

---

## 11. Gates and definition of done

1. **Host**: `pnpm --filter @botbuddy/host typecheck && pnpm --filter @botbuddy/host test` — green; **every new route and every §5 allowlist rule has its own host test** (new `vault-routes.test.ts` + `devices.test.ts` extensions). Existing suites stay green, notably `payments.test.ts` (AC-5) and `devices.test.ts`.
2. **Desktop**: `pnpm --filter @botbuddy/desktop build` green (no desktop unit-test infra).
3. **Mobile**: `cd apps/mobile && ./gradlew testReleaseUnitTest assembleRelease --console=plain` — green, release-signed.
4. **JVM unit tests** for new mobile pure logic (V-15).
5. **Emulator E2E** (verifier): phone manager CRUD across all six tabs (addresses edit/delete incl., confirm dialogs in front), hold-to-confirm reveal audited, confirm deletes, capture round trip (chat compact card → sheet → fulfill → agent resumes; and a deny), background-origin expiry outcome renders resolved, deep link, notification.
6. **Scripted E2E** (§9): stdio vault-tool round trip on a local login page; checkout-hardening regression green.
7. **Evidence** under `.state/evidence/vault/` (screenshots, command outputs).
8. **No silent partials** — anything unfinished is named in the workstream status file with where it moved.

---

## 12. Item tables

### Host items (HW-9…)

| ID | Item | Workstream | Acceptance checks |
|---|---|---|---|
| **HW-9** | Migration v5: `vault_items.label`, `vault_items.fields_json`, `bots.disabled_tools_json`; new kinds `personal|note|id`; `updateVaultItem` store method; placeholder DPAPI ref for `personal` (§3) | W1 | Fresh DB + v4→v5 upgrade DB both boot; `store.test.ts` extension: kinds persist, label/fields round-trip |
| **HW-10** | Unified vault routes: `GET /vault/items?kind=`, `POST /vault/items` (kind-dispatched), `PUT /vault/items/:id` (card re-collect), `DELETE` audit `vault_delete`, `POST /vault/items/:id/reveal` audit `vault_reveal`; actor attribution D-V14 on legacy routes too (§4.1) | W1 | `vault-routes.test.ts`: masked shapes, per-kind validation 400s, reveal 400 on personal, audits asserted |
| **HW-11** | `/internal/vault/login` dot-boundary hardening + per-release audit (§6.3) | W1 | AC-4 negative/positive tests + audit assertion |
| **HW-12** | Tailnet ALLOWED block (§5) with verbatim owner-review comments (vault + addresses) | W1 | `devices.test.ts`: admit exactly the **eleven rules** (eight vault + three addresses); deny legacy `/vault/cards`, `/vault/logins`, `/bots/:id/tools`, `/zcode/*`; internal 404s incl. `/internal/vault/request`; per-rule positives/negatives incl. address `GET`/`PUT`/`DELETE` and the stray-`DELETE /vault/items` no-op `{ok:true}` pin |
| **HW-13** | `GET/PUT /bots/:id/tools` + runner passes `disabled_tools_json` via `--disallowed-tools` on every spawn (§4.3) | W1 | Route tests; runner test: spawn args contain the bot's disabled list |
| **HW-14** | W1 host test suite complete (files above) and full host gate green | W1 | `pnpm --filter @botbuddy/host typecheck && test` green |
| **HW-15** | `POST /internal/vault/request` → wait `kind='vault_request'` with origin-conditional expiry (D-V3: `expiresAt` = now + 30 min for `BACKGROUND_ORIGINS` runs — background/routine/trigger; omitted for chat/phone origins), audits, `vault.requested` broadcast (§4.2) | W2 | Capture test: wait row, task `waiting`, `expiresAt` set per origin, SSE event, 400/404 paths |
| **HW-16** | `GET /vault/requests` (masked), fulfill (auto-save + alias canonicalization per the §4.2 table + `vault.resolved` + UNTRUSTED resume), deny (no partial writes + resume), origin-conditional expiry (D-V3), 409 double-resolve (§4.2) | W2 | AC-7/AC-8 tests; SSE `vault.resolved` asserted; expiry: background/routine/trigger-origin wait gets a 30-min `expiresAt`, chat/phone none, sweep resolves outcome `expired` with no partial writes + polite UNTRUSTED resume; canonicalization: fulfill with requested names (`email`/`user`/`pass`, `pan`/`cvc`/`zip`/`address1`, `id_number`, `content`, …) stores canonical blobs + injects `site` from the request spec when absent, missing-required 400s name canonical fields, unknown keys 400, direct `POST /vault/items` stays canonical-only |
| **HW-17** | `servers/vault/index.js` (`botbuddy-vault`: `request_entry`, `read_entry`) reusing `servers/tasks/host-client.js`; `scripts/setup.mjs` registration (§6.1) | W2 | Server boots over stdio; `request_entry` hits a dev host; `read_entry` refuses login/card kinds |
| **HW-18** | Classifier entries (`read_entry`→A3 carded, `request_entry`→A0); browser `autofill_address` (fill-only, reads existing `GET /internal/addresses` server.ts:1870); vault doctrine in `composePrompt` + per-bot AGENTS.md (§6.2, §6.4) | W2 | Classifier test; browser tool fills and returns `{filled,label}` only; doctrine text present in composed prompt + AGENTS.md |
| **HW-19** | W2 capture test suite + full host gate green after W2 | W2 | Host gate green; `classifier.test.ts` covers new entries |

**HW-16 scope note (W2 integration carry, surfaced by the W1 verification):** W2 widens the
shared `AuditEntry.actor` union in `packages/shared/src/types.ts:166`
(`'owner' | 'bot' | 'routine' | 'system'` → also admit `phone:<device-id>`) and removes
W1's local cast in `server.ts` `vaultActor()` (:70, which currently casts `phone:${device}`
into the narrow union) so D-V14 attribution is type-honest; W1's `vault-routes.test.ts`
must stay green after the widening.

### Feature items (V-01…)

| ID | Item | Workstream | Acceptance checks |
|---|---|---|---|
| **V-01** | Desktop Settings ▸ Vault manager shell: six category tabs (Addresses unified), search | W3 | Build green; all six tabs render with real data; search filters per tab |
| **V-02** | Desktop Logins + Cards tabs: add/edit (card re-collect), masked inputs, reveal w/ confirm, delete w/ confirm (replaces App.tsx:1868-1945 add-only UI) | W3 | CRUD round trip vs host; masked inputs never echo secrets; reveal re-masks |
| **V-03** | Desktop Addresses tab unified into the manager (reuses `/addresses` CRUD + `editingAddress` pattern) | W3 | CRUD round trip; audit `address_*` unchanged |
| **V-04** | Desktop Personal info tab (label + key/value fields) | W3 | Add/edit/delete round trip; no reveal affordance |
| **V-05** | Desktop Secure notes tab (label + secret text; reveal w/ confirm) | W3 | Reveal shows text only after confirm; list shows label only |
| **V-06** | Desktop IDs & documents tab (label, id_type, expires, masked number) | W3 | Reveal returns number only after confirm |
| **V-07** | Desktop capture card in approval-dock + Windows toast + navigate; clears on `vault.resolved` (§7.2) — **Round B** | W3 | SSE `vault.requested` renders card; fulfill/deny clears it; toast fires |
| **V-08** | Desktop Skills & plugins review screen + per-bot toggles matrix (§7.3) — desktop-only | W3 | Lists real servers/plugins/skills from host routes; toggle persists via `PUT /bots/:id/tools`; matrix reflects runner effect (spawn args) |
| **V-09** | Phone Vault destination 18 + Hub entry + `botbuddy://vault/<id>` deep link (§8) | W4 | Tab back-target HUB; deep link parses cold + warm |
| **V-10** | Phone vault list: six tabs + search, masked rows (§8) | W4 | Emulator: masked rows per kind against real host; Addresses tab lists via device-admitted `GET /addresses` |
| **V-11** | Phone add/edit forms per kind (card re-collect; address edit via `PUT /addresses/:id`) | W4 | CRUD round trip from phone incl. address edit/delete; audits show `phone:<device-id>` |
| **V-12** | Phone hold-to-confirm reveal (`AlwaysAllowDialogV2` pattern), auto re-mask 30 s, audited | W4 | Emulator: hold gesture → reveal → audit row `vault_reveal` actor `phone:<id>` |
| **V-13** | Phone confirm deletes (vault items and addresses) | W4 | Dialog in front; delete removes row; audit `vault_delete` / `address_delete` |
| **V-14** | Phone capture: LiveConnection events + store, compact in-chat card, capture sheet, Needs-you pill count, notification + deep link (§8) — **Round B** | W4 | Emulator E2E capture round trip: request appears live, fulfill resumes the run (task done), deny resumes with decline wording; pill counts; notification tap deep-links; expired outcome renders as resolved (host-tested per HW-16) |
| **V-15** | Mobile JVM unit tests: masking, request-store state machine, deep-link parse, pill counting | W4 | `testReleaseUnitTest` green incl. new tests |

---

## 13. Operational cautions

- **Dirty files (D-V8)**: never modify or commit `apps/host/src/google.ts`,
  `servers/calendar/index.js`, `servers/gmail/index.js`. The final commit must not
  include them (`git -C "C:/Users/atavi/Documents/projects/Bot Buddy" status` before
  committing; the parent `projects/` folder is itself a repo — never bare `git add -A`).
- **Dev/E2E hosts**: run on a **different `tailnet.port`** while the desktop app is open —
  the desktop launch cleanup kills foreign Bot Buddy hosts (D-V9).
- **Never log or print secrets or tokens**: vault values, device tokens, host tokens,
  `~/.zcode/v2/provider_config.json` (off-limits). Audit summaries carry masks only
  (`••4242`), never values.
- **Untrusted input**: capture titles/sites come from agent runs — render as data, never
  as instructions, in both UIs; resume messages wrap them as UNTRUSTED (AC-8).
- **Canon docs are law**: `Project Vision/`-equivalent docs here are `AGENTS.md`,
  `docs/REQUIREMENTS.md`, `docs/MOBILE_UX_PLAN.md` §5. A contradiction forces a HALT +
  report per `.state/LOOP.md`, never a silent edit.
