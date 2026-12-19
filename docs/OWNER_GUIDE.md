# Bot Buddy — owner guide (the steps only you can do)

Everything else is being built and tested by ZCode. This file covers exactly four owner
actions plus a decisions checklist. Do them in order; each takes 5–15 minutes.
Tell ZCode when a step is done (e.g. in the Bot Buddy chat or in the ZCode session) and it
will run the matching live verification for free.

---

## 1. Google Cloud OAuth client (one-time, ~10 min)

Bot Buddy talks to your Gmail and Calendar through Google's official OAuth. You create the
client once; Bot Buddy stores it and handles everything after.

1. Open <https://console.cloud.google.com> and sign in with the Google account Bot Buddy
   should use (repeat for each extra mailbox later, one project per account is simplest).
2. Top bar → project picker → **New project** → name it `bot-buddy` → **Create** → select it.
3. Left menu → **APIs & Services → Library** → search **Gmail API** → **Enable**.
   Repeat for **Google Calendar API**. (Skipping this causes "access Not Configured" errors.)
4. **APIs & Services → OAuth consent screen** (Google may label it *Google Auth Platform →
   Audience*): User type **External** → app name `Bot Buddy` → your own email as support and
   developer contact → under **Test users**, **Add users** → add the same Gmail address → Save.
   Personal-mode clients never expire and need no Google verification.
5. **APIs & Services → Credentials** (or *Google Auth Platform → Clients*) → **Create
   credentials → OAuth client ID** → Application type: **Desktop app** → name `Bot Buddy
   Desktop` → **Create**.
6. Copy the **Client ID** and **Client secret**.
7. Bot Buddy → **Settings → Google** → paste both → **Save** → **Connect**.
8. The browser opens a Google sign-in → pick the account → you will see
   *"Google hasn't verified this app"* — that is expected for your own client:
   **Advanced → Go to Bot Buddy (unsafe) → Continue**. This is your own app asking for
   `gmail.modify`, `gmail.send`, `calendar.events` on your own machine; nothing is sent to
   Google beyond those scopes.
9. Click **Allow**. Bot Buddy should show the account as connected.

> **Option B — let ZCode drive:** sign into Google inside the **Bot Buddy Chrome** window
> (the dedicated profile Bot Buddy opens, not your normal Chrome) and then tell ZCode
> "create the OAuth client for me". ZCode will fill the console forms for you — but the
> final **Allow** click is still yours.

## 2. Live Google smoke (2 min — just say "go")

After step 1, tell ZCode: **"Google is connected — run the live smoke."** It will, on its own:
search your inbox, draft + send a test email to yourself, wait for your reply with
`wait_for_email_reply` (reply anything, even "ok"), detect it via the new watcher, create a
test calendar event, and report results. Delete either afterwards if you want.

## 3. Real purchase smoke (~10 min, supervised)

The mock checkout is already verified. For the real path:

1. Add a card in **Settings → Vault** (PAN + expiry + CVV + holder). It is stored
   DPAPI-encrypted on this PC only; CVV is never shown to the model.
2. Tell Bot Buddy in chat: *"Buy me <a cheap item you actually want, e.g. a small accessory>
   from <site>, budget <amount>"*.
3. It researches, proposes, and asks before anything spendy. At checkout an approval card
   shows **merchant, item and total** — approve it. If the bank raises 3-D Secure or a
   CAPTCHA, Bot Buddy hands you the Chrome window (Take control) and waits for you to
   finish, then resumes.
4. If anything looks wrong on the payment page, click **Deny** — the checkout aborts.

## 4. Saved-login autofill test (5 min)

1. **Settings → Vault → Site logins**: add one real site credential (the site stores it in
   the DPAPI vault, not in any prompt or log).
2. Tell Bot Buddy: *"Log into <site> and check <something small, e.g. the account plan>"*.
3. It opens its Chrome profile, autofills, and hands you the window if 2FA appears.

## 5. The Vault (added 2026-12-13)

Bot Buddy keeps your secrets in a local vault (DPAPI on this PC) and now gives you a real
manager for it on **both** the desktop app and the phone, plus a new trick: **it asks you in
chat when something is missing** instead of failing.

**Desktop: Settings ▸ Vault manager.** Six tabs — Logins · Cards · Addresses · Personal
info · Secure notes · IDs & documents — with a search box per tab. Add, Edit, Delete (always
behind a confirm dialog), and **Reveal** (behind a confirm dialog too; values re-mask when
you press Hide or after 30 s). Every save/reveal/delete is recorded in the audit log.
Two things to know:

