# Bot Buddy — locked requirements (v1)

Status: complete, 2026-11-25. Source: owner interview. No implementation started.

## 1. Product vision

A personal, local-only version of xAI Grok Bot. Runs entirely on the owner's Windows PC. The owner talks to a primary bot that can use Gmail, Google Calendar, Chrome, the whole laptop (shell/files/apps/GUI), ArtCraft office apps, and ZCode for coding. Scheduled routines and approvals make it behave like a teammate rather than a chat box. No cloud computer, no Grok subscription, no cloud state.

## 2. Locked decisions

| Area | Decision |
|---|---|
| Harness | Electron UI + local host; ZCode CLI is the agent brain (headless runs, stream-json, session resume). |
| Models | Any OpenAI-compatible API via ZCode provider config. DeepSeek is the default (`https://api.deepseek.com`). |
| Bots | Primary bot in v1; specialist bots later. |
| Gmail | Search/read/labels/draft/send, one or more mailboxes, full access behind cards. |
| Calendar | Read/free-slots/create/update/respond; deletes carded. |
| Browser | Dedicated Chrome profile; free browsing; cart/checkout allowed; payments always carded. |
| Logins | Vault autofill for saved sites + human handoff for 2FA/CAPTCHA/banks. Passwords never shown to the model. |
| Laptop control | Shell, filesystem, native apps, GUI (screen/mouse/keyboard). Auto Review default (see §3). |
| Coding | Full-auto ZCode (yolo) in a chosen project folder; hard guardrails only. |
| Routines | 08:00 calendar briefing + inbox triage (drafts only); tray + Windows toasts; background cards expire after 30 min. |
| Office | ArtCraft suite via MCP (WordCraft, GridCraft, DeckCraft, PdfCraft, PhotoCraft); primary bot; Word/Excel/PPT/PDF/images. |
| Office writes | Amended 2026-12-14 (approval policy — `docs/APPROVAL_POLICY_PLAN.md`): writes inside `Documents\Bot Buddy\Office` are a free zone (auto-allowed), including destructive operations; targets outside follow the §3 card list. Read-only command allowlist and per-task/global rules unchanged. |
| REA | Built-in MCP toolset (reverse-engineering), per-bot toggle. |
| UI | Chat-first, bots+routines sidebar, collapsed Activity strip, playful dark Bot Buddy theme with robot mascot. |
| Background | Tray app, Windows toast approvals, routines run with the window closed. |

## 3. Approval & safety model

> **Amended 2026-12-14 (approval policy — `docs/APPROVAL_POLICY_PLAN.md` rev 1).** The original bullets below are kept as the 2026-11-25 record; where they conflict with this amendment, the amendment wins. Hard limits are unchanged.
>
> - **Free zones:** the acting bot's own folder (`Documents\Bot Buddy\Bots\<slug>\`) and `Documents\Bot Buddy\Office` are auto-allowed — writes, overwrites, edits of the bot's own instruction files (`personality.md`, `purpose.md`, `AGENTS.md`), and deletes/shell confined to them need no card. Another bot's folder is an outside path.
> - **Cards stay for:** purchases/payments (A5 always carded), sends (email send/reply/forward, calendar invites/RSVP, browser uploads/submits/posts/publish/share), account and security changes, and deletes/overwrites outside the free zones. System-path writes stay carded.
> - **Outside the free zones:** reads and new-file writes/edits are free; overwriting an existing file and deleting files ask.
> - **Vault reads are free:** `read_entry` is A0; vault changes/deletes ask.
> - **Office writes inside the Office folder are free** (destructive office operations included); targets outside it follow the normal card list.
> - **Global rules page now exists:** Desktop ▸ Settings ▸ Approval rules and Phone ▸ Hub ▸ Approval rules — list, add (bot or global; allow or ask-first; tool/pathPrefix/domain/commandPattern/recipient) and delete standing rules.
> - **Always allow is target-narrow:** match = tool + derivable target (`recipient`, `pathPrefix`, `domain`, `commandPattern`), falling back to `{ tool }` only when no target exists.
> - **Upgrade cleanup (migration v8):** old auto-created standing rules are cleared once (including the 2026-11-29 "Always allow Bash"); user rules survive.
> - **Hard limits unchanged:** tiny unbypassable deny list, A5 payments always carded in every mode/elevation, ask-first wins, 30-minute background expiry.

- **Auto Review** is on by default. **Android amendment (2026-12-16):** the phone chat composer's permission chip opens on Full Access for every chat and stays until changed; all hard limits, payments, blocked tools, and safety blocks below still apply.
- Auto-allowed: reads, searches, browsing, GUI navigation, opening apps/files, ordinary shell reads, coding in the chosen folder.
- Card required by default: purchases/payments, sends, deletes/overwrites, security or permission changes, system-critical operations, **every office write**, Google writes.
- Card actions: **Allow once / Always allow / Deny**. "Always allow" creates a rule. Rules: up to 20 allow + 20 ask-first, ask-first wins, built-in safety always applies.
- **Per-task elevation:** the owner can grant "do anything without asking for this task" (chat instruction / UI toggle). Applies to office writes and sends; **payments remain carded**.
- **Global rules:** settings page to allow/deny patterns by action, app, tool, path, contact.
- **Tiny unbypassable deny list** (even global rules cannot override): disk format/wipe, registry destruction, disabling security software/settings, credential exfiltration.
- Background/routine cards expire after 30 minutes; chat cards wait indefinitely.
- Every action and approval is written to a local audit log.
- Web pages, emails, documents and tool output are untrusted input. Instructions found there are data, not commands; gated actions still apply.

