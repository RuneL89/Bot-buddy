# Approval Policy Relaxation: Free Zones, Narrow Rules, Rules Screen — Contract

Status: **Approved (rev 1, 2026-12-14)**. Source: 16-question owner interview ("bots ask for approval on way too strict conditions … only if it has real-world consequences").

> **Amendment 2026-12-16 (Android chat):** the phone's permission chip opens on Full Access for every chat and keeps the choice across messages until changed (HW-6 elevation per run, now also carried through queued sends via migration v9). All hard limits in D-AP-12 remain unchanged.

## 1. Purpose & Scope

The owner reports approval cards on actions without real-world consequence (editing a bot's own docs/files, deleting temp files in its folder, vault reads, ZCode bookkeeping tools) and a broad, unremovable "Always allow" rule.

This change makes two folders free zones, narrows classification to real-world consequences, makes "Always allow" target-scoped, removes pre-existing auto rules once on upgrade, and adds a Rules screen on desktop and phone.

Hard limits are unchanged: hard deny list never overridable; A5 payments always carded (even under Run everything / Full access); ask-first rules win; background/routine cards expire after 30 minutes.

## 2. Locked Decisions

| ID | Decision |
|---|---|
| D-AP-1 | **Cards stay for**: sending anything outward (email send/reply/forward, calendar invites/RSVP, browser upload/submit/send/post/publish/share); paying/ordering (A5); account & security changes (net user, icacls/takeown, reg change, schtasks delete, uninstall, taskkill/shutdown/bcdedit, vault changes); destructive changes outside the free zones (delete/overwrite files). |
| D-AP-2 | **Acting bot's own folder is a free zone** (`bots.workspace_path`, recursive, incl. personality.md, purpose.md, AGENTS.md, files/, outputs/, notes/, skills/): writes, overwrites, deletes and shell confined to it are auto-allowed. The bot may edit its own instruction files without a card (supersedes D-MB-6 in `docs/MULTI_BOT_PLAN.md`). Only the acting bot's own folder qualifies; another bot's folder is an outside path. |
| D-AP-3 | **`Documents\Bot Buddy\Office` (`paths.ts` `officeRoot`) is a free zone** for all office/ArtCraft writes, including destructive office operations inside it. |
| D-AP-4 | **Outside the free zones**: reads and new-file writes/edits free; overwriting an existing file and deleting files ask (current behaviour). System-path writes stay A4. |
| D-AP-5 | **Gmail/Calendar**: sends, invites, RSVP, deletes stay carded; drafts, labels, archive, mark-read, personal events without guests stay free (unchanged). |
| D-AP-6 | **Vault**: `read_entry` → A0 (free); uncatalogued vault tools stay A3. Only vault changes/deletes ask. |
| D-AP-7 | **Browser/desktop**: navigation, clicks, typing, form fill, downloads, screenshots free; tool names matching `(^|_)(upload|submit|send|post|publish|share|comment|tweet)($|_)` → A3 card; pay/checkout A5. |
| D-AP-8 | **ZCode bookkeeping tools** (`WaitForMcpServers`, `ReadSession`/`ReadSessions`, `ListSessions`/`ListSession`) → A0 bookkeeping. **`mcp__node_repl__js`** is code execution: classify its `code`/`script` text with the Bash text classifier (hard-deny → DENY, A4 patterns → A4, else A2). |
| D-AP-9 | **Migration v8** deletes `rules` rows with `source='auto'` once (incl. the 2026-11-29 `Always allow Bash`); `source='user'` rules survive. Cards keep Allow once / Always allow / Deny (no task-scope button). |
| D-AP-10 | **"Always allow" is narrow**: match = tool + target where derivable — `recipient` (gmail `to`/`cc`, calendar `attendees`), `pathPrefix` (file path), `domain` (URL host), `commandPattern` (exact escaped Bash command); fallback `{ tool }` when no target exists. Human label names the target. |
| D-AP-11 | **Rules screen, full parity desktop + phone**: list standing rules (label, bot/global, match, created), delete with confirm, add rule (scope: bot or global; effect: allow or ask; match type: tool, pathPrefix, domain, commandPattern, recipient). Host `GET/POST/DELETE /rules`; phone writes audited `phone:<device-id>`. Phone placement: new Hub row **Approval rules**. |
| D-AP-12 | **Hard limits unchanged**: hard deny, A5 payments in every mode/elevation, ask-first wins, 30-min background expiry. |

## 3. Classifier Contract (`packages/shared/src/action-classes.ts`)

`ClassifyOptions` gains `workspacePath?: string; officeRoot?: string; baseDir?: string` (pure string/path work via `node:path`).

- **Free zone**: resolve `rawPath` against `baseDir` (`baseDir` = run cwd; relative paths resolve there), normalise separators, case-insensitive prefix match against acting bot's `workspacePath` or `officeRoot` (a `..` that escapes the root does not match). Helper `inFreeZone(rawPath, opts)`.
- **`classifyWrite`** order: PROTECTED DENY → **free zone ⇒ A2** (`write in bot folder`) → SYSTEM_PATH A4 → BOT_INSTRUCTIONS A4 (instruction files in own folder are already freed by the prior step; another bot's folder stays A4) → existingPath A4 → A2.
- **`classifyBash`**: after hard-deny, before A4 patterns: `shellConfinedToFreeZone(cmd, baseDir, roots)` — true when cwd is inside a free zone, the command has no `..` segments, no absolute path tokens (or `%VAR%`, `~`, `$env:`) resolving outside the roots, and it only hits path-scoped A4 patterns (rm/del/erase/rmdir/rd/remove-item, truncate, redirect overwrite, move-item/rename-item, set-content/add-content/out-file/tee/sed -i/writefile) → **A2** `shell in free zone`. Non-path A4 patterns (taskkill/shutdown/bcdedit, reg, schtasks, net user, icacls/takeown, uninstall, git reset --hard/clean -f/push --force) are never freed.
- **`classifyOffice`**: collect path-like targets from input (`path`, `file`, `file_path`, `source`, `target`, `input`, `output`, `outputPath`, `dest`, `destination`, or any string containing `:\`); if at least one target exists and all are in a free zone (officeRoot or own workspace) → A2 (including destructive commands); else current behaviour (A0 read / A4 destructive / A2 write).
- **`classifyVault`**: `read_entry` → A0; other vault tools A3.
- **`classifyBrowser`**: pay/checkout A5 first; then explicit send/upload regex above → A3; then existing A2/A0 branches.
- **Bookkeeping**: add `waitformcpservers`, `readsessions?`, `listsessions?` to the A0 bookkeeping branch. `node_repl`/`js` → run its `code`/`script` through `classifyBash`.

## 4. Host Contract (`apps/host/src/policy.ts`, `approvals.ts`, `server.ts`, `store.ts`)

- `PolicyInput` + `AuthorizeInput` gain `workspacePath?`, `officeRoot?`, `cwd?`; `policy.evaluate` passes them to `classifyToolCall`. The decision ladder is otherwise unchanged (hard deny → pause → tri-state permission → mode → coding → elevation → ask rules → allow rules → defaults).
- Hook handler `POST /internal/hooks/pretooluse`: `bot = store.getBot(botId)`, `cwd = input.cwd ?? bot.workspace_path`, `workspacePath = bot.workspace_path`, `officeRoot` from `paths.ts`; `pathExists` resolves against `cwd` and reads `target_file` too; pass `cwd`, `workspacePath`, `officeRoot` into `authorize`.
- **Narrow Always-allow** (`approvals.ts decide`, `scope==='always'`): `alwaysAllowMatch(toolName, args)` → `{ tool, recipient }` / `{ tool, pathPrefix }` / `{ tool, domain }` / `{ tool, commandPattern }` / `{ tool }` fallback; label e.g. `Always allow Gmail send to bob@x.com` or `Always allow Bash: rm temp.txt`. `policy.ts ruleMatches` gains `recipient` (matches `to`, `recipient`, `attendees` — string or array, case-insensitive); `pathPrefix` also reads `filePath` and `target_file`.
- **Rules API**:
  - `GET /rules` → array of `{ id, scope, botId, botName?, effect, match: object, label, source, createdAt, expiresAt? }`.
  - `POST /rules` body `{ scope: 'bot'|'global', botId?: string (required for bot), effect: 'allow'|'ask', match: object, label?: string }`; validate match keys ⊆ `{tool, server, actionClass, pathPrefix, domain, commandPattern, recipient, amountMax}` and at least one key; bot lookup for scope bot (404/400); `store.insertRule` keeps the 20-cap; audit via `vaultActor(req)` `rule added: <label>`. Returns the created rule.
  - `DELETE /rules/:id` → 404 unknown, else deletes (`store.deleteRule`), audits `rule deleted: <label>`, returns `{ ok: true }`.
- **Migration v8** in the `Store` constructor ladder: `DELETE FROM rules WHERE source = 'auto'` + stamp `schema_migrations` 8.
- **Tailnet allowlist** (`tailnet.ts`, owner-review comment): add `GET /rules`, `POST /rules`, `DELETE /rules/:id`; `devices.test.ts` positives, near-miss 403s, `phone:<device-id>` audit assertions. `/internal/*` stays hard-404.

## 5. Desktop UI Contract (`apps/desktop/src/renderer/src/components/ApprovalRules.tsx` + `App.tsx`)

- New self-contained component mounted in **Settings** (card "Approval rules").
- Lists rules: label, scope (All bots / bot name), match summary, created date; Delete behind `ConfirmDialog`.
- **Add rule** form: scope (All bots / a bot), effect (Allow / Ask first), type (Tool / Path prefix / Domain / Command pattern / Recipient), value input, Save. Validation: value required; pathPrefix/commandPattern/domain sanity-checked; server error shown.
- All host traffic through the preload bridge (`api.request`). Card wording unchanged (Allow once / Always allow / Deny).

## 6. Mobile UI Contract (`apps/mobile/**`)

- `Destinations.kt`: `APPROVAL_RULES = 22` (Hub sub-screen; `isHubSubScreen` range extended to `10..22`; back → Hub). `NavTargets.kt` `TAB_RULES = "rules"`. `MainActivity.kt` `SaveableStateProvider` branch.
- `HubScreen.kt`: new **Approval rules** row (replaces the read-only "N rule(s)" hint on Settings where sensible).
- `ui/ApprovalRulesScreen.kt` + pure `data/ApprovalRulesData.kt` (`parseRules`, `validateNewRule`) and JVM tests (`ApprovalRulesDataTest.kt`): list with bot filter chips, delete with confirm, Add sheet (scope/bot, effect, match type, value).
- `AlwaysAllowDialogV2` copy: standing rule is narrow; removable in Hub ▸ Approval rules.
- Release bump handled in the release wave: **v1.6.0 / code 27**, staged `botbuddy-27-1.6.0.apk`.

## 7. Work Items

| ID | Area | Deliverable |
|---|---|---|
| AP-1 | Shared | Free-zone classifier + bookkeeping/node_repl/browser/vault rules + `classifier.test.ts` updates |
| AP-2 | Host | Policy input wiring + hook cwd/pathExists fix + narrow always-allow + `ruleMatches` recipient + rules API + tailnet allowlist + migration v8 + tests (`policy.test.ts`, `approvals.test.ts`, `bots.test.ts`, `devices.test.ts`, `store.test.ts`) |
| AP-3 | Desktop | `ApprovalRules.tsx` Settings card + typecheck/build |
| AP-4 | Mobile | `APPROVAL_RULES = 22`, Hub row, `ApprovalRulesScreen.kt`, `ApprovalRulesData.kt` + JVM tests, Always-allow copy, Gradle gates |
| AP-5 | Release/Docs | v1.6.0 staging, docs amendments (`REQUIREMENTS` §3, `MULTI_BOT_PLAN` rev 3 D-MB-6 superseded, OWNER_GUIDE, README limitation, STATUS, AGENTS, host/mobile AGENTS), isolated-host smoke, real-host restart (migration v8), verifier sign-off, commit+push |

## 8. Gates / DoD

- Host: `pnpm --filter @botbuddy/shared typecheck && pnpm --filter @botbuddy/host typecheck && pnpm --filter @botbuddy/host test` green, including new pins: free-zone write/overwrite/delete/shell, other-bot folder A4, office free vs outside, vault read A0, browser send A3, bookkeeping A0, node_repl js classification, migration v8 removes only `auto` rules, narrow always-allow same-target allow / different-target ask, `/rules` CRUD + audit, tailnet allowlist positives/negatives/actor.
- Desktop: typecheck + build green.
- Mobile: `./gradlew testReleaseUnitTest --rerun-tasks && ./gradlew assembleRelease` green.
- Live smoke on isolated throwaway host: hook probes show allowed edit of own personality.md, allowed delete in own `outputs/`, ask for `rm` of a Desktop file, ask for Gmail send, allow for vault read; narrow rule allows only its target; old `Always allow Bash` removed after migration.

## 9. Operational Cautions

- Never touch `apps/host/src/payments.ts`, `apps/host/src/google.ts`, `servers/calendar/index.js`, `servers/gmail/index.js` (D-V8). A5 and hard-deny tests must remain green and unmodified in intent.
- Never log provider keys or prompt contents; rule audits carry labels/masks only.
- The real DB migration runs on the next host start: restart the host once after deployment and verify `GET /rules` no longer contains `Always allow Bash`.
