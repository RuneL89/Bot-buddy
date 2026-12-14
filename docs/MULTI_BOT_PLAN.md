# Multi-Bot System, Custom ArtCraft Mascots & Front-Page Bot Inventory — Contract

Status: **Approved (rev 1, 2026-12-13; rev 2 amendment 2026-12-14 — see §7; rev 3 amendment 2026-12-14 — see §7)**. Source: 32-question owner requirements interview + approved implementation plan.

## 1. Purpose & Scope

Bot Buddy moves from a single hardcoded assistant ("Buddy", `slug = 'primary'`) to a multi-bot workspace where **Bot Buddy** stays the pinned, non-deletable, all-purpose default teammate and the owner can create, customize, chat with, and delete specialized bots on both **Desktop** and **Android Phone**.

Each specialist bot has:
- Its own PC folder (`Documents\Bot Buddy\Bots\<slug>\`, optional custom folder on Desktop) with structured layout: `personality.md`, `purpose.md`, `AGENTS.md`, `files/`, `outputs/`, `avatar.png`, and a `.botbuddy-bot` marker.
- An explicit model chosen during setup (editable later).
- Disk-backed `personality.md` and `purpose.md` consulted before every new task (host-injected + `AGENTS.md` standing rule) and delta-injected on resumed chats when edited on disk or in-app.
- An **AI-driven 5-step setup wizard** (pitch + model → skippable clarifying questions → LLM drafts name/slug/tagline/`personality.md`/`purpose.md`/recommended tool permissions → final step uses **ArtCraft PhotoCraft MCP** over a base Bot Buddy mascot template to draw themed accessories/props → review/approve).
- A **front-page Bot Inventory** landing screen on both Desktop and Phone: Bot Buddy as a larger featured hero card at top, specialist cards sorted by most recent activity below with search, custom mascots, live status / Needs-you badges, last conversation preview (chat title + message count + relative timestamp), and quick `+ New chat` & settings actions.

## 2. Locked Decisions

| ID | Decision | Rationale |
|---|---|---|
| D-MB-1 | **Full Desktop + Phone parity** for bot inventory, AI setup wizard, editing `personality.md`/`purpose.md`, browsing/uploading `files/` & `outputs/`, mascot regeneration, and total deletion. | Owner requirement (Q1, Q10, Q28). Phone `POST /bots` always derives `Documents\Bot Buddy\Bots\<slug>` server-side; custom PC paths and `"Open folder in Explorer"` stay Desktop-only. |
| D-MB-2 | **Landing home screen on both apps**: Desktop adds `Bots` as top/default sidebar tab; Phone adopts a 4-tab bottom bar (`Bots · Chat · Tasks · Hub`) landing on `Bots`. | Owner requirement (Q2, Q20). Clicking a bot card opens straight into its latest conversation (Q4). |
| D-MB-3 | **Bot Buddy primary defaults locked**: pinned first as a featured hero card, non-deletable, fixed built-in defaults (only specialist bots use editable `personality.md` & `purpose.md`). | Owner requirement (Q3, Q17). |
| D-MB-4 | **Disk files are single source of truth** for `personality.md` and `purpose.md`. | Owner requirement (Q25). Manual edits in VS Code/Notepad appear immediately in Desktop/Phone and on the next run. |
| D-MB-5 | **Host-injected + `AGENTS.md` + resumed-chat delta**: new sessions inject both `.md` files and store `sessions.persona_hash`; resumed turns compare current disk hash and inject a compact `"Updated bot instructions"` delta if changed. | Owner requirement (Q6, Q26). |
| D-MB-6 | **Approval-gated bot self-edits (`A4`)**: bots read `personality.md`/`purpose.md` freely; any write/edit/delete targeting `personality.md`, `purpose.md`, or `AGENTS.md` inside `Bots\` is classified `A4` in `packages/shared/src/action-classes.ts`. **Superseded by D-AP-2 of `docs/APPROVAL_POLICY_PLAN.md` (2026-12-14): the bot's own folder is a free zone; instruction-file edits there need no card.** | Owner requirement (Q8). |
| D-MB-7 | **Blank AI-driven wizard (no static templates)**: pitch + explicit model → 2–4 skippable clarifying Qs → LLM proposes name/slug/tagline/`personality.md`/`purpose.md`/recommended disabled MCP tools → ArtCraft PhotoCraft custom mascot over base template with Approve/Regenerate/Tweak/Skip → finalize. | Owner requirement (Q9, Q12, Q13, Q14, Q15, Q21, Q32). A5 payment tools can never be added to `recommendedDisabledTools`. |
| D-MB-8 | **Custom ArtCraft PhotoCraft mascot everywhere + regeneratable later**: staged inside `Office\_mascot_gen\<jobId>\` (PhotoCraft's configured read/write root), run with only `photocraft` allowed, validated as PNG, saved to `<bot.workspacePath>\avatar.png`, served via `GET /bots/:id/avatar`. | Owner requirement (Q11, Q15, Q16). |
| D-MB-9 | **Total deletion**: deleting a specialist bot (Desktop or Phone) cancels any active run for it, deletes all its DB rows (messages, sessions, runs, tasks, routines, memory, skills, bot), and permanently removes its PC workspace folder after verifying `.botbuddy-bot` marker and safe non-root/non-system path. | Owner requirement (Q27). Refuses primary bot (`is_primary = 1`). |
| D-MB-10 | **Shared Auto Review & rules; private per-bot memory; full laptop access + own `--cwd`**; deliverables go to `outputs/`. | Owner requirement (Q22, Q23, Q24). |
| D-MB-11 | **Global single-run serialization + full bot badging**: one active run at a time globally (other bots' sends queue cleanly FIFO or cancel with `interrupt: true`), with bot name + custom mascot badges on Approvals, Tasks, Activity, and Notifications, plus bot filter in Tasks & Activity, and bot pickers in Routines & Coding. | Owner requirement (Q30, Q31). |
| D-MB-12 | **Independent bots**: no bot-to-bot handoff/delegation. | Owner requirement (Q32). |
| D-MB-13 | **Card preview = chat title, message count & relative timestamp** (no body snippet); zero-chat fallback `"No chats yet"`; ordering = Bot Buddy pinned first, specialists by most recent conversation activity DESC + search filter. | Owner requirement (Q18, Q19, Q29). |

## 3. Data Model — Migration `v7`

Inside `Store` constructor ladder (`apps/host/src/store.ts`):
- `ALTER TABLE bots ADD COLUMN tagline TEXT`
- `ALTER TABLE bots ADD COLUMN avatar_path TEXT`
- `ALTER TABLE bots ADD COLUMN avatar_updated_at TEXT`
- `ALTER TABLE bots ADD COLUMN is_primary INTEGER NOT NULL DEFAULT 0`
- Backfill: `UPDATE bots SET is_primary = 1 WHERE slug = 'primary'` (and if no row has `is_primary = 1`, mark the oldest row `is_primary = 1`).
- `ALTER TABLE sessions ADD COLUMN persona_hash TEXT`
- Stamp `schema_migrations` version `7`.

## 4. Host Route Contracts & Tailnet Allowlist

Registered once in `registerApiRoutes` (`apps/host/src/server.ts`):
- `GET /bots` — returns enriched `BotSummary[]` (ordered primary first, then `COALESCE(lastChat.lastActiveAt, created_at) DESC`):
  - Existing snake_case columns preserved for backwards compatibility plus `tagline`, `is_primary` / `isPrimary`, `hasAvatar`, `avatarUpdatedAt`, `lastChat: { sessionId, title, messageCount, lastActiveAt } | null`, `status: 'idle' | 'working' | 'needs_you'`, `pendingCount`.
- `GET /bots/:id` — enriched bot + `personalityMd`, `purposeMd`, `disabledTools`, `model`.
- `POST /bots/wizard/questions` — `{ pitch, name?, model? }` → `{ questions: string[] }`.
- `POST /bots/wizard/draft` — `{ pitch, name?, model?, answers?: Array<{ question, answer }> }` → `{ name, slug, tagline, personalityMd, purposeMd, recommendedDisabledTools, mascotBrief }`.
- `POST /bots/wizard/mascot` — `{ name, tagline?, personalityMd, purposeMd, model?, tweak? }` → `{ ok: true, jobId, previewUrl }` or `{ ok: false, error }`.
- `GET /bots/wizard/mascot/:jobId` — `image/png` stream of staged preview.
- `POST /bots` — `{ name, slug?, tagline?, model, workspacePath?, personalityMd, purposeMd, disabledTools?, mascotJobId? }` → creates bot, scaffolds workspace + `.botbuddy-bot`, writes `.md` files, moves `avatar.png`, audits `bot_create` (`vaultActor`), broadcasts `bot.created`. Phone requests ignore/reject custom `workspacePath` outside `botsRoot`.
- `PUT /bots/:id` — `{ name?, tagline?, model?, personalityMd?, purposeMd? }` → validates (400 if editing md on primary), writes disk `.md` files directly, updates DB, audits `bot_update`, broadcasts `bot.updated`.
- `POST /bots/:id/avatar/generate` — `{ tweak?, model? }` → runs PhotoCraft mascot pipeline, writes `<workspacePath>/avatar.png`, updates `avatar_path`/`avatar_updated_at`, audits `bot_avatar_generate`, broadcasts `bot.updated`.
- `GET /bots/:id/avatar` — serves `<workspacePath>/avatar.png` (`image/png`, `404` if absent).
- `DELETE /bots/:id` — refuses primary (`400`), cancels active run for bot, removes all DB rows (`messages`, `sessions`, `runs`, `run_events`, `run_classifications`, `tasks`, `waits`, `approvals`, `routines`, `routine_runs`, `memory`, `skills`, `playbooks`, `triggers`, `bot_capabilities`, `bots`), verifies `.botbuddy-bot` marker + safe path, `rmSync(workspacePath, { recursive: true, force: true })`, audits `bot_delete`, broadcasts `bot.deleted`.
- `GET /bots/:id/files` — lists files in `files/` and `outputs/`.
- `POST /bots/:id/files` — multipart upload directly into `files/` (audited `bot_file_upload`).
- `GET /bots/:id/files/download?folder=files|outputs&name=...` — streams file safely (traversal blocked).
- `DELETE /bots/:id/files?folder=files|outputs&name=...` — deletes file inside `files/` or `outputs/` (audited `bot_file_delete`).
- `POST /bots/:id/open-folder` — Desktop-only (blocked on tailnet); opens `<workspacePath>` in Explorer.

### Tailnet Allowlist (`apps/host/src/tailnet.ts`)
Admit anchored rules (with owner-review comments and `devices.test.ts` positive + near-miss `403` + actor tests):
- `GET /bots/:id`, `POST /bots`, `PUT /bots/:id`, `DELETE /bots/:id`
- `POST /bots/wizard/questions`, `POST /bots/wizard/draft`, `POST /bots/wizard/mascot`, `GET /bots/wizard/mascot/:jobId`
- `GET /bots/:id/avatar`, `POST /bots/:id/avatar/generate`
- `GET /bots/:id/files`, `POST /bots/:id/files`, `GET /bots/:id/files/download`, `DELETE /bots/:id/files`
- Never admit `/bots/:id/open-folder`, `/internal/*`, `/hooks/*`.

## 5. Work Items

| ID | Area | Deliverable |
|---|---|---|
| HW-25 | Shared | `BotRecord`/`BotSummary` types + `A4` classification for `personality.md`/`purpose.md`/`AGENTS.md` writes inside `Bots\` + `classifier.test.ts` |
| HW-26 | Host DB & Workspace | Migration `v7`, `readBotDocs`/`writeBotDocs`, `.botbuddy-bot` marker, specialist `AGENTS.md` + `outputs/`, `composePrompt` injection + resumed-session delta |
| HW-27 | Host Queue & Scoping | Global single-run serialization (`findAnyActiveRun`, cross-session FIFO queue drain), Routines/Coding `botId`, `/tasks`/`/activity`/`/approvals` bot metadata + `?botId=` filter, `/files/read` `botId` |
| HW-28 | Host Bot CRUD & Files | Enriched `GET /bots`, `GET/POST/PUT/DELETE /bots/:id` (total deletion), `/bots/:id/avatar`, `/bots/:id/files*`, `/bots/:id/open-folder`, `tailnet.ts` allowlist + `devices.test.ts` |
| HW-29 | Host Wizard & Mascot | `bot-wizard.ts` (dual-wire clarifying Qs & proposal), `mascot-gen.ts` + `base-buddy-mascot.png` (PhotoCraft MCP staging/generation/cleanup + Retry/Tweak/Skip) + unit tests |
| MB-1 | Desktop | `BotAvatar`, `BotInventory` (default landing tab), `BotWizard`, `BotSettingsModal`, `App.tsx` multi-bot fixes, Routines/Coding pickers, Tasks/Activity/Approvals/Notification badges |
| MB-2 | Mobile | 4-tab nav (`Bots · Chat · Tasks · Hub`), `BotsData`/`BotsStore` + JVM tests, `BotInventoryScreen`, `BotAvatar`, `BotWizardScreen`, `BotSettingsScreen` (incl. files/outputs), `ChatScreen` `botId` fix, Routines/Coding pickers, badging/notifications |
| MB-3 | Release | Full host/desktop/mobile gates, live throwaway-host E2E (incl. PhotoCraft mascot + total delete), `STATUS.md`, `OWNER_GUIDE.md`, DOX `AGENTS.md`, staged v1.5.0 APK (code 24) |

## 6. Operational Cautions

- Never touch D-V8 owner files (`apps/host/src/google.ts`, `servers/calendar/index.js`, `servers/gmail/index.js`) or `apps/host/src/payments.ts`.
- Never log provider API keys or prompt/file contents; wizard logs carry counts/latency/model/wire/outcome only.
- Total deletion must refuse `is_primary === 1` and refuse deleting any path missing `.botbuddy-bot` (or outside `botsRoot` without a verified matching `botId` in `.botbuddy-bot`).
- Mascot generation must never bypass `HARD_DENY_PATTERNS` or A5 payments; its internal run restricts tools to `photocraft` only.

## 7. Amendment Log

### Rev 2 — 2026-12-14 (owner-reported: ArtCraft mascot timed out on step 4)

Diagnosis (live reproduction with event capture): PhotoCraft itself worked (`doc_open`/`command_list`/`command_run`/`doc_export` all `ok`). The mascot run died because the reasoning model spends ~20 s of hidden reasoning before **each** tool call (7,499 `reasoning.delta` events), so only 3 of ~15 shapes landed inside the old 95 s cap. Two changes, plus one latent bug exposed by the tests:

- **Mascot run is now prescriptive and few-turn** (`mascot-gen.ts`): the prompt embeds the base-image geometry anchors (head/eyes/antenna/torso boxes), the exact `shape.create` call shape and brand palette, forbids `command_list`, brush tools and previews, and caps the design at 6 shape calls then one `doc_export`. Live measurement: **46 s, exitCode 0**, hat + sunglasses + camera rendered.
- **Timeout budget raised**: host `DEFAULT_MASCOT_TIMEOUT_MS` 95 s → **240 s**; mobile `longClient` read timeout 140 s → **300 s** (mobile **v1.5.1 / code 25**, staged `botbuddy-25-1.5.1.apk`) so the phone can never cut off a slower reasoning model before the host does. Desktop IPC has no request timeout and needs no change.
- **Latent bug fixed** (`models.ts` `applyModelForSpawn` restore): restoring `provider_config.json` could fail with `EPERM` on `rename` while another process held the file (observed 2026-12-04 and 2026-12-14), leaving Bot Buddy's temporary `defaultModelSelection` in the owner's ZCode config — a subsequent spawn then failed with *"Select a model before sending a message"*. The restore now (a) refuses to overwrite bytes another writer changed (dirty-hash guard), (b) falls back to a direct truncating write when `rename` hits `EPERM`, and (c) retries in the background for ~6 s before logging an error. The owner's config was repaired in place (backup kept at `~/.zcode/v2/provider_config.json.pre-repair`).

Gates after the fix: host `typecheck` + **27 files / 193 tests**, mobile `testReleaseUnitTest` (465 tests) + `assembleRelease`, live mascot run 46 s green. Item IDs above are unchanged; MB-3's staged-APK note now reads v1.5.1 / code 25.

### Rev 3 — 2026-12-14 (approval policy — supersedes D-MB-6)

The approval-policy relaxation contract (`docs/APPROVAL_POLICY_PLAN.md` rev 1, D-AP-2) makes the acting bot's own folder a free zone: writes, overwrites, deletes, shell confined to it, and edits of the bot's own instruction files (`personality.md`, `purpose.md`, `AGENTS.md`) are auto-allowed without an approval card. This supersedes **D-MB-6** (the earlier `A4` approval-gated bot self-edits rule) for the bot's own folder only — another bot's folder remains an outside path and instruction files there still classify `A4`. D-MB-6's text above is kept with a supersession annotation; item IDs above are unchanged. The rest of this contract (multi-bot CRUD, inventory, wizard, mascots, deletion, queueing, 4-tab nav) stands.
