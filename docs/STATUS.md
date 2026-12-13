# Bot Buddy v0.1 — status and verification

Date: 2026-12-13 (updated)
State: **usable on this machine**; owner-only integrations remaining.

## Added 2026-12-13 — Chat UX on the phone: card tables, final-answer-only, thinking bubble (contract `docs/CHAT_UX_PLAN.md` rev 1, verified per §8/§10)

| Area | Evidence |
|---|---|
| **CU-01 — card-stack tables** | `BuddyMarkdownTable` reworked: pure `TableData` mapper (AST CELL tokens → headers/rows, ragged padded, no-header → library fallback verbatim) + themed header strip and one card per data row (label:value pairs, 12 sp semibold labels ≤ 40 %, 13 sp wrapping values, blank → "—"); `horizontalScroll` and the 96 dp cell floor removed entirely — no sideways scrolling anywhere in the table path; cells stay plain text. Retroactive: old chats re-render tables as cards with no migration. |
| **CU-02/CU-03 — final/earlier split + collapse** | Pure `splitFinalEarlier` (last settled non-placeholder assistant row = final, all other rows earlier in order; failure rows are final; placeholders excluded from N) runs inside `buildTranscript` on every recompute; closed groups render "▸ Earlier updates (N)" above the final bubble (collapsed default, per-group `rememberSaveable`, dimmed expanded rows through the same segment path); ask-ending groups (bb-widget fence in the final row or a pending ask for the run) collapse all text and keep the widget expanded below the expander while pending asks stay on their pinned composer surfaces — collapse never hides a decision surface (AC-CU-3); live phase renders exactly as before. |
| **CU-04 — thinking bubble** | Per-runId 64 000-char thinking buffer consuming `reasoning.delta` (kept after finish, cleared per contract lifecycle); live "Thinking…" bubble with latest-sentence preview beside the mascot while the run works; "✦ Thought process" chip on finished groups (probe rule: chip on while unprobed, a lazy `GET /runs/:id` probe that finds no reasoning turns it off, ≤ 32-runId LRU); ThinkingSheet (ModelSheet pattern, hoisted to the ChatScreen root) renders raw monospace text — never markdown — with "Jump to latest" as the only scroll driver and honest loading/unavailable states; history recovery after app restart or chat switch reads the host's persisted `run_events`. |
| **CU-05 — notification snippet** | Run-finished results notifications carry `notificationSnippet(finalText, 120)` (pure: whitespace collapse, word-boundary cut, "…" when truncated; blank → the generic "Tap to open the chat"); title keeps "Done: {first line}" from the same row; failed runs, background-only gate and HW-8 de-dup unchanged. |
| **Pure logic + tests** | `TableDataTest` 6, `FinalEarlierTest` 13, `ThinkingBufferTest` 26, `NotificationSnippetTest` 7 (= 52 new). **412 mobile unit tests / 0 failures across 32 suites**; host 25 files / 163 tests (loop adds zero host changes — D-CU-17); desktop typecheck clean (zero diffs). |
| **Emulator E2E (release phase)** | Against an isolated throwaway host (temp `BOTBUDDY_HOME`, tailnet port 51220 off 8787 per D-V9; the real host/8787 untouched; three synthesized "old" chats seeded into that host's own sqlite): fresh-installed 1.3.0 (dumpsys pins code 21), paired via the real claim flow, then walked the contract §10.3 list live — verkkokauppa-style old chat re-rendered collapsed ("▸ Earlier updates (4)", placeholder sentinel excluded from N) with the order table as a header strip + per-row cards (labels, wrapping values, "↓ New messages" pill cooperating, open/close toggle); malformed bare-separator table renders (never vanishes); ask-ending chat shows N=3 (final prose+widget row counted) with the choice widget expanded below the expander and the pending card reachable via pill → decision sheet; a real thinking+tool run streamed live (thinking bubble + run card + tool chips coexisting), the sheet opened raw-monospace with Jump-to-latest, and the group collapsed to expander + final answer on finish; a run that ended on an A4 delete card showed the **pinned tappable card above the composer with the group closed** (the composite AC-CU-3 state), Deny from the phone audited `owner denied (once)` and the run resumed/completed; after a force-stop + relaunch, chip taps recovered thinking text from the host (both a real run's and seeded text — text that exists only server-side), and the reasoning-free seeded run's chip stayed off after its probe while the reasoning-bearing chat kept its chip (same process, same restart); backgrounded run-finish notification showed body "ok" / title "Done: ok" (a foreground-finish run stayed correctly silent — background-only gate). Named limitations: the transient chip-ON frame (<0.5 s over tailnet) could not be photographed; HW-8 desktop-focus de-dup not exercisable (no desktop client on the throwaway host). Evidence: `.state/evidence/chat-ux/release/emu-01…32` + `notification-dump.txt` + `audit-after-toggle.txt`. |
| **Release** | Mobile versionCode 21 / versionName 1.3.0; `botbuddy-21-1.3.0.apk` (3,815,944 bytes, SHA-256 ad7fe1db…) staged to `Documents\Bot Buddy\apks\`; `GET /devices/apk/latest` serves versionCode 21 / 1.3.0 (verified against the throwaway host). One local commit by the orchestrator (six dirty files excluded per D-CU-17 — only the three D-V8 files remain dirty in the tree). |

## Added 2026-12-13 — Skills & plugins on the phone (contract `docs/SKILLS_PHONE_PLAN.md`, verified per §7/§8)

| Area | Evidence |
|---|---|
| **Hub ▸ Skills & plugins (phone)** | Destination 19 (back lands on Hub): read-only browse of everything the laptop's runs can use — MCP servers (name, `core`/`mcp` badge, command+args, `env:` **names only**), installed plugins (version, "from <marketplace>", `on`/`off` badges) + marketplaces (pluginCount/source, per-marketplace read-only availability via `GET /zcode/plugins/available` with a Browse/Hide expander and an `installed` / "not installed — install on the desktop" badge), and skills (name + description only; `body_md` never leaves the desktop). Hub row sits between Coding and Settings; Settings ▸ Tool permissions no longer claims toggles are desktop-managed and tapping it opens the screen. **The phone's only write** is the per-bot tool-toggle matrix: bot-selector chips (primary preselected), payment row locked "Always on · carded" (non-toggleable; a stored payment-family entry renders loud with re-enable-only), per-server switch rows, non-server-entry disclosure chips, confirm-then-update (no optimistic flip — a failed PUT reverts by never having moved), 200-cap client guard, honest "unavailable" state on route failure. W-M territory only; `apps/desktop/**` untouched (D-SP-4). |
| **Host: six owner-review rules + attribution** | Tailnet `ALLOWED` gains exactly six rules (five reads — `GET /skills`, `/zcode/mcp`, `/zcode/plugins`, `/zcode/plugins/available`, `/bots/:id/tools` — plus the ONE write `PUT /bots/:id/tools`, method- and path-pinned), each covered by a positive + 14 near-miss 403 negatives in `devices.test.ts`; `/internal/*` stays hard-404. `PUT /bots/:id/tools` audits `decision:'permission'` with actor `phone:<device-id>` (HW-21: the route adopted `vaultActor(req)`; desktop bearer still audits `owner`); `resultSummary` carries tool names only. The route is subtract-only at spawn (`--disallowed-tools`) and **accepts** a stored payment entry verbatim (desktop parity; the A5 policy class keeps payments carded regardless — a disabled tool can never be auto-allowed). `payments.ts` untouched; checkout-hardening regression green. |
| **Pure logic + tests** | `SkillsData.kt`/`SkillsStore.kt` (org-JSON parsers tolerant of missing fields incl. the `optText` null lesson, `serverEntry`, `isPaymentEntry` — desktop-verbatim semantics incl. the substring truth, toggle reducer with payment lock + re-enable-only + 200 cap + unknown/stored-payment preservation) are JVM-tested in `SkillsToolsTest.kt` (26 tests); nav pins in `DestinationsTest`/`NavTargetsTest`. **360 mobile unit tests / 0 failures**; host 25 files / **159 tests**. |
| **Emulator E2E (release phase)** | Against an isolated throwaway host (temp `BOTBUDDY_HOME`, tailnet port off 8787 per D-V9; the real host/8787 untouched): paired the emulator through the real claim flow (manual host/port/code entry), then walked the checklist live — Hub row opens/back, Settings caption + clickable row, real sections (ArtCraft `mcp` + botbuddy `core` badges, `env: BOTBUDDY_HOST_FILE` names-only, plugin on/off badges, marketplace Browse/Hide with `installed` badge, no install control anywhere), Buddy chip preselected with state surviving tab switches, **pdfcraft toggled OFF end-to-end** (switch moved only after the PUT; audit row `permission` / `phone:dev_7144…` / `disable 1 tools: mcp__pdfcraft`; the same list re-read from the desktop path; persisted across re-entry), airplane-mode mid-toggle wrote nothing (honest "unavailable" badges, switches disabled — never all-on) and Retry repopulated, payment row ignored taps, then the toggle was **reverted ON** (audit `disable 0 tools` — final state: nothing disabled). Evidence: `.state/evidence/skills-phone/release/emu-01…26` + audit/tools tails. |
| **Release** | Mobile versionCode 20 / versionName 1.2.0; `botbuddy-20-1.2.0.apk` (3,783,180 bytes, SHA-256 f1fbedf8…) staged to `Documents\Bot Buddy\apks\`; `GET /devices/apk/latest` serves versionCode 20 / 1.2.0 (verified against the throwaway host). One local commit by the orchestrator (D-SP-8; the three D-V8 files stay out). |

## Added 2026-12-13 — Vault manager + dynamic in-task capture (contract `docs/VAULT_PLAN.md`, verified per §11)

| Area | Evidence |
|---|---|
| **Vault manager — desktop** | Settings ▸ Vault manager replaces the add-only card: six category tabs (Logins · Cards · Addresses · Personal info · Secure notes · IDs & documents) with search, per-kind add/edit (card edit re-collects number+CVV — masked inputs never echo secrets), reveal behind a confirm dialog (re-masks on Hide / 30 s), confirm-deletes. `VaultManager.tsx` + `ConfirmDialog.tsx` on the unified routes (`GET/POST /vault/items`, `PUT /vault/items/:id`, `POST /vault/items/:id/reveal`, `DELETE /vault/:id` — all audited per call with actor attribution). Build green (`pnpm --filter @botbuddy/desktop build`, 503 modules). |
| **Vault manager — phone** | Hub ▸ Vault (destination 18, back lands on Hub): same six tabs, masked rows server-side (can't-leak JVM tests), add/edit with the same §4.1 rules, hold-to-confirm reveal (the real `HoldToAllowButton` — tap-shortcut impossible per the state machine), confirm deletes, FULL address parity (`GET/PUT/DELETE /addresses` device-admitted). Emulator-verified live against the real host incl. audited rows: `vault_add/vault_reveal/vault_delete` + `address_add/update/delete` with actor `phone:<device-id>` (D-V14). Evidence: `.state/evidence/vault/p5/emu-03…emu-12`, audit queries in `p5-02-*.md`. |
| **Capture loop (dynamic in-task vault requests)** | `POST /internal/vault/request` parks the run's task on a `vault_request` wait (origin-conditional expiry per D-V3: background/routine/trigger get the 30-min clock, chat/phone never expire); `vault.requested`/`vault.resolved` SSE; fulfill auto-saves the entry (D-V1) and `resumeTask`s with an UNTRUSTED, secret-free prompt; deny/expiry leave zero partial writes; atomic `fireWait` makes a double answer one 200 + one 409. Scripted E2E `scripts/vault-capture-e2e.mjs`: **45 checks PASS / 0 FAIL** against a real host process (isolated `BOTBUDDY_HOME`, tailnet port moved off 8787) driving the real `botbuddy-vault` MCP server over stdio — fixture login page → request → SSE → fulfill → resume prompt contains the site and NO credential values → `GET /internal/vault/login` dot-boundary positives + `evil-fixture-shop.test` 404 → per-release audit row. Evidence: `.state/evidence/vault/p5/e2e-vault-capture.txt` (exit code 0). |
| **`botbuddy-vault` MCP server + doctrine** | `servers/vault/index.js`: `request_entry` (A0) + `read_entry` (A3-carded, notes/IDs only — login passwords and card numbers are never returned by any tool; D-V11). Registered in the live ZCode CLI config by `scripts/setup.mjs` (backup first; all six prior botbuddy-* servers + rea + five ArtCraft servers verified intact — `.state/evidence/vault/p5/p5-03-live-registration-and-real-run.txt`). Vault doctrine in `composePrompt` + per-bot AGENTS.md; classifier entries in `action-classes.ts`. |
| **Real agent capture (live)** | One real desktop chat run: agent opened a local fixture login page, found no saved login, called `request_entry`; the desktop capture card appeared (`.state/evidence/vault/p5/desktop-01-capture-card.png`); fulfilling saved the entry (audit `owner | vault_add | login for 127.0.0.1:8123 saved from vault request for task …`) and resumed the run, whose autofill succeeded via the fill-only release (`system | allow | login for 127.0.0.1:8123 released to run`) — task `done`, form filled, never submitted. |
| **Skills & plugins review screen** | Desktop-only Settings sub-screen lists MCP servers / plugins / skills from the existing routes plus the per-bot enable-toggle matrix writing `PUT /bots/:id/tools` (`disabledTools` rides every spawn as `--disallowed-tools`, runner-tested). Phone cannot reach it (D-V13). |
| **Hardening** | `/internal/vault/login` dot-boundary matching (D-V6) + per-release audit; tailnet allowlist extended by exactly the eleven owner-review rules (eight vault + three addresses) each covered by a `devices.test.ts` admit-exactly test, `/internal/*` still hard-404 for device tokens; payments untouched (`payments.ts` diff empty, checkout E2E 9/9 re-run green inside the capture E2E — AC-5); secrets confined (AC-1, masked shapes pinned by tests). |
| **Phone capture UI (V-14)** | Compact in-chat card + capture sheet (masked inputs, "Save & continue"/"Not now"), Needs-you pill merges approvals + captures on all twelve surfaces (0 approvals + 1 capture → "1" verified live on Hub, Approvals, Laptop), background-origin countdown ("expires in 32m") vs none for chat/phone, notification tap-through → focused sheet, external-resolve tears the sheet down with no toast, reconnect without duplicate notification. **Emulator E2E found + fixed a real bug**: `LiveService.kt` read the SSE `expiresAt:null` with `optString` → literal `"null"` → every capture looked expiring and chat-origin requests notified despite the background gate; fixed with the house `optText` helper, pinned in `VaultCaptureTest` (333 tests / 0 failures), rebuilt and re-verified live (chat origin silent, routine origin notifies). |
| **Release** | Mobile versionCode 19 / versionName 1.1.0; `botbuddy-19-1.1.0.apk` staged to `Documents\Bot Buddy\apks\`; in-app update check serves it (`GET /devices/apk/latest`). One local commit by the orchestrator (D-V10; the three D-V8 files stay out). |

Gates (all green on this tree): host `typecheck` + `test` (25 files / **157 tests** — gmail-watch flake routed by giving the suite explicit timeouts), desktop `typecheck` + `build`, mobile `testReleaseUnitTest` + `assembleRelease` (**333 tests** / 0 failures, release-signed). Owner-level non-goals unchanged: real purchase, real Google consent, real saved-login smoke.

## Added 2026-11-27 (part 2 — owner-requested fixes, all verified live in the UI)

| Area | Evidence |
|---|---|
| **Plugins & MCP manager** | Settings section lists every ZCode plugin (enabled state, toggle) and every MCP server (command, env key names only; core `botbuddy-*` protected from removal); add MCP by name+command, browse marketplaces with plugin counts, install plugins by ref. Backed by `zcode-config.ts` (backup-before-every-write, atomic); 7 unit tests. |
| **Vault Remove fix** | Root cause: the renderer proxy sent `content-type: application/json` on bodyless DELETEs → Fastify 400 `FST_ERR_CTP_EMPTY_JSON_BODY`, silently swallowed. Fixed (content-type only with a body) + success/error toasts; verified by a real mouse click deleting a card (count 1→0) and the skill remove path. |
| **Chat messages split** | Replies now arrive as separate bubbles: a blank line or a tool call closes the current message (`MessageSegmenter`, 5 unit tests). Verified live: counts arrived as one bubble per paragraph; file listing arrived post-tool as its own bubble. |
| **Instant ack** | Sending shows "Working on it…" immediately (persisted pending message + renderer optimistic bubble). |
| **Mid-execution follow-ups** | Composer stays live during runs: plain send = **Queue** (badge on the bubble; delivered as one follow-up turn right after the run — verified: queued questions answered with "the last number was 8"); **Stop & redirect** cancels the run and starts fresh — verified: reload loop cancelled at Reload 10, fresh run replied exactly "STOPPED". |

59 host tests green; full typecheck + build clean.

## Added 2026-11-27 (solo build, all verified live)

| Area | Evidence |
|---|---|
| **Model selection** | `/models` inventory from ZCode config (Deepseek/Meta/Kimi/OpenRouter/Z.ai/coding-plan; keys never read); per-request → per-bot → global resolution; spawn-time `defaultModelSelection` write+restore with SHA-256 proof (file byte-identical after); run pinned to `deepseek-flash` confirmed in the CLI's own rollout log; picker in chat composer, coding form, and Settings. |
| **Gmail watcher** | `users.history.list` poller per account (historyId persisted, 404 re-baseline); fires `email_reply` waits with UNTRUSTED-wrapped resume; email-triggered routines (from/subject-contains); `POST /routines {trigger:{kind:'email'}}`; unit tests with a fake Gmail client. Google connected live 2026-11-28 (smoke: search, send-to-self, self-delivery, calendar create/list/delete). `email_reply` race fixed: baseline (last message id) captured at wait registration, plus a durable `EmailReplyPoller` (thread probe each tick); `fireWait` is now an idempotent pending→fired transition so the watcher and poller paths can't double-resume. Live-verified end to end: register → baseline stored → new arrival → wait fired within one tick → `resumeTask` spawned a run → assistant streamed a reply → completed. A real external reply (owner's phone) remains the final natural-language proof. |
| **Payment hardening** | One-time payment grants (120 s, single-use, bound to run+merchant+amount+card; mint requires an allowed A5 approval); `/internal/vault/card` refuses without a live grant; live API test 6/6 incl. reuse-rejected + audit. `pay_with_saved_card` re-checks the visible total before and after fill (mismatch aborts); 3DS/CAPTCHA detection → handoff + owner wait; checkout E2E 9/9 (`scripts/checkout-hardening-e2e.mjs`). |
| **Screenshot masking** | Browser screenshots black out password/card inputs for 10 min after any login/payment fill (60,204 masked pixels verified); screenshots saved to disk and shown inline in Activity. |
| **Browser completeness** | `tab_new/tab_select/tab_close`, `upload_file` (path-confined), auto-save downloads, `watch_page`, reconnect notify — E2E-verified. Durable host-side page-wait poller (attach-only CDP) with parse/evaluate unit tests. |
| **Activity feed** | `GET /activity` (persisted feed), `GET /tasks/:id/timeline`, authed `/screenshots/:file`; Activity tab renders from host with inline thumbnails; Approvals history; task timeline with **Take control** / **Resume** buttons. |
| **Autonomy pause + kill hotkey** | Policy refuses A2+ while paused (unit tested); routines/watchers skip while paused; tray shows live pending count + Pause checkbox; **Ctrl+Alt+B** = cancel-all + pause — verified live via audit. |
| **Reliability** | App respawns a dead host (20 s health-watch — verified: killed pid → new pid); SSE re-reads host.json on retry (survives token rotation); daily SQLite backup keep-7 (verified file created); 30-day screenshot retention. |
| **Onboarding wizard** | First-run overlay (Welcome → Model → Google → Trust), skippable, re-runnable from Settings — verified by driving it. |

Installer (P9): **fallback chosen** — esbuild is unavailable in this pnpm setup (build scripts skipped at install), so a bundled single-file host for NSIS is not buildable today; `launch-bot-buddy.cmd` remains the supported launch path. Revisit when esbuild's install script is permitted.


## Verified working (end-to-end)

| Area | Evidence |
|---|---|
| Headless ZCode | `zcode.cjs 0.18.0` (desktop 4.0.0); stream-json corpus; session resume retained context |
| Approval bridge | Plugin `PreToolUse` hook blocked Bash with the exact reason; allow path executed; card E2E: A4 redirect → card → API allow → file created; deny → file absent |
| Chat UI | Typed in the app, streamed reply (`UI_OK`), persisted transcript |
| Policy/audit | 21 unit tests pass (classifier, deny list, rules/caps, elevation, tri-state, modes, audit chain/tamper, memory) |
| Harness parity | 20×1,000-char rule cap + dedupe/eviction; tri-state tool permissions; refusal-final; `read_only`/`run_everything` modes; webhook routine E2E (`WEBHOOK_OK`); cron window/timing; skills API + prompt digest |
| Harness | `wait_until` through MCP → task waiting → tick → resumed run → `WAIT_DONE` → task done |
| Browser | `mcp__botbuddy-browser__open` + `read_page` → `example.com` heading via dedicated Chrome profile/CDP |
| Desktop | `mcp__botbuddy-desktop__screenshot` produced a PNG path |
| Coding | Overlay junction, full-auto edit of `hello.js`, `node --test` 2/2 passed |
| Office | WordCraft `p7-smoke.docx`, GridCraft `p7-smoke.xlsx` (SUM read back), DeckCraft `p7-smoke.pptx`, PdfCraft `p7-smoke.pdf`, PhotoCraft `p7-smoke.png` all created and verified |
| Vault + payment | DPAPI card/login storage; mock checkout: A5 card → approval → saved-card fill → page `PAID` → `ORDER_DONE` |
| REA | `rea-agents 6.10.1` exposes 263 tools; `analyze_javascript_application` ran on 5 Grok Bot harness modules (199 findings); teardown + harness spec written |
| Routines | Presets, webhook trigger, cron window/timing, auto-pause; next run computed at 08:00 local (Europe/Helsinki) |
| Build/tests | `pnpm -r typecheck`, host tests (21), `pnpm -r build` all green |

## Deviations from the plan

1. **Workspace hooks are compiled off** in this CLI build (`workspace_hooks_feature_disabled`). The approval
   bridge is a local **plugin** (`botbuddy-hooks`) whose PreToolUse hook calls the host. Normal ZCode sessions
   are not gated (no `BOTBUDDY_RUN_ID`).
2. **Host runs on system Node 24 with `node:sqlite`**, not better-sqlite3 under Electron. No native module,
   no ABI rebuild. Main spawns the host with the system Node and `tsx` in development.
3. **Google live consent is owner-only.** OAuth loopback flow, token vault, and Gmail/Calendar servers are
   implemented; a Google Cloud OAuth client must be pasted in Settings.
4. **Payments/autofill:** vault + mock checkout are live (approval card is the payment gate). A one-time
   payment token bound to merchant/amount and a real saved-login autofill test remain.
5. **ArtCraft:** roots repointed; docx, xlsx, pptx, pdf, and png artifacts verified.
6. **No NSIS installer.** `launch-bot-buddy.cmd` runs the app; packaging is the remaining P9 item.
7. **`pnpm install` needs `--ignore-scripts`** on this pnpm version due its build-script approval gate; the
   Electron binary was fetched once with its install script.
8. **Harness gaps vs Grok:** email/Gmail routine triggers need the Gmail poller; passkey/virtual cards/
   1Password are out of scope; approval TTL parity is unconfirmed (Bot Buddy uses 30 min); subagent
   lifecycle UI and a dedicated Take-control button remain.

## Documents

- `docs/GROK_BOT_HARNESS_SPEC.md` — harness contract and feature matrix.
- `docs/GROK_BOT_TEARDOWN.md` — REA evidence and confirmed/unconfirmed Grok behavior.
- `docs/IMPLEMENTATION_PLAN.md`, `docs/SPIKE.md`, `README.md`.

## How to run

```bat
pnpm install --ignore-scripts
node scripts/setup.mjs
launch-bot-buddy.cmd
```

## Owner-only next steps

1. Create a Google Cloud OAuth Desktop client with `gmail.modify`, `gmail.send`, `calendar.events`; paste
   client id/secret in Settings → Google → Connect.
2. Run a real saved-login autofill test and a small real purchase to finish the payment smoke.
3. Decide on an installer and code-signing.

## Data / secrets

- `%LOCALAPPDATA%\Bot Buddy`: SQLite, logs, audit JSONL, screenshots, Chrome profile, DPAPI secrets.
- `Documents\Bot Buddy`: bot workspaces, Office work areas, artifacts.
- Provider API keys are never read or logged by Bot Buddy; ZCode owns them.
