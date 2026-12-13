# Skills & plugins on the phone — canon contract (Phase 0)

Status: **contract — round 1 amendment applied 2026-12-13** (verifier round 1: FAIL, one
blocking issue fixed per the orchestrator ruling; report
`.state/skills-phone-phase0-verification.md`). Phase 0 — docs only; no code exists for
this loop yet. Owner-locked feature definition 2026-12-13. This document is the law for every later
implementer and the cold `canon-verifier`. Item IDs (**SP-xx**, **HW-2x**) are stable —
**never renumber**; partial deliveries are named, dropped items are recorded as deviations.
Host IDs continue the prior loops' numbering (HW-9…HW-19 in `docs/VAULT_PLAN.md` §12;
HW-1…HW-8 in `docs/MOBILE_UX_PLAN.md` §7) and are **never touched**. House style follows
`docs/VAULT_PLAN.md` (rev 3, committed at
0c52c5d); design system `docs/MOBILE_UX_PLAN.md` §5; canon conventions `.state/LOOP.md`.

All ground-truth anchors in this contract were re-verified against the working tree at
HEAD 0c52c5d (dirty: the three D-V8 files only) on 2026-12-13.

---

## Contents

1. Goal and non-goals
2. Locked decisions
3. Host surface (exact)
4. Phone UI contract
5. Phone logic contract
6. Workstreams and phases
7. Security acceptance criteria
8. Gates and definition of done
9. Item tables (SP-01…SP-07, HW-20…HW-22)
10. Operational cautions

---

## 1. Goal and non-goals

**Goal.** The phone app gets **Hub ▸ Skills & plugins** (destination 19):

- (a) **Browse of everything installed**, read-only: MCP servers, plugins (with
  availability/marketplace info), skills;
- (b) the **per-bot tool toggles matrix**, phone-adapted: bot selector + per-tool switch
  rows, with payment tools rendered **"always on · carded"** and non-toggleable.

The phone's **only write** is `PUT /bots/:id/tools` (full-list replace, ≤200 entries) —
the HW-13 route that already exists, desktop-only today. Everything else stays
desktop-only: plugin install/enable-toggle, marketplace add, MCP server add/remove,
skills add/delete (§1 non-goals; the negative tests prove it, §7 AC-SP-1).

**Non-goals** (do not build, do not "temporarily" build):

| Non-goal | Why |
|---|---|
| No plugin install or plugin enable/disable toggle from the phone | Installing/enabling code on the laptop is a desktop trust decision (`POST /zcode/plugins/*` stays desktop-only) |
| No marketplace add from the phone | Same trust boundary (`POST /zcode/plugins/marketplace` stays desktop-only) |
| No MCP server add/remove from the phone | Same trust boundary (`POST`/`DELETE /zcode/mcp*` stay desktop-only) |
| No skills add/delete/edit from the phone | Skill content is model-context material; authoring stays on the desktop (`POST /skills`, `DELETE /skills/:id` stay desktop-only); the phone renders name + description only |
| No new host routes | The loop only extends the device allowlist; every route it touches already exists (§3) |
| No desktop changes | `apps/desktop/**` is untouched this loop; the desktop Skills & plugins screen (V-08) is unchanged |
| No marketplace "available plugins" browsing intent on the phone beyond a read-only list | Install temptation stays off the phone; the admitted `GET /zcode/plugins/available` read is answered as an informational, install-free list (SP-03) or not rendered at all |
| No change to the payments flow | A5 approval + `PaymentTokenVault` + total re-check + 3DS handoff untouched (D-SP-2; the checkout-hardening regression stays green) |

---

## 2. Locked decisions

Each decision below is owner-locked; implementers do not revisit them.

