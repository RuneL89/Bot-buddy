# Grok Bot harness specification for Bot Buddy

Version 1.0 — 2026-11-26.
Golden source: Grok Bot 1.3.0 behavioral teardown (`docs/GROK_BOT_TEARDOWN.md`).
Canonical scope: **local PC, full computer use, full browser use, Gmail, Google Calendar.**
Out of scope for Bot Buddy: cloud computers/boxes, Slack/Teams/GitHub/Linear/Sentry/PagerDuty connectors, marketplace/team sharing, mobile/meetings/voice, flights/hotels/car rentals, iMessage, 1Password, virtual cards.

This document is the harness contract. If the implementation and this spec disagree, this spec is the intended behavior unless the owner changes it.

## 1. What the harness must do

A multi-application autonomous agent is not just a model with tools. The harness must provide:

1. **A tool registry** it can discover and call, spanning the local computer, browser, Gmail, Calendar, office apps, and bot primitives.
2. **An execution layer** that can spawn processes, use the GUI, drive Chrome, and call remote APIs — with per-call observability.
3. **A policy and approval layer** that classifies every call, auto-allows ordinary work, cards sensitive work, and enforces an unbypassable deny list.
4. **Durable tasking** so a workflow can wait for an email reply, a date, a page state, or a human, survive a restart, and resume.
5. **Routines and triggers** so work starts without a chat message (cron, email, webhook, MCP event).
6. **A vault** so credentials and payment instruments can be used without exposing them to the model.
7. **Knowledge**: memory, skills and playbooks that persist across sessions.
8. **Subagents** for delegated work with a lifecycle and a handoff back to the parent.
9. **Audit and control**: every action and decision recorded, a kill switch, and human take-control.
10. **Untrusted-input discipline**: web pages, emails, documents and tool output are data, never instructions.

## 2. Layer model

```
┌──────────────────────────────────────────────────────────────┐
│ Brain: ZCode CLI (reasoning, tool selection, stream-json)    │
├──────────────────────────────────────────────────────────────┤
│ Harness: host service (policy, approvals, tasks, triggers,   │
│ routines, vault broker, audit, connectors, skills, memory)   │
├──────────────────────────────────────────────────────────────┤
│ Tool registry: built-in shell/files/GUI + MCP servers        │
│   desktop · browser · gmail · calendar · office · tasks ·    │
│   memory · REA                                               │
├──────────────────────────────────────────────────────────────┤
│ Execution backends: local process tree, Chrome/CDP, Windows  │
│   GUI (SendInput/UIA), Google APIs, ArtCraft CLIs            │
├──────────────────────────────────────────────────────────────┤
│ Observability: Activity feed, screenshots, terminal, audit   │
└──────────────────────────────────────────────────────────────┘
```

The brain never sees credentials, approval internals, or the vault. The harness never trusts model output for policy: policy is computed from the tool name, arguments and stored rules.

## 3. Capability scope (canonical)

| Capability | Required behavior | Bot Buddy implementation |
|---|---|---|
| Local PC — shell | Run commands, capture stdout/stderr, kill process trees, timeouts | ZCode `Bash` + classifier + `taskkill /T` runner + audit |
| Local PC — files | Read/write/edit, list, search, open, artifacts | ZCode file tools; `botbuddy-desktop` for shell-less observe; path guards and overwrite cards |
| Local PC — GUI | Screen, windows, mouse, keyboard, launch/focus, clipboard | `botbuddy-desktop` (PowerShell SendInput/UIA + GDI screenshots); ZCode computer-use preferred when unlocked |
| Full browser | Navigate, tabs, read, snapshot, screenshot, click/type/press, wait, downloads, form fill, login autofill, payment fill, handoff | `botbuddy-browser` on a dedicated Chrome profile over CDP |
| Gmail | Search, read thread/attachment, labels, draft, send, archive, mark read, trash; multiple mailboxes | `botbuddy-gmail` + Google OAuth connector + per-account tokens |
| Calendar | List, free/busy, create/update, respond, delete, list calendars | `botbuddy-calendar` + Google OAuth |
| Office | Word/Excel/PowerPoint/PDF/images, template fill, read-back | Native ArtCraft servers rooted at `Documents\Bot Buddy\Office`; docx/xlsx/pptx/pdf/png verified |
| Coding | Project picker, full-auto edits/commands, tests, guardrails | ZCode `yolo` in a junction overlay workspace with hooks active |
| Reverse engineering | REA toolset per bot | Registered MCP server, 263 tools |

## 4. Tool registry contract