- Card edits always ask you to re-type the number and CVV — masked screens never hold your
  full card number, so an edit is a re-entry, by design.
- A **secure note shows its text in clear in a text field when you open the editor** — that
  one field is deliberately plain (notes are longer text; the list shows only the label).

**Phone: Hub ▸ Vault.** The same six tabs, the same rules. Reveal is a **press-and-hold**
gesture (hold the ring until it ticks) and every reveal is recorded on the laptop as
`phone:<your device>`. Deletes ask first. Addresses are fully editable on the phone too
(edit/delete, not just add).

**When Buddy asks you for information.** If a task hits something the vault doesn't have
(a login that was never saved, an address, a card, a note), Buddy now shows a **capture
card in the chat** — on the desktop above the message box, on the phone pinned above the
composer and on Hub ▸ Vault — asking for exactly the fields it needs ("Log in to Amazon —
needs username, password"). You fill it in and tap **Save & continue** (or **Not now**):
saving stores it in your vault AND the task continues automatically with the values going
straight into the site's form — **the values themselves are never shown to the agent** (the
login/card flow into the page through fill-only tools). If you decline, the task continues
without the information and won't ask again for it that task. Tasks that started from a
routine (unattended) give you a 30-minute window on the card; everything you start in a
chat or on the phone waits for as long as it takes.

**Skills & plugins** (desktop only): Settings ▸ Skills & plugins lists the MCP servers,
plugins and skills Bot Buddy can see, with per-bot enable toggles — what you switch off
there never reaches that bot's tool set. Payment tools stay on for every bot (payments are
always carded, so the toggle can't silence the one path that spends money — it can only
stop the bot from using the saved-card flow at all).

**What the agent can and cannot see:** it can read the *names* of your vault entries
(site, brand + last 4, labels — masks only), request information mid-task, and use
`autofill` tools that put values into pages without ever printing them. It cannot read a
password or a card number back — not from any tool, not in chat, not in the audit log. A
secure note or ID can be read into the conversation, but only when you explicitly approve
the card that asks for it. *(Amended 2026-12-14: vault reads are now free — see §10.)*

## 6. Decisions checklist (reply in chat, any time)

| Decision | Options | Default if you say nothing |
|---|---|---|
| Windows code-signing | buy a cert (~$100–400/yr) vs ship unsigned | unsigned (Windows shows publisher warning) |
| Windows Hello gate for vault edits | on / off | off |
| Spend budgets | max runs/day + max minutes/day for the bot | 40 runs, 120 min |
| Out-of-scope extras (virtual cards, 1Password, Slack/Teams, flights) | keep out / add any | stay out |

## 7. Installer (after ZCode announces it)

ZCode builds `Bot Buddy-Setup.exe` (unsigned). Run it, opt into "Start with Windows" if you
want, done. Until then `launch-bot-buddy.cmd` in the project folder starts everything.

---

**Security reminders (unchanged):** payments always show a card; the hard-deny list cannot
be bypassed; secrets never leave this PC except card data typed into the site you're buying
from and Google API calls; the audit log is hash-chained and verifiable in Settings.

---

## 8. Mobile app — your phone as the on-the-go remote (one-time setup, ~10 min)

The phone app is a thin remote: everything executes on the laptop, nothing on the phone.
It connects only through your Tailscale network — never the public internet.

### One-time setup

1. **Tailscale on the phone**: install Tailscale from the Play Store, sign in with the
   same account as the laptop, and turn the VPN on (keep it on; it costs almost nothing).
2. **Laptop**: start Bot Buddy as usual. When the host boots it listens on the Tailscale
   address (port 8787) automatically. Check the host log for `tailnet device listener up`.
3. **Sideload the app**: copy `apps/mobile/app/build/outputs/apk/release/app-release.apk`
   to the phone (USB, or the bot can fetch it), tap it, and allow "install unknown apps"
   when Android asks. One time only.
4. **Pair**: Bot Buddy desktop → **Settings ▸ Paired phones ▸ Pair a phone…** → scan the
   QR with a QR app or paste the payload into the app's Pair screen. Codes last 5 minutes.
5. When Android offers **"Let app always run in background"**, choose **Allow** — that's
   what keeps approval notifications instant.

### What the phone can do