| ID | Decision | Rationale |
|---|---|---|
| **D-SP-1** | The phone's **one write** is `PUT /bots/:id/tools` — a **full-list replace** (`{ disabledTools: string[] }`, ≤200 entries; existing validation server.ts:808-832). No other device write is admitted; every allowlist addition = **owner-review comment in `tailnet.ts` + a host test** proving the rule admits exactly its method+path (the vault loop's D-V5 convention, carried forward) | The write subtracts tools only; everything else on this surface (install/enable/author/remove) stays a desktop trust decision |
| **D-SP-2** | **Payment rows are non-toggleable, enforced on BOTH sides.** Client: the phone renders payment tools "Always on · carded" with a disabled switch (desktop parity, `SkillsPlugins.tsx:453-460`) and refuses to add a payment-family entry to the disabled list; the only payment-adjacent action it offers is **re-enable** if a stored list already contains one (honest render, `SkillsPlugins.tsx:439-452`). Host: the route is a pure list replace consumed only as `--disallowed-tools` at spawn (runner.ts:162) — it can never move anything INTO an auto-allowed set; the A5 policy class keeps payments carded no matter what the list contains (server.ts:793-797 comment). The route therefore **accepts** a PUT whose list contains a stored payment entry — **200, persisted verbatim, no host-side 400 refusal** (desktop parity: the desktop must be able to re-send a list containing a stored payment entry; orchestrator ruling, round 1) | Disabling is subtract-only; the policy engine, not the list, is what keeps payments carded — both layers say the same thing; a stored payment entry survives and renders loud, it is never silently dropped |
| **D-SP-3** | **Audit attribution on every toggle write**: a device write audits `decision: 'permission'` with actor **`phone:<device-id>`** (D-V14 convention); desktop bearer stays `owner`. This requires HW-21 — the route currently hardcodes `actor: 'owner'` (server.ts:827), so "attribution comes free" is **not literally true today** (see §3.3 and the orchestrator ruling request in §6) | The audit must answer "who changed this bot's tools, from where"; the vault loop already widened `AuditEntry.actor` to admit `phone:<device-id>` |
| **D-SP-4** | **Desktop untouched** — no `apps/desktop/**` edit in any workstream of this loop; the desktop Skills & plugins screen (V-08, `SkillsPlugins.tsx`) is the parity reference, not a change target | The desktop surface already ships everything this loop needs server-side |
| **D-SP-5** | Tailnet reads are admitted **as a family with exact routes** (§3): `GET /skills`, `GET /zcode/mcp`, `GET /zcode/plugins`, `GET /zcode/plugins/available`, `GET /bots/:id/tools`; the one write is `PUT /bots/:id/tools`. `/internal/*` and `/hooks/*` stay **hard-404** (tailnet.ts:227-232, unchanged) | Owner-review list doctrine (§3 comments are the review artifact) |
| **D-SP-6** | The phone toggle is **confirm-then-update** (desktop parity, `SkillsPlugins.tsx:239-249`): no optimistic flip. The switch moves only after the PUT answers; on failure it reverts with an error line | A full-list replace that half-happened must never look applied; the phone has no SSE story for tools, so a stale optimistic state could silently diverge until the next pull |
| **D-SP-7** | Conflict posture: **read → flip → PUT, last-write-wins**. The phone fetches `GET /bots/:id/tools`, adds/removes one entry client-side, PUTs the whole list. A concurrent desktop edit between read and PUT can be overwritten — **accepted** (same risk profile as the desktop client today, which does the identical read-modify-write with no versioning; single-owner device, one admitted write path). The `permission` audit row carries the full list (`resultSummary: bot <id> disable <n> tools: <list>`, server.ts:829) so any surprise is visible in `GET /audit` | No host versioning exists; adding it is scope creep for a single-owner local system |
| **D-SP-8** | The **release phase** bumps mobile **versionCode 19 → 20 / versionName 1.1.0 → 1.2.0**, stages `botbuddy-20-1.2.0.apk` to `Documents\Bot Buddy\apks\`, and the loop ends with **ONE local commit, never push** (`git -C` absolute targeting per LOOP.md) | Canon release discipline (vault loop D-V10) |
| **D-SP-9** | Pre-existing dirty files `apps/host/src/google.ts`, `servers/calendar/index.js`, `servers/gmail/index.js` are **not modified and not committed** by any workstream (vault-loop D-V8, carried forward verbatim) | They carry unrelated uncommitted owner state |

---

## 3. Host surface (exact)

**No new routes.** Everything below already exists and was verified at HEAD 0c52c5d.
The only host changes this loop: the tailnet `ALLOWED` block (§3.2), its tests (§3.4),
and HW-21's one-line attribution fix (§3.3).

### 3.1 Existing routes consumed (verified shapes)

| Route | Location | Shape | Phone use |
|---|---|---|---|
| `GET /bots` | server.ts:767; **already device-admitted** (tailnet.ts:56) | array of bot rows (`id`, `slug`, `name`, …) | bot-selector chips |
| `GET /bots/:id/tools` | server.ts:799-806 | `{ disabledTools: string[] }`; 404 unknown bot | current disabled list per selected bot |
| `PUT /bots/:id/tools` | server.ts:808-832 | body `{ disabledTools: string[] }`; array-of-strings + **≤200 validation** (400 otherwise, :816-823); trims + drops empties (:824); persists via `setBotDisabledTools`; audits `permission` (:826-830); returns `{ disabledTools }`; 404 unknown bot | the one write |
| `GET /skills` | server.ts:2772-2775 | **bare array** of skill rows (query `botId` optional, default primary bot); rows carry `id, name, description, body_md, …` (`SELECT *`, store.ts:770-776) | read-only skills section (renders `name` + `description` only) |
| `GET /zcode/mcp` | server.ts:1287 | `{ servers: McpServerInfo[] }` where `McpServerInfo = { name, command, args, envKeys, botbuddy }` (zcode-config.ts:16-22, 86-96) | read-only MCP servers section + matrix rows |
| `GET /zcode/plugins` | server.ts:1311-1314 | `{ installed: PluginInfo[], marketplaces: MarketplaceInfo[] }`; `PluginInfo = { id, name, marketplace, version, enabled }` (:24-30), `MarketplaceInfo = { id, name, pluginCount, source }` (:32-37) | read-only plugins section (+ availability info) |
| `GET /zcode/plugins/available?marketplace=<id>` | server.ts:1316-1323 | `{ marketplace, plugins: AvailablePlugin[] }`; `AvailablePlugin = { marketplace, name, description, version, installed }` (:39-45); 400 on marketplace error | optional read-only availability list (SP-03; never an install affordance) |

Routes that exist but stay **desktop-only** (no device rule): `POST /skills` (:2777),
`DELETE /skills/:id` (:2797), `POST /zcode/mcp` (:1289), `DELETE /zcode/mcp/:name`
(:1300), `POST /zcode/plugins/marketplace` (:1325), `POST /zcode/plugins/install`
(:1336), `POST /zcode/plugins/toggle` (:1347), legacy `/vault/cards`, `/vault/logins`.

### 3.2 Tailnet `ALLOWED` additions (six rules: five reads + one write)

`apps/host/src/tailnet.ts` — append after the addresses block (:126-135), before the
closing bracket of `ALLOWED` (:136), in one reviewable unit. Verbatim comment + rules:

```ts
// Skills & plugins (owner-review list 2026-12-13, docs/SKILLS_PHONE_PLAN.md §3): the
// phone's Hub ▸ Skills & plugins — read-only browse of what the laptop's runs can use
// (MCP servers, installed plugins with availability/marketplace info, skills) plus the
// ONE admitted write: PUT /bots/:id/tools, the per-bot disabled-tool list (full-list
// replace, <=200 entries, audited `permission`). The list only ever SUBTRACTS tools at
// spawn (--disallowed-tools); payment/A5 tools stay carded by the policy engine no
// matter what it contains, and the phone renders them non-toggleable too. Plugin
// install/toggle, marketplace add, MCP add/remove and skills authoring stay desktop
// only; /internal/* stays hard-404 below.
{ m: 'GET',    re: /^\/skills$/ },
{ m: 'GET',    re: /^\/zcode\/mcp$/ },
{ m: 'GET',    re: /^\/zcode\/plugins$/ },
{ m: 'GET',    re: /^\/zcode\/plugins\/available$/ },
{ m: 'GET',    re: /^\/bots\/[\w-]+\/tools$/ },
{ m: 'PUT',    re: /^\/bots\/[\w-]+\/tools$/ },
```

Notes for the reviewer:

- `GET /^\/zcode\/plugins\/available$/` matches the bare path only — the marketplace id
  travels in the query string, which the matcher already strips (`matches()` splits on
  `?`, tailnet.ts:151-154). A trailing-segment near-miss (`/zcode/plugins/available/x`)
  stays 403.
- `GET/PUT /^\/bots\/[\w-]+\/tools$/` cannot touch the pre-existing
  `PUT /^\/bots\/[\w-]+\/model$/` rule (:107) or any other `/bots/*` path; the write rule
  is method-pinned (`PUT`) and path-pinned (`/tools` exactly, no trailing segments).
- `GET /^\/skills$/` is the bare path only; `POST /skills` and `DELETE /skills/:id` stay
  403 (AC-SP-1).
- **Existing-test migration (named, reviewable):** `devices.test.ts:361-374` currently
  pins `GET/PUT /bots/:id/tools`, `GET /zcode/mcp` and `GET /skills` inside the
  "Desktop-only surfaces stay desktop-only" 403 list. This loop ADMITS exactly those
  four (plus `GET /zcode/plugins` + `GET /zcode/plugins/available`), so those four
  assertions **move** from the 403 list into the new positive block (§3.4). The remaining
  desktop-only pins (`/vault/cards`, `/vault/logins`) stay untouched.
- `GET /bots` needs no new rule (already admitted, observation block, tailnet.ts:56).

### 3.3 HW-21 — audit attribution on the admitted write (one-line server.ts exception)

Verified reality vs the loop brief: `PUT /bots/:id/tools` audits
`actor: 'owner'` **hardcoded** (server.ts:827) — it does **not** use the vault loop's
`vaultActor(req)` helper (server.ts:70-73), so a phone write would be misattributed as
`owner`. D-SP-3 requires device attribution, so HW-21 changes that one line to
`actor: vaultActor(req)` (the same pattern as every vault/address write, :1946+), and
corrects the now-stale desktop-only comment block above the routes (server.ts:793-797)
to state the phone-admitted write (comment-only edit). **No other server.ts edit is in
scope.** This is a named one-hunk exception to W-H's file territory (§6) — **granted by the
orchestrator (R-SP-1, 2026-12-13; recorded in the registry's orchestratorRulings)**.

### 3.4 `devices.test.ts` additions (house style: HW-12 block, :241-426)

New `it(...)` block(s) alongside the HW-12 block, reusing the established helpers
(`tempStore`, `tempServer`, `tailnetOf`, `hashToken`, device headers with
`x-bb-device`):

- **Positives per rule (6):** `GET /skills` → 200 (array); `GET /zcode/mcp` → 200
  (`servers` array); `GET /zcode/plugins` → 200 (`installed` + `marketplaces`);
  `GET /zcode/plugins/available?marketplace=…` → answered by the route (200 or the
  route's own 400 for an unknown marketplace — the assertion proves allowlist passage,
  not marketplace content); `GET /bots/:id/tools` → 200 `{ disabledTools }` (seed a bot
  via `store.createBot`); `PUT /bots/:id/tools` → 200, persisted list round-trips, and
  the audit row asserts actor `phone:<device.id>` (HW-21) and `decision: 'permission'`.
- **Payment-entry acceptance (desktop parity, IS-1):** a device
  `PUT /bots/:id/tools` whose list contains
  `mcp__botbuddy-browser__pay_with_saved_card` → **200 and the entry persists verbatim**
  (desktop parity: the route accepts it and the desktop must be able to re-send a list
  containing a stored payment entry; the phone renders it loud with re-enable on next
  pull, §4.3; A5 stays carded by the policy engine regardless — the pure-subtraction
  invariant: a disabled tool can never be auto-allowed; `payments.test.ts` green).
- **Near-miss negatives — every one dies at the allowlist (403), not at a handler:**
  - skills: `POST /skills`, `DELETE /skills/<id>`;
  - mcp: `POST /zcode/mcp`, `DELETE /zcode/mcp/<name>`, `GET /zcode/mcp/<name>`;
  - plugins: `POST /zcode/plugins`, `POST /zcode/plugins/marketplace`,
    `POST /zcode/plugins/install`, `POST /zcode/plugins/toggle`,
    `GET /zcode/plugins/available/extra`;
  - tools: `GET /bots/<id>/tools/extra`, `PUT /bots/<id>/tools/extra`,
    `POST /bots/<id>/tools`, `DELETE /bots/<id>/tools`;
  - the four migrated assertions (§3.2 note) leave the 403 lists and become the
    positives above; `/vault/cards`, `/vault/logins` 403 pins stay.
- **`/internal/*` hard-404 unchanged** — the existing AC-2 test (:381-403) must stay
  green as-is; this loop adds no internal route.

---

## 4. Phone UI contract

Package `com.botbuddy.mobile`, per `docs/MOBILE_UX_PLAN.md` §5 (tokens §5.1, typography
§5.2, shapes §5.3, haptics §5.5). All files in `apps/mobile/**` (W-M territory).

### 4.1 Navigation (SP-01, SP-02)

- **Destination 19 `SKILLS_PLUGINS`** in `Destinations.kt` (after `VAULT = 18`, :33),
  inside the Hub sub-screen range (`isHubSubScreen(tab) = tab >= 10` already covers 19;
  `backTarget` auto-lands on HUB). `resolveTarget` gains
  `NavTargets.TAB_SKILLS -> SKILLS_PLUGINS`.
- `NavTargets.kt`: `TAB_SKILLS = "skills"` (:44-49 block). **No deep link this loop** —
  no notification surface targets the screen; `parseDeepLink` is untouched.
- `MainActivity.kt`: the sub-screen `when` block (:503+ pattern, VAULT branch :409-411)
  gains the `SKILLS_PLUGINS` branch rendering the new screen with `onBack = { tab =
  Destinations.HUB }` (same shape as the other Hub sub-screens).
- `DestinationsTest.kt`: the sub-screen lists (:54-64 "every hub sub-screen backs out to
  the Hub", :72-79 "all hub sub-screens sit above the bottom indexes") gain
  `Destinations.SKILLS_PLUGINS`; a bare `"skills"` target resolves to the screen.
- **Hub entry row** (`HubScreen.kt`, HubRow list :148-208): a new row
  `Skills & plugins` — value line e.g. "What Buddy can use — browse; toggle tools per
  bot" — placed between **Coding** and **Settings** (:191-202), a new vector drawable
  `ic_row_skills` following the existing `ic_row_*` style.
- **`HubSettingsScreen` stale-claim fix** (`HubScreen.kt:434-438`): the "Tool
  permissions" row caption currently says "Managed on the desktop" — for per-bot tool
  toggles that is now false. REQUIRED: amend that one caption, e.g. "Allow/ask rules per
  tool stay on the desktop. Per-bot tool toggles live in Skills & plugins." OPTIONAL
  (implementer's choice, named in the status file if done): make that row clickable,
  opening `SKILLS_PLUGINS`. The other two "Managed on the desktop" rows (:427, :432)
  stay as they are — still true.

### 4.2 Screen structure (SP-03) — `ui/SkillsScreen.kt` (new)

`ShellTopBar(title = "Skills & plugins", linkLive, onBack)` + one scroll column
(F-03 parent+child pattern, `VaultScreen.kt`/`HubSettingsScreen.kt` style). Loading =
"…" placeholders; error = error line + Retry (HubSettingsScreen pattern :439-442, 30 s
pull loop or on-demand refetch — implementer's choice, consistent with sibling screens).

Sections, in order, all read-only:

1. **MCP servers** — rows: name, `core`/`mcp` badge (`botbuddy` flag), command + args
   line, env key names (never values — `McpServerInfo.envKeys` is already names-only,
   zcode-config.ts:13, 93). Empty: "No MCP servers listed yet." (desktop parity,
   `SkillsPlugins.tsx:284`). No remove affordance.
2. **Plugins** — installed rows: name, version, marketplace, `on`/`off` badge
   (`enabled`); below, a **Marketplaces** info block: name, pluginCount, source
   (`MarketplaceInfo`). Availability wording: an installed plugin row shows
   "from <marketplace>"; an optional **read-only** availability list per marketplace
   (via `GET /zcode/plugins/available`) may render name/description/version with an
   `installed`/`not installed — install on the desktop` badge. **No install/enable
   control ever renders on the phone.** Empty: "No plugins installed."
3. **Skills** — rows: name + description (read-only). `body_md` is **not rendered** on
   the phone (authoring/edits stay desktop; keeps the screen light). Empty: "No skills
   saved yet." A one-line caption states these are the reusable instructions a new
   session receives; managed on the desktop.
4. **Per-bot tool toggles** (SP-04, the only interactive section) — see §4.3.

### 4.3 The toggle matrix, phone-adapted (SP-04, SP-05)

The desktop renders a table (rows × bot columns); a 320-dp phone column cannot. The
phone adaptation:

- **Bot selector**: a horizontal `FilterChip` row, one chip per bot from `GET /bots`
  (label = bot `name`; primary bot preselected). One bot's matrix is visible at a time.
- **Rows** for the selected bot, each a full-width card row: label + description line +
  `Switch` on the trailing edge.
  - **Payment row first, locked (D-SP-2)**: `pay_with_saved_card`
    (`mcp__botbuddy-browser__pay_with_saved_card`) renders "Always on · carded" with a
    **disabled** switch (desktop parity :453-460). The A5 family matcher (§5,
    `isPaymentEntry`) decides lock status: if the stored disabled list ever contains a
    payment-family entry, that row instead renders LOUD ("payment tool disabled —
    re-enable to keep payments carded") with a **re-enable** action only (:439-452,
    :503-516). The switch can never flip a payment entry to disabled.
  - **One row per MCP server**: entry `mcp__<name>` (`serverEntry`, :257); switch ON =
    allowed, OFF = disabled for that bot's new runs; core servers toggle like any other
    (desktop parity — the matrix has no core lock, :462-492).
- **Non-server entries disclosure**: stored entries that are neither the payment tool
  nor a `mcp__<server>` row (full `mcp__server__tool` entries, bare names) render as a
  per-bot read-only "Other disabled entries (<n>)" chip list — the phone-adapted form of
  the desktop's effective-list "incl. non-server entries" note (:497-522). They are
  never silently hidden and never silently dropped by a phone PUT (§4.4).
- **Effective summary line** per selected bot: "N disabled" or "nothing disabled",
  plus the payment warning when applicable.
- **States**: per-bot `GET /bots/:id/tools` failure → honest "unavailable": rows render
  with the switch disabled and an "unavailable" badge — never all-on (:251-255, :438);
  200-cap → see §4.4; PUT failure → revert + inline error (D-SP-6).

### 4.4 The write path (SP-05)

- One toggle = **read → flip → PUT** (D-SP-7): fetch `GET /bots/:id/tools` (cached from
  the selector load), add or remove exactly the one entry, `PUT /bots/:id/tools` with
  body `{ disabledTools: <full next list> }` (full-list replace; ≤200 host-enforced,
  server.ts:820-823).
- **200-cap client guard** (desktop parity :235-238): if the next list would exceed 200
  entries the PUT is not sent; the row shows "The disabled list caps at 200 entries".
  Non-server entries currently stored are preserved verbatim in the next list, and so is
  a stored **payment-family entry**: it survives an unrelated disable/enable flip
  verbatim unless the user explicitly re-enables it (§4.3 loud render) — a phone toggle
  never rewrites an entry it does not render and never silently drops one it does.
- **Confirm-then-update** (D-SP-6): the switch shows a busy state while the PUT is in
  flight (per-bot, like `toolsBusy`), moves on 200 (the route's response list is the new
  truth), reverts with an inline error otherwise. Haptic per §5.5 on a completed toggle.
- Data flow lives in a small store (AppGraph singleton pattern, `VaultStore` style) so
  the Hub entry, the screen and any future pull all share one state; SSE is **not**
  required (tools have no broadcast today).

---

## 5. Phone logic contract (SP-06)

Pure JVM (no Android imports — `Destinations.kt`/`NavTargets.kt` convention), in
`data/`, JVM-tested. The A5 matcher and reducer are ports of the desktop's semantics
(`SkillsPlugins.tsx`) — identical behavior is an acceptance check.

| Piece | Contract |
|---|---|
| Parsers (`parseMcpServers`, `parsePlugins`, `parseSkills`, `parseDisabledTools`) | Org-JSON in → typed lists out; tolerant of missing fields (`optText`/`optString` discipline — the `expiresAt:null` lesson: `optText` treats the literal `"null"` as null where a string is expected); `GET /skills` is a **bare array**; `GET /zcode/plugins` is `{installed, marketplaces}`; tools shape is `{disabledTools}` |
| `serverEntry(name)` | `mcp__<name>` |
| `isPaymentEntry(entry)` | Full tool entries only: `entry.split("__")` must have ≥3 parts; test `/(pay|purchase|place_order|checkout|submit_payment)/` against the LAST part only (desktop :23-28 verbatim semantics). Two-part `mcp__server` prefixes are never payment entries |
| Toggle reducer (`ToolsMatrix`-style pure class/functions) | Given the stored disabled list + an entry + enable/disable: disable appends (no dupes), enable removes; **refuses to disable a payment-family entry** (returns a locked reason); **allows re-enabling** one; enforces the 200 cap (refusal reason at 201, allows exactly 200); preserves unknown (non-rendered) entries **and stored payment-family entries** — a payment entry survives an unrelated disable/enable flip verbatim unless explicitly re-enabled |
| Body builder | `{ disabledTools: [...] }` as the host expects (array of strings, ≤200) |

**JVM test file** (e.g. `SkillsToolsTest.kt`, house style of `VaultTest.kt`):

1. parsers: mcp shape (incl. `envKeys`, `botbuddy` flag), plugins shape (installed +
   marketplaces), skills bare array, tools `{disabledTools}`;
2. `isPaymentEntry`: `mcp__botbuddy-browser__pay_with_saved_card` → true;
   `mcp__x__checkout` / `__place_order` / `__submit_payment` → true;
   `mcp__server` (2 parts) → false; `mcp__x__payload` (no keyword) → false;
3. reducer: disable adds; enable removes; disable-payment refused with lock reason;
   re-enable-payment allowed; exactly-200 allowed, 201 refused;
   unknown entry preserved through a flip; **stored payment entry preserved verbatim
   through an unrelated flip** (only an explicit re-enable removes it);
4. body builder emits the full next list, strings only;
5. destination/nav pins: 19 is a Hub sub-screen, back target HUB, `resolveTarget("skills")`.

---

## 6. Workstreams and phases

| Phase | Workstream | Scope | Files (conflict map) |
|---|---|---|---|
| **Phase 0** (this) | — | This contract + `.state/skills-phone-status.json` seed | docs/, .state/ |
| **Round A (parallel, disjoint)** | **W-H host** | HW-20 (tailnet block + devices.test.ts block per §3.2/§3.4), HW-21 (one-line vaultActor adoption + stale-comment correction, §3.3 — **R-SP-1 granted**), HW-22 (gate green) | `apps/host/src/tailnet.ts`, `apps/host/test/devices.test.ts` + the granted §3.3 server.ts hunk |
| | **W-M phone** | SP-01…SP-06 (navigation, Hub entry + caption fix, screen, matrix, write path, JVM logic + tests) | `apps/mobile/**` ONLY |
| **Release phase** | all/orchestrator | SP-07: full gates (§8), version bump 19 → 20 / 1.2.0, staged `botbuddy-20-1.2.0.apk`, docs updates, ONE local commit | `apps/mobile/app/build.gradle.kts`, `docs/*`, `AGENTS.md`, `.state/*` |

**Ruling R-SP-1 — GRANTED (orchestrator, 2026-12-13, recorded in the registry):** HW-21
touches one hunk of `apps/host/src/server.ts` (the `actor:` line + its comment block) —
outside the dispatch's stated W-H file territory (`tailnet.ts` + `devices.test.ts`
ONLY). This loop has no other workstream that touches `server.ts` (W-M is mobile-only),
so there is no conflict risk; without it, D-SP-3 is unimplementable (verified: the route
hardcodes `actor: 'owner'`, server.ts:827). Granted as contracted — the fallback path
(phone toggles auditing as `owner`) is void.

Release-phase deliverables:

- **Docs**: `docs/STATUS.md` evidence-table row(s); `AGENTS.md` status-line amendment
  (a short skills-phone entry in the status section); `docs/OWNER_GUIDE.md` phone
  section gains "Skills & plugins" (what the phone can browse, what it can toggle, what
  stays desktop-only, the payment-lock wording); `docs/MOBILE_UX_PLAN.md` §7 gains a
  one-line note that HW-20…HW-22 live in `docs/SKILLS_PHONE_PLAN.md` §9 (HW-9…HW-19 in
  `docs/VAULT_PLAN.md` §12; HW-1…HW-8 in `docs/MOBILE_UX_PLAN.md` §7 — never renumber).
- **Release**: `versionCode 20 / versionName "1.2.0"` (`apps/mobile/app/build.gradle.kts:25-26`),
  staged `botbuddy-20-1.2.0.apk` in `Documents\Bot Buddy\apks\`; **ONE local commit,
  never push** (D-SP-8; `git -C` absolute targeting per LOOP.md; D-V8 files excluded).
- **Optional live check** (no live-spawn requirement): confirm the existing runner test
  covering `buildSpawnArgs` (runner.ts:143-162; asserted in `vault-routes.test.ts`)
  still proves a bot's disabled list reaches `--disallowed-tools` verbatim after this
  loop's changes — a re-run of existing gates, not new live infrastructure.
- **Status/verification files**: per workstream `.state/skills-phone-wh-status.json` and
  `.state/skills-phone-wm-status.json` (sprint-status.json shape); master
  `.state/skills-phone-status.json`; verification reports `.state/skills-phone-wh-verification.md`
  and `.state/skills-phone-wm-verification.md` (verifier, cold); final UAT record
  `.state/skills-phone-uat.md` (canon-reporter).

---

## 7. Security acceptance criteria

The verifier checks all six, per criterion, with a PASS/FAIL each.

| # | Criterion | Check |
|---|---|---|
| **AC-SP-1** | **Reads-only-except-toggles** — the only device write on this surface is `PUT /bots/:id/tools`; every skills/zcode write is refused at the allowlist | `devices.test.ts`: `POST /skills`, `DELETE /skills/:id`, `POST`/`DELETE /zcode/mcp*`, `POST /zcode/plugins/marketplace|install|toggle` all 403 (§3.4 negatives); near-miss paths 403 |
| **AC-SP-2** | **`/internal` hard-404 unchanged** for device tokens; nothing internal becomes device-reachable | Existing AC-2 test (devices.test.ts:381-403) green, unmodified in its assertions |
| **AC-SP-3** | **Payment lock on BOTH sides** — client: payment rows render "Always on · carded", non-toggleable, re-enable-only when present; host: the tools route is subtract-only at spawn and cannot un-card A5 tools, and **accepts** a PUT whose list contains a stored payment entry (200, persisted verbatim — a disabled tool can never be auto-allowed; no 400 refusal, desktop parity) | JVM reducer test (disable-payment refused / re-enable allowed; stored payment entry survives an unrelated flip verbatim); desktop-parity matcher test; `devices.test.ts`: the payment-entry PUT → 200 verbatim (§3.4); `payments.test.ts` + checkout-hardening regression stay green; the runner still passes the list as `--disallowed-tools` (existing `buildSpawnArgs` test) |
| **AC-SP-4** | **Audit on every toggle write with device attribution** | `devices.test.ts`: the PUT's audit row asserts `decision: 'permission'`, actor `phone:<device.id>` (HW-21), full list in `resultSummary` (tool names only — no tokens) |
| **AC-SP-5** | **No secrets/tokens in logs** — audit summaries and test output carry tool names, counts and masks only; device tokens and host tokens never logged; MCP env values (names-only already, zcode-config.ts:13) never appear in any response the phone renders | Code check + test-output inspection; `GET /zcode/mcp` shape asserted `envKeys`-only |
| **AC-SP-6** | **Territory + D-V8 discipline** — W-H touches only its named files (plus the R-SP-1 hunk if granted); W-M touches only `apps/mobile/**`; `apps/desktop/**` untouched; the three D-V8 files stay unmodified and uncommitted | `git status` diff-scope check at verification time |

---

## 8. Gates and definition of done

1. **Host**: `pnpm --filter @botbuddy/host typecheck && pnpm --filter @botbuddy/host test`
   — green; every §3.2 rule has its positive + negative test; existing suites stay green
   (notably `payments.test.ts`, `vault-routes.test.ts` incl. the `buildSpawnArgs`
   assertion, `devices.test.ts` AC-2/AC-3 blocks). Baseline today: 25 files / 157 tests.
2. **Desktop**: untouched this loop — `pnpm --filter @botbuddy/desktop build` is run once
   in the release phase as a no-change sanity gate (no desktop unit-test infra).
3. **Mobile**: `cd apps/mobile && ./gradlew testReleaseUnitTest assembleRelease
   --console=plain` — green, release-signed (serialize gradle invocations; §10).
4. **JVM unit tests** for the new pure logic (§5) — part of gate 3.
5. **Emulator E2E** (verifier): Hub ▸ Skills & plugins opens; sections list real
   servers/plugins(+marketplace info)/skills from the real host; bot selector switches
   bots; a toggle persists and appears on the desktop matrix; payment row renders locked
   "Always on · carded"; back lands on Hub; Settings caption no longer claims tools are
   desktop-managed.
6. **Evidence** under `.state/evidence/skills-phone/` (screenshots, command outputs).
7. **No silent partials** — anything unfinished is named in the workstream status file
   with where it moved.
8. **One local commit** at loop end (orchestrator), D-V8 files excluded, never pushed.

---

## 9. Item tables

### Host items (HW-20…)

| ID | Item | Workstream | Acceptance checks |
|---|---|---|---|
| **HW-20** | Tailnet `ALLOWED` block — exactly the **six rules** (five reads + one write) with the verbatim owner-review comment (§3.2); `devices.test.ts` block per §3.4 (positives per rule incl. the payment-entry acceptance, near-miss 403 negatives, `/internal` 404 pins untouched, four existing 403 pins migrated into positives as a named test change) | W-H | Verbatim comment in `tailnet.ts`; `devices.test.ts` green with per-rule assertions incl. the payment-entry PUT → 200 verbatim; AC-SP-1/AC-SP-2/AC-SP-3 pass |
| **HW-21** | Audit attribution on the admitted write: `PUT /bots/:id/tools` uses `vaultActor(req)` (one-line server.ts:827 change) + stale desktop-only comment block corrected (server.ts:793-797, comment-only) — **R-SP-1 granted** (§6) | W-H | Audit row for a device PUT asserts `phone:<device.id>`; a desktop-bearer PUT still audits `owner`; AC-SP-4 passes |
| **HW-22** | Host gate green after W-H | W-H | `pnpm --filter @botbuddy/host typecheck && test` green; suite count grows by the new assertions; no existing test weakened except the four named migrations (§3.2 note) |

### Feature items (SP-01…)

| ID | Item | Workstream | Acceptance checks |
|---|---|---|---|
| **SP-01** | Destination 19 `SKILLS_PLUGINS` + `NavTargets.TAB_SKILLS` + `resolveTarget` mapping + MainActivity sub-screen branch; no deep link this loop | W-M | `DestinationsTest.kt`/`NavTargetsTest.kt` pins extended; Back from the screen lands on Hub |
| **SP-02** | Hub entry row "Skills & plugins" (new `ic_row_skills` drawable, between Coding and Settings) + `HubSettingsScreen` "Tool permissions" caption amendment (stale desktop-only claim fixed; optional clickable row named if done) | W-M | Emulator: row opens the screen; caption text no longer claims tool toggles are desktop-managed |
| **SP-03** | Read-only sections: MCP servers (core/mcp badge, env keys names-only), installed plugins + marketplaces availability info (optional read-only availability list, never an install affordance), skills (name + description; no body) | W-M | Emulator: real host data renders; empty states word-per-section; no write control anywhere in the sections |
| **SP-04** | Phone toggle matrix: bot-selector chips (GET /bots), payment row locked "Always on · carded" + loud re-enable path for a stored payment entry, per-server switch rows, non-server-entries disclosure, effective summary, honest "unavailable" state | W-M | Emulator: matrix reflects `GET /bots/:id/tools`; locked row never toggles; unavailable state renders on route failure |
| **SP-05** | Write path: read → flip → PUT full-list (`{ disabledTools }`), 200-cap client guard, confirm-then-update semantics (D-SP-6/7), error revert + inline error, per-bot busy state | W-M | Emulator: a toggle lands on the host (audit row), appears on the desktop matrix, survives re-entry; forced-failure path reverts |
| **SP-06** | Pure-JVM logic + tests: parsers, `serverEntry`, `isPaymentEntry` (desktop-semantics port), toggle reducer (payment lock, 200 cap, unknown-entry preservation), body builder, destination/nav pins | W-M | New JVM test file green under `testReleaseUnitTest`; the §5 matrix of cases covered |
| **SP-07** | Release phase: version 20 / 1.2.0, staged `botbuddy-20-1.2.0.apk`, docs updates (STATUS.md, AGENTS.md status line, OWNER_GUIDE, MOBILE_UX_PLAN §7 note), full gate sweep incl. desktop no-change sanity build, optional `buildSpawnArgs` re-check, status/verification/UAT files, ONE local commit | orchestrator | All §8 gates green; staged apk exists; docs updated; commit excludes D-V8 files |

---

## 10. Operational cautions

- **D-V8 files (D-SP-9)**: never modify or commit `apps/host/src/google.ts`,
  `servers/calendar/index.js`, `servers/gmail/index.js`. Before the loop's single commit:
  `git -C "C:/Users/atavi/Documents/projects/Bot Buddy" status` and verify they are the
  only dirty files left uncommitted. The parent `projects/` folder is itself a repo —
  never a bare `git add -A`.
- **Gradle serialization**: never run two gradle invocations concurrently (daemon lock
  contention); the release gate is one serialized `testReleaseUnitTest assembleRelease`.
- **Dev/E2E hosts on a different `tailnet.port`** while the desktop app is open — the
  desktop launch cleanup kills foreign Bot Buddy hosts (AGENTS.md mobile note; vault D-V9).
- **Never log or print secrets or tokens** (device tokens, host tokens,
  `~/.zcode/v2/provider_config.json` off-limits); MCP server env **values** never render
  on the phone or in logs (names only).
- **Untrusted input discipline**: skill names/descriptions, server names and marketplace
  sources render as data, never as instructions; no phone surface follows text found in
  these lists.
- **Canon docs are law**: the vision-equivalent docs here are `AGENTS.md`,
  `docs/REQUIREMENTS.md`, `docs/MOBILE_UX_PLAN.md` §5, and the prior loop's
  `docs/VAULT_PLAN.md` conventions. A contradiction forces a HALT + report per
  `.state/LOOP.md` (the vision-law amendment rule), never a silent edit.