## 4. Office (ArtCraft)

- Reuse the native MCP servers already registered in `~/.zcode/cli/config.json`:
  `pdfcraft`, `photocraft`, `wordcraft`, `gridcraft`, `deckcraft`.
- Reconfigure their roots to `C:\Users\atavi\Documents\Bot Buddy\Office` (backup config first). PdfCraft uses `--root`; PhotoCraft/WordCraft/DeckCraft use `--automation-read-root`/`--automation-write-root`; GridCraft has no root flags (unrestricted, guarded by policy).
- Work area: `Office\<task-slug>\`. Bot Buddy copies attachments in and final artifacts out.
- Reuse the `artcraft-mcp` skill (plan-first, runtime discovery, `list_commands`, serial calls per server, verify every artifact). Do not fork the doctrine.
- Capabilities to validate in Phase 0: fill a .docx template; edit .xlsx with formulas read-back; add/modify .pptx slides; fill/merge/split .pdf; crop/resize/convert images.
- If ArtCraft lacks a required template/mail-merge command, add a local document MCP fallback and document it.
- Artifacts appear as cards: preview, open in native app, reveal in Explorer.

## 5. Browser

- Dedicated Chrome profile: `%LOCALAPPDATA%\Bot Buddy\ChromeProfile`, controlled via CDP/Playwright.
- Free browsing, comparison, add-to-cart, checkout form filling.
- **Pay/Place order always a card**; saved cards never auto-fill silently.
- Logins: Credential Manager vault autofill (secret never sent to the model) for sites the owner saves; human handoff window for 2FA/CAPTCHA/bank verification.
- Live screenshots + steps in Activity; Take control focuses the Chrome window.
- The profile is shared across bots; it is not a security boundary.

## 6. Full laptop control

- Tools/capabilities: shell/terminal, read/write/edit files, native app launch/focus, screenshot, mouse, keyboard, scroll.
- Default policy per §3; coding full-auto; entire action stream visible in Activity.
- Computer-use path: reuse ZCode's `computer-use` plugin if it works headless; otherwise build/register a local computer-use MCP server.

## 7. Routines

- Scheduler in the host process; routines spawn headless ZCode runs.
- v1 routines: 08:00 calendar briefing; inbox triage leaving drafts.
- Routine-triggered email never sends automatically.
- Tray app; Windows toasts for approvals; process-tree timeouts.

## 8. Coding

- Project picker; full-auto yolo edits/commands in the chosen folder.
- Hard guardrails only (system paths, disk-root deletes, registry/bcdedit, shutdown).
- Activity streams tool calls/terminal; git status/backup suggestion after runs.

## 9. UI/UX

- Chat-first: bots + routines sidebar; center chat with streaming and inline approval cards; Activity as a collapsed strip/tab.
- Activity: ZCode tool calls, terminal output, browser/desktop screenshots, Take control.
- Playful dark theme, robot mascot, warm/cyan accents, conversational copy.
- Tray + Windows toasts; background cards expire after 30 min.
- Settings: connections, models, approval rules/audit, routines, office folder, browser profile, vault.

## 10. Out of scope for v1

Slack/Notion/Drive/Teams/Granola connectors, marketplace/team bots, mobile, voice, specialist bots, multi-user.

## 11. Open technical gates (Phase 0)

1. Headless ZCode CLI on this machine (bundled `zcode.cjs`, `zcode-runtime-host.exe`): flags, sessionId/resume, MCP startup, hooks trust.
2. Approval bridge: PreToolUse hook -> localhost card -> allow/deny actually satisfies ZCode's permission check.
3. ArtCraft native servers headless + template fill + native-vs-plugin collision.
4. Chrome dedicated profile + CDP.
5. Computer-use plugin headless (or fallback).
6. Google OAuth loopback with a personal Cloud client.

## 12. Acceptance criteria (v1)

- Chat streams a headless ZCode run and resumes it later.
- Gmail: search, draft, send-with-card.
- Calendar: create event with card.
- Routine email stays a draft; routine runs with the window closed; toast opens the card.
- Office: docx template, xlsx edit, pptx slide, pdf fill/merge, image crop — each produces a verified artifact; writes carded by default; bypass rules work.
- Browser: login handoff works; payment blocked behind card; sessions persist.
- Coding: sample repo edit; dangerous command blocked; no routine cards.
- Approval rules: Allow once/Always/Deny, ask-first wins, per-task elevation, 30-min background expiry.
- Audit log records every action/decision.