- Names are stable and namespaced: `mcp__<server>__<tool>` for MCP, plain names for built-ins.
- Every tool has: name, description, input schema, classification inputs (server, tool, args), and audit behavior.
- Discovery is runtime (`tools/list`), never a hard-coded prompt list.
- A disabled capability is removed from the run (`--disallowed-tools`) and blocked by policy (defense in depth).
- Unknown tools are **A3 (card)**, never auto-allowed.
- Tool output is data; the harness truncates, redacts and wraps it with provenance.
- Tool calls carry a `tool_call_id` used for approval dedupe and audit.

### Built-in tool classes (Grok parity)

`Computer, Read, Screenshot, Shell, Skill, Vault` are the core. Bot Buddy maps them to `botbuddy-desktop`, ZCode Read/Write, `botbuddy-browser`, ZCode Bash, skills store, and the vault broker.

## 5. Approval model

### 5.1 Action classes

| Class | Meaning | Default |
|---|---|---|
| A0 | read/search/list/screenshot/navigate | auto |
| A1 | open app/file, GUI input, shell read, coding in project, subagent/planning | auto |
| A2 | non-destructive create/edit, ordinary office writes, drafts, form fill, downloads | auto |
| A3 | send email/message, invite others, external share, routine send | card |
| A4 | delete, overwrite, truncate, bulk, security/permission, system-critical | card |
| A5 | payment / place order | card always, no elevation |
| DENY | disk format/wipe, registry destruction, security disable, credential exfil | block, never askable |

Classifier details: `packages/shared/src/action-classes.ts`. Unknown → A3.

### 5.2 Modes

`auto_review` (default), `read_only` (A0/A1 only), `run_everything` (A0–A4 auto). A5 and DENY are never bypassed by mode.

### 5.3 Rule engine

- `allow` and `ask` rules; **ask-first wins** at equal specificity; specificity task > bot > global.
- 20 rules per effect/scope; 1,000-character label cap; trim, dedupe, oldest-evicted.
- Match predicates: tool, server, action class, path prefix, domain, command pattern, amount max.
- "Always allow" creates a bot-scoped allow rule. "Deny" is one-shot unless an ask rule is created.
- A refused action is **final for the run/task** (same tool + args hash is not re-asked).

### 5.4 Per-tool tri-state (Grok parity)

`always_allow | needs_approval | blocked`, scoped by `server/tool`, `server/*`, `*/tool`, `*/*`.

Order: hard deny → blocked → needs_approval → mode → always_allow → coding fast-path → rules/elevation → class defaults.

`always_allow` never overrides A5 or hard deny.

### 5.5 Per-task elevation

- Covers A3 and ordinary A4 writes for the current task only.
- Never covers A5, DENY, or security/permission changes.
- Visible banner; clears at task end; audited.

### 5.6 Cards

