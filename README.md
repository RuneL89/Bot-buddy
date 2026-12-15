<p align="center"><img src="docs/images/bot-buddy-avatar.png" width="128" alt="The Bot Buddy robot avatar"></p>

# Bot Buddy

A personal assistant in your pocket, running on your own Windows PC. It browses, shops, files, emails, and automates your digital chores, and it always asks before it touches anything sensitive. Buddy is the all-purpose default; you can add specialist bots, each with its own folder, personality, and mascot, for the jobs you come back to.

**Bot Buddy runs on ZCode only.** Its agent brain is the ZCode CLI, so ZCode 4.0 must be installed on the PC, and its model providers, tools, and approval hook all come from your ZCode setup. There is no other agent backend.

## What you end up with

- A chat app on your phone that drives a real agent on your PC: it opens a browser, checks your mail and calendar, reads and writes files, builds Office documents, and runs commands.
- A team of bots. Buddy sits at the top of the Bots page as your all-purpose teammate. Specialists you create sit below it, each with its own personality, purpose, folder, model, and drawn mascot.
- Approval cards for anything with real-world consequences. Purchases, sends, account changes, and deletes outside the bot's own folders wait for your decision, and you can make that decision from anywhere.
- An encrypted vault that fills itself. The first time a task needs a password you never saved, Buddy asks on your phone, stores it encrypted on your PC, and carries on.
- Replies that keep the point. Work chatter folds away when a run ends; the reply keeps the table, the notes, and the question Buddy ended with.
- Your data on your hardware. Files, credentials, and history stay on the PC. The only traffic out goes to the model provider that does the reasoning and to the websites you send Buddy to.

## Getting started