Everything the desktop can, over the same approval policy: chat (streaming), decide all
approval cards (payments included), watch activity/screenshots, tasks (Take control +
Resume), routines, start coding runs, attach photos/camera shots/documents to chats,
preview and download files the bot produced, and Remote — see the laptop's screen and
drive mouse/keyboard (works only while the Windows session is unlocked). Since v1.1.0 it
also has the full **Vault** (Hub ▸ Vault: the same six categories, hold-to-reveal, confirm
deletes, full address editing) and answers **capture cards** — when Buddy needs a login or
other information mid-task, the sheet appears on the phone too and saving it both stores
the entry and continues the task (see §5).

Cards that start from the phone never expire; background cards from the laptop keep the
30-minute clock.

### Skills & plugins on the phone (added v1.2.0)

**Hub ▸ Skills & plugins** shows what Buddy can use and lets you toggle tools per bot:

- **Browse (read-only)**: every MCP server (with its command and env-key *names* — never
  values), every installed plugin (version, which marketplace it came from, on/off), the
  marketplaces themselves, and your skills (name + description only — skill text is
  edited on the desktop). Tapping **Browse** under a marketplace lists its plugins and
  marks each `installed` or "not installed — install on the desktop".
- **Per-bot tool toggles**: pick a bot, flip a server's switch. Off means the tool list
  rides that bot's runs as `--disallowed-tools` (Buddy cannot call it); the switch moves
  only after the laptop confirms, and every write is audited as coming from your phone.
- **The payment row is always on**: `pay_with_saved_card` renders "Always on · carded"
  and cannot be switched off from anywhere — payments stay behind approval cards even if
  some other list contains a payment entry (then the phone shows a loud re-enable card).
- **Installs stay on the desktop**: installing/enabling plugins, adding marketplaces or
  MCP servers, and authoring skills are desktop-only actions — the phone is browse +
  toggle, never install.

### Chat on the phone (added v1.3.0)

How Buddy's replies read on the phone now:

- **Tables render as cards**: a markdown table in a reply becomes a themed header strip
  plus one card per row (each row a label:value list) that fits the bubble — no more
  sideways scrolling, and values wrap. Old chats get the same treatment automatically
  the next time you open them.
