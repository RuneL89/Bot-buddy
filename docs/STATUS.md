# Bot Buddy v0.1 — status and verification

Date: 2026-11-27 (updated)
State: **usable on this machine**; owner-only integrations remaining.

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
