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

## 5. Decisions checklist (reply in chat, any time)

| Decision | Options | Default if you say nothing |
|---|---|---|
| Windows code-signing | buy a cert (~$100–400/yr) vs ship unsigned | unsigned (Windows shows publisher warning) |
| Windows Hello gate for vault edits | on / off | off |
| Spend budgets | max runs/day + max minutes/day for the bot | 40 runs, 120 min |
| Out-of-scope extras (virtual cards, 1Password, Slack/Teams, flights) | keep out / add any | stay out |

## 6. Installer (after ZCode announces it)

ZCode builds `Bot Buddy-Setup.exe` (unsigned). Run it, opt into "Start with Windows" if you
want, done. Until then `launch-bot-buddy.cmd` in the project folder starts everything.

---

**Security reminders (unchanged):** payments always show a card; the hard-deny list cannot
be bypassed; secrets never leave this PC except card data typed into the site you're buying
from and Google API calls; the audit log is hash-chained and verifiable in Settings.

---

## 7. Mobile app — your phone as the on-the-go remote (one-time setup, ~10 min)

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
drive mouse/keyboard (works only while the Windows session is unlocked).

Cards that start from the phone never expire; background cards from the laptop keep the
30-minute clock.

Entry points worth knowing:

- **Long-press the app icon** for two shortcuts: **New chat** and **Approvals**.
- **Quick Settings tile** — pull down the notification shade and find "Bot Buddy" in
  your tiles (add it once). It shows **Linked** or **Offline** and a tap opens the app.
- **Notifications**: approval cards and "needs you" tasks pop up even when the app is
  closed. The permission prompt asks only after Buddy's first successful reply —
  notifications exist because there is something worth telling you.
- Chat extras: pick a model per message, switch bots, search/rename/delete chats from
  the title bar, "Full access for this task" from the permission chip (one message only,
  laptop-side audited), and Stop anywhere a run is visible.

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
