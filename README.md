# Bot Buddy

A local-only personal agent for Windows: Electron chat UI, a local host service, and the ZCode CLI as the
agent brain. It chats, uses Gmail/Calendar, drives a dedicated Chrome profile, controls the desktop, makes
office documents through ArtCraft, codes through ZCode, runs routines, and gates sensitive actions behind
approval cards. No cloud computer; state stays on this PC.

## Run it

Requirements: Node 24, ZCode 4.0 installed, Chrome, Windows 10/11. ArtCraft apps and the REA package are
optional integrations.

```bat
pnpm install --ignore-scripts
node scripts/setup.mjs
launch-bot-buddy.cmd
```

`setup.mjs` installs the local `botbuddy-hooks` ZCode plugin (the approval bridge), registers the Bot Buddy
MCP servers plus REA, and repoints the ArtCraft roots to `Documents\Bot Buddy\Office`. It backs up
`~/.zcode/cli/config.json` first.

The app starts the host automatically if it is not already running. The host is a loopback-only Node service
on a random port with a per-launch bearer token in `%LOCALAPPDATA%\Bot Buddy\run\host.json`.

## What works today

- **Chat** with streaming ZCode runs, persisted sessions, and resume after restart.
- **Approval cards**: Auto Review policy, Allow once / Always allow / Deny, per-task elevation, 30-minute
  background expiry, hash-chained audit log, hard deny list.
- **Grok-parity harness**: `auto_review | read_only | run_everything` modes, 20 rules × 1,000 chars with
  dedupe/oldest-eviction, tri-state per-tool permissions (`always_allow | needs_approval | blocked`),
  refusal-final, cron windows/timing, webhook + MCP-event triggers, and skills.
- **Harness**: durable tasks, `wait_until` / `wait_for_file` / `wait_for_owner` waits, timer resume,
  routines with cron presets, playbooks, per-bot memory.
- **MCP tools**: Gmail, Calendar, browser (dedicated Chrome profile over CDP), desktop (screenshots,
  windows, click/type/launch), tasks, memory, REA (263 tools).
- **Vault**: DPAPI-encrypted card and site-login storage; browser login autofill and saved-card checkout
  fill inside the server. Mock checkout verified end-to-end through the A5 payment card.
- **Coding**: project picker, overlay workspace with a junction to the repo, full-auto edits and commands
  inside the project, hard guardrails still active.
- **Office**: native ArtCraft servers repointed to `Documents\Bot Buddy\Office`; docx, xlsx (with formula),
  pptx, pdf, and png artifacts all created and verified.

## Not wired yet (honest list)

- Live Google OAuth needs your own Google Cloud OAuth client (Settings → Google). The flow, token vault,
  and Gmail/Calendar servers are implemented; consent is the missing owner step.
- Saved-login autofill is implemented but has not been exercised against a real site credential yet.
  The payment path uses the approval card as its gate; a separate one-time payment token is still future
  hardening.
- Real-money checkout is owner-only (mock checkout is automated).
- An NSIS installer is not built; use `launch-bot-buddy.cmd` for now.

## Layout

```
apps/desktop   Electron main + preload + React renderer
apps/host      host service: policy, approvals, DB, ZCode runner, triggers, Google, vault
packages/shared  types, classifier, redaction
servers/       gmail, calendar, browser, desktop, tasks, memory MCP servers
plugins/       local ZCode plugin with the PreToolUse approval hook
docs/          requirements, research, implementation plan, spike, status
.state/        phase status, verification evidence, backups (local)
```

Data: `%LOCALAPPDATA%\Bot Buddy` (DB, logs, audit, Chrome profile, vault refs) and
`Documents\Bot Buddy` (bot workspaces, Office files, artifacts).

## Safety

Auto Review allows reads, navigation, and ordinary writes; cards cover sends, deletes/overwrites,
security changes, and payments. Payments are always carded and per-task elevation cannot bypass them.
Secrets live in the Windows user vault (DPAPI), never in prompts or logs. The audit chain can be verified
from Settings. The bot treats email, web pages, documents, and tool output as untrusted data.

## Documents

- `docs/REQUIREMENTS.md` — locked owner requirements.
- `docs/GROK_BOT_HARNESS_SPEC.md` — the harness contract derived from the teardown.
- `docs/GROK_BOT_TEARDOWN.md` — REA evidence, confirmed vs unconfirmed Grok Bot behavior.
- `docs/IMPLEMENTATION_PLAN.md` — architecture, phases, acceptance criteria.
- `docs/STATUS.md` — what is verified, what remains.
- `docs/SPIKE.md` — Phase 0 gate evidence.
