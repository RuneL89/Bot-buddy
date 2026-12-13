<p align="center"><img src="docs/images/bot-buddy-avatar.png" width="128" alt="The Bot Buddy robot avatar"></p>

# Bot Buddy

A personal assistant in your pocket, running on your own Windows PC. It browses, shops, files, emails, and automates your digital chores, and it always asks before it touches anything sensitive.

## What you end up with

- A chat app on your phone that drives a real agent on your PC: it opens a browser, checks your mail and calendar, reads and writes files, builds Office documents, and runs commands.
- Approval cards for anything sensitive. Purchases, sends, deletes, and logins wait for your decision, and you can make that decision from anywhere.
- An encrypted vault that fills itself. The first time a task needs a password you never saved, Buddy asks on your phone, stores it encrypted on your PC, and carries on.
- Replies that keep the point. Work chatter folds away when a run ends; the reply keeps the table, the notes, and the question Buddy ended with.
- Your data on your hardware. Files, credentials, and history stay on the PC. The only traffic out goes to the model provider that does the reasoning and to the websites you send Buddy to.

## Getting started

Requirements: Windows 10 or 11, Node 24, ZCode 4.0 installed, and Chrome. Tailscale (free) goes on your phone. ArtCraft apps and the REA package are optional extras.

```bat
pnpm install --ignore-scripts
node scripts/setup.mjs
launch-bot-buddy.cmd
```

`setup.mjs` registers the Bot Buddy tools with ZCode and installs the local approval plugin. It backs up your ZCode config first. `launch-bot-buddy.cmd` cleans up stale helper processes and opens the desktop app; the background service starts by itself.

For the phone: install Tailscale on both machines if you do not have it yet, open the desktop app, go to Settings, then Paired phones, and scan the QR code. The phone app installs and updates itself from Bot Buddy afterwards (Hub, then Laptop, then Check for update).

When it works, you get the desktop chat with a small robot mascot, and your phone shows Connected.

## Using Buddy from your pocket

![Diagram of a request flowing from the phone to the PC, through tools and an approval gate, and back to the phone as an answer](docs/images/pocket-overview.png)

*Read it top to bottom: your request starts on the phone, Buddy works through tools on the PC, sensitive steps stop at an approval card on your phone, and the answer returns to the same chat.*

**Ask, and it acts.** Type what you want in plain language. Buddy opens the browser, searches the shop, reads your inbox, moves files, builds the spreadsheet, whatever the task needs. You watch the progress in the chat.

**Approve from your pocket.** When a step is sensitive (a purchase, a send, a delete, a login), the run pauses and an approval card appears, on the desktop if you are there, on the phone if you are not. One tap allows it once, always, or never. Everything Buddy did is written to an audit log you can read.

**It asks first.** Deny a card and nothing happens; Buddy adjusts and tells you what it will do instead. Purchases are always carded. A hard deny list (disk wipes, registry destruction, disabling security, credential theft) is never approved by anyone.

**Your vault fills itself.** The first time a task needs credentials you never saved, a card appears asking for them. What you type is stored encrypted on your PC, and the task carries on. After that, Buddy signs in by itself.

## The vault, filled two ways

![Flowchart of the mid-task fill: a task needs a login, the vault is checked, a capture card appears on request, and the outcome is save, decline, or wait](docs/images/vault-fill-flow.png)

*Read it top to bottom: each branch is one way a missing credential resolves, and the wait branch spells out who waits how long.*

**Filled by you.** The vault manager lives in desktop Settings and in Hub ▸ Vault on the phone. It holds six categories: logins, credit cards, addresses, personal info, secure notes, and IDs. Search, add, edit, delete; reveal a password with a confirm on the desktop or a press-and-hold on the phone. Editing a card always asks for the number again; masked screens never keep it.

**Filled by Buddy.** Mid-task, when a site needs credentials you never saved, a capture card asks instead of failing. What you type is stored encrypted on this PC and the task continues. The same flow catches missing addresses and form details. Background and routine tasks keep their capture cards open for 30 minutes; anything you start yourself waits as long as it takes.