- **The answer is the bubble**: when a run finishes, its interim narration ("Looking that
  up…", progress lines) collapses behind **"▸ Earlier updates (N)"** above the final
  answer. Tap it to read the earlier updates (dimmed); tap again to hide. This applies
  to every chat, old and new. If a reply ends by asking you something (a widget or an
  approval), the question/widget stays in view below the expander and the decision card
  stays pinned above the composer as usual — nothing is ever hidden behind the collapse.
- **Buddy's thinking**: while a run works you'll see a small **"Thinking…"** line with a
  peek at the latest thought next to the mascot — tap it for the full thought. After a
  run finishes, a muted **"✦ Thought process"** chip sits under the reply for the same
  purpose. The sheet shows the raw text in monospace (it's model output, rendered as
  data — never interpreted), with **"Jump to latest"** to scroll to the end. On old
  chats (or after restarting the app) the chip fetches the saved thinking from the
  laptop the first time it's needed; runs that never streamed thinking show no chip.
- **Smarter notifications**: a finished run's notification now shows what was delivered
  — a snippet of the final reply (about 120 characters) instead of the generic "Tap to
  open the chat". The title is still "Done: …".

### Smart final-answer classification (added v1.4.0)

What changed about "▸ Earlier updates (N)" and why:

- **Everything shows first.** When a run finishes, the phone now renders ALL of its
  messages visible, exactly as they streamed. Nothing collapses on a guess anymore —
  the old "last row is the answer" rule misclassified real chats twice (the
  verkkokauppa fix round), so it is gone.
- **Buddy's laptop decides what folds — with one small model call.** When you open a
  finished chat, the laptop asks the model provider to label that run's assistant
  messages "answer" or "progress" (one small classification call per finished run,
  temperature 0, a fraction of a cent at most). Rows labeled `progress` fold behind
  "▸ Earlier updates (N)"; rows labeled `answer` — results, the deliverable, and
  follow-up questions — stay visible above it. Runs ending on a choice widget keep the
  widget front and center with the answer rows above it.
- **Privacy**: chat content goes to the model provider for this feature (one small
  classification call per finished run). The labels are cached on the laptop, so every
  later look at the same run is free and nothing is sent again. Provider keys never
  leave the laptop except inside that request itself, and no message content is ever
  logged.
- **Never hides on failure.** If the classification call fails (provider hiccup,
  laptop offline, truncated reply), ALL rows stay visible with no expander — the
  failure mode is "too much shown", never an answer hidden. The phone retries once per
  chat open and once per reconnect.
- **Multi-row runs classify fine in 1.4.0**: the classification reply gets a flat 1024
  reply budget and thinking is disabled on the DeepSeek wire, so long multi-row runs
  fold like short ones (verified live against DeepSeek — a 4-row run classified on the
  first attempt). If a call still fails (provider hiccup, laptop offline), the "never
  hides" rule above applies — nothing is ever hidden. You can also point classification
  at a different provider: set the `classification.model` setting (via the desktop's
  settings API — a `provider/model` ref; for example the Meta entry already
  configured). The setting wins over the default provider on the next classification.

Entry points worth knowing:

- **Long-press the app icon** for two shortcuts: **New chat** and **Approvals**.
- **Quick Settings tile** — pull down the notification shade and find "Bot Buddy" in
  your tiles (add it once). It shows **Linked** or **Offline** and a tap opens the app.
- **Notifications**: only finished tasks and things that need you (approval cards, an
  owner-action wait, a background vault request) alert you. Nothing in progress shows in
  the notification bar; the required live-link notification stays minimized and silent.
  The permission prompt asks only after Buddy's first successful reply.
- Chat extras: pick an explicit model and set the effort levels ZCode reports for that
  model (for example DeepSeek Off/Low/High/Max, Z.ai Low/High/Max, Meta
  Minimal–Extra High) in the model sheet, switch bots, search/rename/delete chats from
  the title bar, and Stop anywhere a run is visible. There is no Automatic model option. The permission chip
  opens on **Full access** for every chat and keeps your choice across messages until
  you switch back to Auto Review; payments, blocked tools, and safety blocks still apply.

Accessibility: every screen works with TalkBack (labelled controls, headings, the run
card narrates what Buddy is doing), and text scales to your Android font size.

### Losing the phone

Desktop ▸ **Settings ▸ Paired phones ▸ revoke** cuts access instantly (90 days of silence
auto-revokes too). On the phone, Hub ▸ Laptop ▸ Unpair forgets the local key.

### Updating the app

After a rebuild, copy the new APK to `Documents\Bot Buddy\apks\` on the laptop named
`botbuddy-<versionCode>-<versionName>.apk` (e.g. `botbuddy-3-0.3.0.apk`). The phone's
**Laptop ▸ Check for update** finds it over Tailscale and installs it (the app
downloads, then Android's installer takes over — confirm the prompt).

## 9. Specialized bots (added v1.5.0)

Bot Buddy is no longer just Buddy. **Bot Buddy stays your all-purpose teammate** — pinned
first, with fixed built-in defaults and impossible to delete — and you can add as many
**specialist bots** as you like, on the desktop and on the phone.

**The front page is now Bot Inventory.** Desktop opens on the **Bots** tab; the phone's
bottom bar is **Bots · Chat · Tasks · Hub** and lands on Bots. Buddy sits in the larger
hero card at the top; your specialists sit below, sorted by most recent activity, with a
search box. Each card shows the bot's mascot, a live status dot / **Needs you** badge, and
its latest chat (title, message count, "3 h ago"). Tapping a card opens that bot's latest
conversation; **+ New chat** starts a fresh one for that bot.

**Creating one — the AI setup wizard.** Tap **+ New bot**, tell it what the bot is for in
your own words (the "pitch"), and pick a model — every bot has its own explicit model.
The wizard may ask two to four short clarifying questions (all skippable); answer or skip,
then it drafts a name, slug, tagline, `personality.md` and `purpose.md`, and recommends
tool permissions you can adjust. Next it draws a **custom mascot with ArtCraft PhotoCraft**
over the base Bot Buddy template (theme-appropriate accessories and props), with
**Approve / Regenerate / Tweak / Skip**. Review everything, then create — the bot gets its
own PC folder and is ready to chat. You can regenerate the mascot later from the bot's
settings; **Skip** keeps the default Buddy look for that bot.

> **Privacy note:** during the AI wizard your pitch, any clarifying answers you type, the
> chosen name, and the drafted/edited personality and purpose text are sent to the model
> provider configured in ZCode — that is how the bot drafts them. Provider keys never leave
> the laptop, and nothing about the new bot is sent anywhere else. Mascot generation runs
> through the local ArtCraft PhotoCraft app.

**Editing personality and purpose — in the app or in Notepad.** Each specialist lives in
`Documents\Bot Buddy\Bots\<slug>\` (the desktop's wizard can point one at another folder;
the phone always uses that location). The bot's settings screen lets you edit
`personality.md` and `purpose.md` — or open the folder (**Open folder**) and edit them in
Notepad or VS Code. **The files are the source of truth:** a save on disk shows up in the
app immediately and is picked up on the bot's next message (in an ongoing chat it gets a
short "Updated bot instructions" note instead of a full restart). Buddy itself keeps its
built-in defaults — the app refuses to edit `.md` files on the primary bot.

**Giving it material and getting work back.** Drop reference documents, spreadsheets or
notes into the bot's **`files/`** folder — from the settings screen's upload button or in
Explorer (the phone can upload and download too). Ask the bot to read them; it looks in
`files/` first. Anything it produces lands in **`outputs/`** (plus the normal Office folder
for ArtCraft documents), so deliverables are easy to find and download from either device.

**One bot per job.** Routines have a bot picker when you create or edit them, and starting
a coding run lets you choose the bot that runs it — so "08:00 inbox triage" can belong to
your email specialist and a repo task to your coding specialist. Approvals, Tasks, Activity
and notifications carry the bot's name and mascot. Per-bot memory and chat history are
private; the approval policy, rules and vault are shared across all bots, and every bot
still has full laptop access when a task calls for it. There is no bot-to-bot delegation —
each one works for you directly.

**Deleting a specialist is permanent — read this first.** *Delete bot* (desktop or phone)
cancels anything that bot is running and removes **its whole world**: every chat and
message, its tasks, runs and routine history, its routines, its memory, and its PC folder
including `files/`, `outputs/` and any custom mascot. There is no undo and no recycle bin.
The confirmation tells you this; download anything you want to keep from `outputs/` first.
Bot Buddy itself cannot be deleted.

## 10. What asks for approval now (and the rules screen)

The approval policy was relaxed on 2026-12-14 so bots stop asking about actions with no
real-world consequence. The short version:

- **Two free zones.** The acting bot's own folder (`Documents\Bot Buddy\Bots\<slug>\`,
  including `personality.md`, `purpose.md`, `AGENTS.md`, `files/`, `outputs/`, `notes/` and
  `skills/`) and the shared `Documents\Bot Buddy\Office` folder are free. Writes, edits,
  overwrites, deletes and shell commands confined to those folders run without a card —
  including a bot editing its own instruction files and ArtCraft writes inside `Office`.
  Another bot's folder is not a free zone for it.
- **What still asks.** Purchases and payments (always), sends (email send/reply/forward,
  calendar invites and RSVP, browser uploads/submits/posts/publish/share), account and
  security changes (user accounts, permissions, registry, uninstall, shutdown/taskkill,
  vault changes), and deletes or overwrites outside the free zones. System-path writes
  stay carded. Reads and new files outside the free zones are free, and vault reads
  (`read_entry`) are free.
- **Always allow is narrow now.** Approving a card with **Always allow** creates a rule for
  that tool plus its target — a recipient address, a file path, a domain, or the exact
  shell command — not for the whole tool. The rule's label names the target.
- **Rules screen on both apps.** Desktop: **Settings ▸ Approval rules**. Phone: **Hub ▸
  Approval rules**. Both list the standing rules (label, All bots or the bot's name, the
  match, when it was created), delete a rule behind a confirm, and add one: pick All bots
  or a single bot, Allow or Ask first, then a match type (Tool, Path prefix, Domain,
  Command pattern, Recipient) and a value. Adds and deletes are audited; phone changes are
  recorded as `phone:<your device>`.
- **What the upgrade removed.** On the first restart after this update, old auto-created
  standing rules were cleared once — including the old "Always allow Bash" rule — while
  rules you added yourself were kept. Shell deletes outside the bot folders will therefore
  ask again; if you want a particular command or path to run without a card, add a narrow
  rule on the rules screen.
- **Hard limits are unchanged.** The tiny deny list (disk wipes, registry destruction,
  disabling security, credential theft) can never be overridden; payments are always
  carded in every mode and elevation; ask-first rules win; background and routine cards
  still expire after 30 minutes.