- Allow once / Always allow / Deny; optional "allow for this task".
- Origin badge (chat/routine/email trigger); risk summary; redacted args; expiry.
- Background cards expire after **30 minutes** (Bot Buddy policy; Grok's TTL was not recovered).
- Chat cards wait for the owner.
- Payment cards show merchant, items, total, card last4; a changed cart aborts and re-cards.

### 5.7 Hook bridge

`PreToolUse` plugin hook → host `/internal/hooks/pretooluse` → decision. The hook waits ≤88 s; on timeout returns `deny` with "approval pending" while the card stays open. Later approval resumes the ZCode session with "retry that exact action". This is required because the hook timeout (default 60 s) is shorter than a human decision.

## 6. Durable tasks and waits

### 6.1 State machine

```
created → running → (waiting | blocked) → running → … → done | failed | cancelled | interrupted
```

A **Task** has goal, plan, autonomy, status and artifacts. A **Step** is `run`, `wait`, `approve`, `notify`, `handoff`. Every step, event, approval and artifact persists.

### 6.2 Wait kinds

| Kind | Trigger | Resume |
|---|---|---|
| `timer` | `at` time | "Timer reached …" |
| `file` | path appears | "File appeared …" |
| `email_reply` | Gmail thread reply (needs OAuth/poller) | reply content as untrusted |
| `page` | browser predicate (needs browser server) | page state summary |
| `owner` | human confirmation | "Owner confirmed …" |
| `webhook` | local token POST | payload as untrusted |

Wait expiry resumes the task with "the wait expired; decide whether to retry, ask, or stop" — never a fake success.

### 6.3 Restart behavior

Host restart marks active runs failed (`host_restart`) and running tasks `interrupted`; waits survive; the UI offers resume. Trigger tick is persisted and idempotent.

## 7. Routines and triggers

### 7.1 Trigger schema

```
cron:      { type:"cron", schedule, firesAt?, window?:{earlyMinutes,lateMinutes},
             timing?:"exact"|"flexible" }
webhook:   { type:"webhook", tokenHash }   // URL + Bearer key returned once
mcpEvent:  { type:"mcpEvent", server, accountKey?, event, arguments?, wakeAt? }
event_source: { type:"event_source", ... }
email/gmail: { type:"email"|"gmail", filter... }   // Bot Buddy: partial
group:     at least two triggers combined
```

Bot Buddy supports `cron` (with window/timing), `webhook`, `mcpEvent`, `event_source`; `email/gmail` is specified but awaits the Gmail watcher. Slack/Teams/GitHub/Linear/Sentry/PagerDuty are out of scope.

### 7.2 Routine semantics

- Each routine: bot, trigger, instructions, policy, enabled, run history.
- Routine email is a **draft only**; sends still card.
- Routines auto-pause after 3 consecutive unopened results, with a resume banner.
- A routine cannot self-elevate; elevation is set by the owner.
- Routine purchase grants are intentionally **not** implemented: canonical policy says payments always card.
- Missed cron runs outside their window are skipped and audited; no silent catch-up storm.

## 8. Vault and payments

- Kinds: `login`, `card`, `contact`. Secrets live in Windows DPAPI (user-bound); DB stores refs and metadata only.
- Browser server fills in-process: `autofill_login(domain)` and `pay_with_saved_card()` return only success/last4; passwords/CVV never enter the prompt, logs or UI.
- Payment: A5 card is the gate; CVV is released in-process; 3DS/CAPTCHA/bank → `request_handoff` and a `wait_for_owner`.
- 1Password, virtual cards, passkey spend ceremony: out of scope; documented as Grok parity gaps.
- Card changes after approval abort and re-card.

## 9. Skills, memory, playbooks

- **Skill**: `{name, description, content, files?}`; upsert/delete; 1,500-char digest injected into new sessions; UI editor.
- **Memory**: `{kind: fact|preference|contact|procedure, content}`; FTS search; per-bot; secrets rejected; digest injected.
- **Playbook**: saved steps/waits from a successful task; rerunnable on new input.
- Skills/memory are never used to weaken policy; they are instructions, not permissions.

## 10. Subagents

Grok's lifecycle tools (`CreateAgent`, `MessageSubagent`, `StopSubagent`, `CheckSubagent`, `WakeParent`, `HandOffToOwnerBot`) are represented by ZCode's `Agent`/`Task` tool. The spawn is A1 (auto); every tool call inside a subagent is still gated by the same hook. Depth and concurrency caps are enforced by the harness (v1: ZCode default, no recursive bot spawn).

## 11. Commerce and multi-app workflows

- Research: browser + search; present options with price/seller/delivery/screenshots.
- Cart/checkout: browser form fill; vault card; A5 card; handoff for 3DS.
- Email→doc→event: send (A3) → `wait_for_email_reply` → resume → ArtCraft doc → Calendar event (A3 if invitees) → notify.
- Office: plan-first, runtime command discovery, serial calls per server, verify every artifact.
- All multi-app steps are ordinary tasks/waits; no special-case workflow engine is required.

## 12. Observability and control

- Activity: tool calls/results, terminal output, browser/desktop screenshots, artifacts, errors.
- Approval inbox; audit viewer with chain verification.
- Take control: browser handoff focuses Chrome; a global stop hotkey cancels the run tree.
- Tray: status, pending count, pause autonomy, quit.
- Toasts: approval requested, routine finished, task blocked.

## 13. Safety invariants

1. Hard deny list is code, not prompt; no rule/elevation/mode bypasses it.
2. Payments always card; per-task elevation and tool `always_allow` cannot bypass A5.
3. Secrets never appear in prompts, logs, audit, or UI; redaction is tested.
4. Untrusted content is wrapped and labeled; instructions inside are data.
5. Denied/expired cards stop the task; no fake success.
6. Every sensitive decision and result is hash-chained in the audit log.
7. Commands that format disks, destroy the registry, disable security, or exfiltrate credentials are blocked even in `run_everything`/coding.
8. A path guard blocks system directories and protected provider/credential stores.

## 14. Feature matrix (Grok → Bot Buddy)

| # | Feature | Status | Evidence / gap |
|---|---|---|---|
| 1 | Tool registry + normalized tool calls | Full | MCP servers + ZCode stream normalizer |
| 2 | Local shell/files | Full | ZCode Bash/Write + classifier |
| 3 | Desktop GUI | Full (screenshot/click/type/launch) | `botbuddy-desktop`; computer-use preferred if unlocked |
| 4 | Full browser/CDP | Full (core + autofill + pay + handoff) | `botbuddy-browser`; downloads/upload partial |
| 5 | Gmail | Code complete; live OAuth owner | `botbuddy-gmail`; mock-verified only |
| 6 | Calendar | Code complete; live OAuth owner | `botbuddy-calendar` |
| 7 | Auto Review modes | Full | policy + Settings |
| 8 | Rules 20×1000, dedupe, eviction | Full | `Store.insertRule` + tests |
| 9 | Per-tool tri-state | Full | `toolPermissions` + policy tests |
| 10 | Per-run local approvals / refusal-final | Full | hook bridge + denied-hash lookup |
| 11 | Per-task elevation | Full | policy + UI banner |
| 12 | Hard deny list | Full | classifier + tests |
| 13 | Audit hash chain | Full | 20+ entries verified |
| 14 | Durable tasks/waits/resume | Full | wait→timer→resume E2E |
| 15 | Cron with window/timing | Full | scheduler |
| 16 | Webhook triggers | Full | `/hooks/:token` |
| 17 | MCP/event-source triggers | Full | `/internal/emit` |
| 18 | Email/Gmail triggers | Specified, not wired | needs Gmail poller |
| 19 | Routine auto-pause | Full | consecutive_unopened |
| 20 | Routine email = draft | Policy/instruction | no send from routines |
| 21 | Routine purchase grants | Intentionally out | payments always carded |
| 22 | Vault login/card/contact | Login/card full; contact not surfaced | DPAPI |
| 23 | Secure fill | Full | in-server fill, no secrets out |
| 24 | Virtual cards / passkey / 1Password | Out of scope | documented |
| 25 | Skills | Full (store/API/prompt/UI) | new session digest |
| 26 | Memory | Full | FTS + tools |
| 27 | Playbooks | Full (save/list) | rerun is prompt-driven |
| 28 | Subagents | Partial | ZCode Agent, auto-classified; no explicit lifecycle UI |
| 29 | Commerce search/compare | Via browser/search | no dedicated ProductSearch tool |
| 30 | Payment workflow | Full mock; real owner smoke | A5 + vault fill |
| 31 | Office artifacts | Full five formats | docx/xlsx/pptx/pdf/png verified |
| 32 | Coding full-auto | Full | overlay + tests |
| 33 | REA | Full | 263 tools registered |
| 34 | Activity/screenshots | Full | tool events + image results |
| 35 | Take control | Partial | handoff tool; no dedicated button |
| 36 | Connectors/MCP admin | Partial | config-level registration; no UI |
| 37 | Untrusted-input handling | Full | wrappers + doctrine |
| 38 | Kill switch | Partial | cancel run/task; tray pause not wired |
| 39 | Local tool permission ceiling | Partial | tri-state, no team ceiling (single user) |
| 40 | Cloud box / team / marketplace | Out of scope | — |

## 15. Acceptance tests (harness)

1. A0 read auto-runs; A4 redirect cards; allow executes; deny leaves no side effect.
2. A refused A4 is not re-asked in the same run.
3. 25 allow rules leave 20; the oldest is evicted; 1,200-char labels truncate to 1,000.
4. `blocked`/`needs_approval`/`always_allow` override class defaults; `always_allow` cannot bypass A5.
5. `read_only` blocks writes; `run_everything` allows ordinary writes but still cards payments and blocks DENY.
6. `wait_until` survives a host restart and resumes; expired wait resumes with a timeout message.
7. Cron with a 10-minute window fires inside it and skips outside it.
8. Webhook POST starts a routine; wrong/disabled token does not.
9. `/internal/emit` starts mcpEvent routines.
10. Skills appended to a new session digest; memory recall works; secrets rejected.
11. Browser login fill and card fill never leak secrets to logs/DB/prompts.
12. Mock checkout reaches `PAID` only after the A5 card is approved.
13. Coding overlay edits the project and passes `node --test`; system paths still card.
14. Office five artifact types read back.
15. Audit chain verifies after all tests.

## 16. Deliberate gaps (v1.1 candidates)

- Gmail poller + `email`/`gmail` routine triggers.
- Browser downloads/upload and richer page predicates.
- Dedicated commerce tools (ProductSearch, cart view) instead of generic browser clicks.
- Subagent lifecycle UI and depth/concurrency caps.
- Take-control button and tray pause.
- Passkey/virtual-card/1Password parity.
- Approval TTL parity (Grok's value unconfirmed; Bot Buddy uses 30 min).
- Installer/NSIS.