**Used, never shown.** Buddy signs in and fills checkouts straight from the vault without printing a secret; saved-card checkouts re-read the total before submitting and refuse a mismatch. Reveals, edits, and deletes are written to the audit log. Purchases still require their own approval card.

## A chat that reads like an answer

When a run finishes, the work narration folds behind a small "Earlier updates" line, and the reply keeps the part you asked for: the table, the notes, and the question Buddy ended with. Tables render as stacked cards instead of sideways scrolling. A "Thought process" chip opens the raw reasoning behind an answer. If a run ends by asking you something, the question stays up front.

## How it works

A small service on your PC owns the brain, the rules, and the keys. Your phone and the desktop app are thin clients that talk to it over your network.

![Sequence diagram of the capture flow: the phone orders, Buddy on the PC reaches a login page, asks the phone for credentials, saves them encrypted, and finishes the order](docs/images/vault-capture.png)

*Read it left to right: each arrow is one step in a real shopping task, from your order to the signed-in checkout.*

- The brain is the ZCode CLI, spawned per task with your files as its workspace. It plans, calls tools, and writes the answer.
- The service classifies every tool call before it runs. Ordinary steps run; sensitive steps become approval cards; a short deny list (disk wipes, disabling security, credential theft) is refused outright.
- Sensitive steps pause the run. Nothing is faked while you decide; the task simply waits, and resumes where it stopped.
- After a run, one small model call labels each message as answer or progress narration. That label drives the fold you saw above. The label call sends the run's text to your model provider and is cached on the PC, once per run.
- The phone is a paired client over Tailscale with its own revocable token. It sees the same policy engine, the same audit log, and the same vault as the desktop.

## Honest limitations

- **Google needs you once.** Reading your Gmail and calendar requires your own Google OAuth client. The flow works; the consent clicks are yours. The guide walks you through it in about ten minutes.
- **Real purchases are yours.** The checkout path is tested against a mock shop. A real purchase runs the same code, supervised by you.
- **Shell commands ride a standing rule.** The owner's "always allow shell commands" setting is still on, so shell commands run without a card. Everything else waits.
- **The desktop chat is the plain one.** The readable-chat work (card tables, final-answer collapse, the thinking bubble) shipped on the phone first.
- **The fold needs the model provider.** If the provider is unreachable, classification is skipped and the chat simply shows every message. Nothing is hidden on failure.

## Technical appendix

Stack: TypeScript host (Fastify, node:sqlite) on Node 24; Electron + React desktop shell; Kotlin + Compose phone app on minSdk 34; Playwright-driven Chrome for the browser tool; any model provider configured in ZCode for the reasoning and the classification call.

```
apps/desktop   Electron main + preload + React renderer
apps/host      host service: policy, approvals, DB, runner, tailnet, vault, classifier
apps/mobile    Android client: chat, approvals, tasks, vault, skills, hub
packages/shared  shared types, action classifier, redaction
servers/       MCP tool servers: browser, tasks, memory, gmail, calendar, desktop, vault
plugins/       the local ZCode plugin with the PreToolUse approval hook
scripts/       setup.mjs and the end-to-end drivers
docs/          requirements, plans, status, owner guide, this README's diagrams
```

The repo carries a DOX hierarchy: a root `AGENTS.md` charter plus per-folder `AGENTS.md` contracts. Read the chain before editing; the nearest doc wins on local details.

## Where things live

- Data: `%LOCALAPPDATA%\Bot Buddy` (database, logs, audit chain, Chrome profile, encrypted secrets).
- Files Buddy works with: `Documents\Bot Buddy` (workspaces, Office output, artifacts, staged phone updates).
- Diagram sources: `docs/diagrams/*.mmd`, rendered to `docs/images/*.png`.
- Tests: `pnpm --filter @botbuddy/host test` for the host, `./gradlew testReleaseUnitTest` from `apps/mobile` for the phone.
- More reading: `docs/STATUS.md` (what is verified), `docs/OWNER_GUIDE.md` (the steps only you can do), `docs/IMPLEMENTATION_PLAN.md` (architecture).