Requirements: Windows 10 or 11, Node 24, ZCode 4.0 (required: Bot Buddy's agent brain is the ZCode CLI, and it uses the model providers configured in ZCode), and Chrome. Tailscale (free) goes on your phone. ArtCraft apps and the REA package are optional extras.

```bat
pnpm install --ignore-scripts
node scripts/setup.mjs
launch-bot-buddy.cmd
```

`setup.mjs` registers the Bot Buddy tools with ZCode and installs the local approval plugin. It backs up your ZCode config first. `launch-bot-buddy.cmd` cleans up stale helper processes and opens the desktop app; the background service starts by itself.

For the phone: install Tailscale on both machines if you do not have it yet, open the desktop app, go to Settings, then Paired phones, and scan the QR code. The phone app installs and updates itself from Bot Buddy afterwards (Hub, then Laptop, then Check for update).

When it works, the desktop opens on the Bots page with Buddy's card at the top, and your phone shows Connected with four tabs at the bottom: Bots, Chat, Tasks, and Hub.

## Using Buddy from your pocket

![Diagram of a request flowing from the phone to the PC, through tools and an approval gate, and back to the phone as an answer](docs/images/pocket-overview.png)

*Read it top to bottom: your request starts on the phone, Buddy works through tools on the PC, sensitive steps stop at an approval card on your phone, and the answer returns to the same chat.*

**Ask, and it acts.** Type what you want in plain language. Buddy opens the browser, searches the shop, reads your inbox, moves files, builds the spreadsheet, whatever the task needs. You watch the progress in the chat.

**Approve from your pocket.** When a step has real-world consequences (a purchase, a send, an account or security change, a delete outside the bot's own folders), the run pauses and an approval card appears, on the desktop if you are there, on the phone if you are not. One tap allows it once, always, or never. Everything Buddy did is written to an audit log you can read.

**It asks first.** Deny a card and nothing happens; Buddy adjusts and tells you what it will do instead. Purchases are always carded. Each bot works freely inside its own folder (`Documents\Bot Buddy\Bots\<slug>\`) and the shared `Office` folder: writes, edits, and deletes there need no card. Everything else follows the short card list (purchases, sends, account and security changes, deletes or overwrites outside those folders). The Approval rules screen on both apps (desktop Settings, then Approval rules; phone Hub, then Approval rules) lists the standing rules, lets you add one, and deletes one with a confirm; Always allow on a card creates a rule just for that tool and target. A hard deny list (disk wipes, registry destruction, disabling security, credential theft) is never approved by anyone.

**Your vault fills itself.** The first time a task needs credentials you never saved, a card appears asking for them. What you type is stored encrypted on your PC, and the task carries on. After that, Buddy signs in by itself.

## The vault, filled two ways

![Flowchart of the mid-task fill: a task needs a login, the vault is checked, a capture card appears on request, and the outcome is save, decline, or wait](docs/images/vault-fill-flow.png)

*Read it top to bottom: each branch is one way a missing credential resolves, and the wait branch spells out who waits how long.*

**Filled by you.** The vault manager lives in desktop Settings and in Hub ▸ Vault on the phone. It holds six categories: logins, credit cards, addresses, personal info, secure notes, and IDs. Search, add, edit, delete; reveal a password with a confirm on the desktop or a press-and-hold on the phone. Editing a card always asks for the number again; masked screens never keep it.

**Filled by Buddy.** Mid-task, when a site needs credentials you never saved, a capture card asks instead of failing. What you type is stored encrypted on this PC and the task continues. The same flow catches missing addresses and form details. Background and routine tasks keep their capture cards open for 30 minutes; anything you start yourself waits as long as it takes.

**Used, never shown.** Buddy signs in and fills checkouts straight from the vault without printing a secret; saved-card checkouts re-read the total before submitting and refuse a mismatch. Reveals, edits, and deletes are written to the audit log. Purchases still require their own approval card.

## Inside the vault

How the secrets are kept, and what Buddy can and cannot see during a run.

**Encrypted with Windows DPAPI.** Passwords, card numbers (with expiry and CVV), secure note text, and ID numbers are encrypted with Windows DPAPI — bound to your Windows user account — and stored as `.dpapi` files in `%LOCALAPPDATA%\Bot Buddy\secrets`. The local database holds only the non-secret fields the lists need: site, username hint, card brand, last four digits, expiry and holder, labels, personal-info fields, and ID metadata. Addresses are ordinary database records, not encrypted secrets. There is no master password and no cloud sync. Passwords and card numbers never reach a tool result, a chat message, a log line, or the model provider; the only way to see one is to reveal it on your own desktop or paired phone.

**Reveals are explicit and logged.** A value appears on your screen only through the Reveal action — behind a confirm dialog on the desktop or a press-and-hold on the phone — and re-masks itself after 30 seconds. Every save, reveal, edit, and delete is written to the audit log with a masked summary ("card ••4242", "login for amazon.com") and who did it (the desktop owner or the paired phone); the secret itself never enters the log.

**What Buddy sees during a run.**

- **Passwords are never returned.** `autofill_login` looks up the saved site (dot-boundary matching, so a saved `amazon.com` matches `amazon.com` and `www.amazon.com` but not `evil-amazon.com`), fills the username and password from the local browser helper, and tells the agent only that the form was filled. Each release is audited.
- **Card numbers are never returned.** `pay_with_saved_card` is always an approval card. After you approve, the host issues a one-time, run-bound, 120-second payment grant; the browser helper checks the visible total before filling, re-checks before submitting, and hands off to you for 3-D Secure or CAPTCHA. The tool result carries only the last four digits, merchant, amount, and fill status.
- **Secure notes and ID numbers are readable into the conversation.** `read_entry` returns a note's text or an ID's number in the tool result, so it enters that run's conversation. Login and card entries are refused by this tool. By default, reading a note or ID needs no approval card.
- **Addresses are visible.** Saved addresses are included in the agent's prompt when a new chat starts, and the agent can list them with `list_owner_addresses`; `autofill_address` fills forms without returning values.
- **Personal info is stored in the clear.** Its fields live in the database and show in the vault screens; no agent tool returns them.
- **Capture answers are never shown.** Values typed into a capture card exist only in the submit request: they are saved into the vault and the task resumes without them — nothing is echoed to the agent, chat, event streams, audit entries, or the resume message. The agent is told to continue with its fill-only tools.
- **Screenshots hide filled fields.** For ten minutes after a login or card fill, screenshots of that page black out password and card input fields.

**The boundary is policy, not a sandbox.** Buddy runs as your Windows user and has a shell; the separation comes from the host routes and tool design, plus the hard deny list that refuses commands touching the `.dpapi` files or credential stores. The agent never receives a password or card secret from a tool.

## A chat that reads like an answer

When a run finishes, the work narration folds behind a small "Earlier updates" line, and the reply keeps the part you asked for: the table, the notes, and the question Buddy ended with. Tables render as stacked cards instead of sideways scrolling. A "Thought process" chip opens the raw reasoning behind an answer. If a run ends by asking you something, the question stays up front.

## A team of bots

Buddy is not the only bot any more. The front page of both apps is the Bots page: Buddy sits in a larger card at the top, and your specialists sit below, sorted by their latest conversation, with a search box above them. Each card shows the bot's mascot, a live status (working, needs you, or quiet), and its last chat: the title, the message count, and how long ago it was active. Tap a card to pick up that bot's latest conversation, or tap New chat to start a fresh one. On the phone, the bottom bar reads Bots, Chat, Tasks, and Hub, and opens on Bots.

### Making a new bot

![Flowchart of the New bot wizard: a pitch and model choice lead to optional clarifying questions, an AI-drafted personality and purpose, a PhotoCraft-drawn mascot, and a new bot with its own folder](docs/images/bot-setup.png)

*Read it top to bottom: you describe the bot and pick a model, the AI drafts its files, PhotoCraft draws a mascot you can keep, tweak, or skip, and the bot joins your Bots page.*

Tap New bot and say what the bot is for in your own words, then pick a model (every bot uses the model you pick). The wizard may ask two to four short clarifying questions; answer them or skip them. Next it drafts a name, a tagline, `personality.md`, `purpose.md`, and suggested tool permissions, all of which you can edit before going on.

Then ArtCraft PhotoCraft draws a custom mascot over the base Buddy robot, adding props that fit the job (a camera and sunglasses for a travel helper, a whistle and sweatband for a coach). Approve it, ask for tweaks, regenerate it, or skip and keep Buddy's look; a skipped mascot can be drawn later from the bot's settings screen. Create the bot and it appears on the Bots page with its own folder, ready to chat.

The wizard talks to your model provider. Your pitch, any clarifying answers, the chosen name, and the drafted or edited personality and purpose text go to the model provider configured in ZCode, since that is what writes the drafts. Provider keys stay on the laptop. The mascot is drawn locally by the ArtCraft PhotoCraft app.

### Each bot has its own folder

![Diagram of a specialist bot's folder: personality.md, purpose.md, AGENTS.md, files/, outputs/ and avatar.png, with arrows for loading the docs on a message, picking up edits, and total deletion](docs/images/bot-folder.png)

*Read it top to bottom: the host loads the two Markdown files from disk whenever you message the bot, edits made anywhere reach the next message, and deleting the bot removes the whole folder.*

Every specialist lives in `Documents\Bot Buddy\Bots\<its slug>\` with `personality.md`, `purpose.md`, `AGENTS.md`, `files/`, `outputs/`, and `avatar.png`. (The desktop wizard can point a bot at another folder; the phone always uses that spot.) The bot's settings screen edits `personality.md` and `purpose.md`, or open the folder and use Notepad or VS Code. The files are the source of truth: a save on disk shows up in the app immediately, and the bot's next message picks it up. In an ongoing chat the change arrives as a short "Updated bot instructions" note instead of a restart. Buddy itself keeps its built-in defaults; the app refuses to edit .md files on Buddy.

Drop reference documents into `files/` from the settings screen or in Explorer, and the bot reads them first. Deliverables go to `outputs/`, so you can find or download them from either device.

**One bot per job.** Routines have a bot picker when you create or edit them, and starting a coding run lets you pick which bot does it. Approvals, Tasks, Activity, and notifications carry the bot's name and mascot. Chat history and memory are private to each bot; the approval rules and the vault are shared, and every bot has the same access to the laptop that Buddy has. Each bot's own folder is a free zone for it; another bot's folder is not. Bots do not hand work to each other; each works for you directly.

**Deleting is permanent.** Delete bot cancels anything that bot is running and removes its whole world: every chat and message, its tasks, runs, and routine history, its routines, its memory, and its PC folder with `files/`, `outputs/`, and its mascot. There is no undo and no recycle bin. Buddy itself cannot be deleted.

## How it works

A small service on your PC owns the brain, the rules, and the keys. Your phone and the desktop app are thin clients that talk to it over your network.

![Sequence diagram of the capture flow: the phone orders, Buddy on the PC reaches a login page, asks the phone for credentials, saves them encrypted, and finishes the order](docs/images/vault-capture.png)

*Read it left to right: each arrow is one step in a real shopping task, from your order to the signed-in checkout.*

- The brain is the ZCode CLI, spawned per task with your files as its workspace. It is the only agent backend: the model providers, the MCP tools, and the approval hook all live in your ZCode configuration. It plans, calls tools, and writes the answer.
- The service classifies every tool call before it runs. Ordinary steps run; sensitive steps become approval cards; a short deny list (disk wipes, disabling security, credential theft) is refused outright.
- Sensitive steps pause the run. Nothing is faked while you decide; the task simply waits, and resumes where it stopped.
- Each bot is its own folder and prompt. On a new task the host reads `personality.md` and `purpose.md` from that bot's folder and puts them in the prompt; on a resumed chat it compares a hash and sends an updated-instructions note only when the files changed. A bot's runs start in its own folder.
- Only one run works at a time across all bots, so Chrome, the ArtCraft apps, and the desktop never fight over the same window. A message to another bot waits in line; interrupting cancels the current run and starts the new one.
- After a run, one small model call labels each message as answer or progress narration. That label drives the fold you saw above. The label call sends the run's text to your model provider and is cached on the PC, once per run. The setup wizard uses the same provider connection for its questions and drafts.
- The mascot step runs its own small ZCode turn over a base Buddy image, with the other tools switched off, so PhotoCraft is the only thing that changes the picture. The result is saved as the bot's `avatar.png`.
- The phone is a paired client over Tailscale with its own revocable token. It sees the same policy engine, the same audit log, and the same vault as the desktop.

## Honest limitations

- **Google needs you once.** Reading your Gmail and calendar requires your own Google OAuth client. The flow works; the consent clicks are yours. The guide walks you through it in about ten minutes.
- **Real purchases are yours.** The checkout path is tested against a mock shop. A real purchase runs the same code, supervised by you.
- **The desktop chat is the plain one.** The readable-chat work (card tables, final-answer collapse, the thinking bubble) shipped on the phone first.
- **The fold needs the model provider.** If the provider is unreachable, classification is skipped and the chat simply shows every message. Nothing is hidden on failure.
- **One bot works at a time.** If you message a second bot while one is busy, its message waits for its turn. Interrupt the running one to jump ahead.
- **The wizard needs your model provider too.** Your pitch, answers, and the drafted personality and purpose text go to the model provider configured in ZCode to write the drafts. With no reachable provider the wizard cannot draft.
- **Custom mascots need ArtCraft PhotoCraft.** If PhotoCraft is not installed or times out, skip the mascot and the bot keeps Buddy's look; you can regenerate it later.
- **Deleting a specialist is final.** Chats, memory, files, outputs, and the mascot go with it. There is no undo and no recycle bin.

## Technical appendix

Stack: TypeScript host (Fastify, node:sqlite) on Node 24; Electron + React desktop shell; Kotlin + Compose phone app on minSdk 34; Playwright-driven Chrome for the browser tool; any model provider configured in ZCode for the reasoning, the classification call, and the setup wizard.

```
apps/desktop   Electron main + preload + React renderer
apps/host      host service: policy, approvals, DB, runner, tailnet, vault, classifier, bot wizard, mascot pipeline
apps/mobile    Android client: Bots, chat, approvals, tasks, vault, skills, hub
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
- Specialist bots: `Documents\Bot Buddy\Bots\<slug>` (each with `personality.md`, `purpose.md`, `AGENTS.md`, `files/`, `outputs/`, and its `avatar.png`).
- Diagram sources: `docs/diagrams/*.mmd`, rendered to `docs/images/*.png`.
- Tests: `pnpm --filter @botbuddy/host test` for the host, `./gradlew testReleaseUnitTest` from `apps/mobile` for the phone.
- More reading: `docs/STATUS.md` (what is verified), `docs/OWNER_GUIDE.md` (the steps only you can do), `docs/IMPLEMENTATION_PLAN.md` (architecture), `docs/MULTI_BOT_PLAN.md` (the specialist bots contract).
