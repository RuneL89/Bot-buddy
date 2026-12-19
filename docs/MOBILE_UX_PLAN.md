# Bot Buddy Mobile — Redesign & Delivery Plan

**Goal:** make the Bot Buddy phone app impressive, modern and responsive, so that no task ever requires leaving it. The laptop stays the brain; the phone becomes a complete front-end to it.

- **Input:** [`MOBILE_UX_AUDIT.md`](./MOBILE_UX_AUDIT.md) — 138 findings (8 P0 · 44 P1 · 61 P2 · 25 P3) and the benchmark against Meta Muse, Grok Bot, ChatGPT Agent and others
- **Date:** 2026-12-04 · **Applies to:** `apps/mobile` (from v0.4.0), `apps/host`, small desktop follow-ups
- **How to read it:** sections 1–5 are the design (what the app should be); sections 6–8 are the engineering plan (how it gets there, in what order); every work item lists the audit findings it closes, so coverage is checkable
- **Owner requirement added after the first draft:** **REQ-01** — the desktop mascot is the character the owner chats with, visible in the chat (stated 2026-12-04; specified in §4.1 and §5.4, built in work item R1-11)
- **Delivery schedule:** the 48 work items below are sequenced into twelve sprints in [`MOBILE_SPRINT_PLAN.md`](./MOBILE_SPRINT_PLAN.md) — phases, version numbers and item IDs are unchanged — and **Phase V** (below) is the owner-ordered full-gap verification gate that closes the run before the final report

---

## Contents

1. [Goal and definition of done](#1-goal-and-definition-of-done)
2. [Design principles](#2-design-principles)
3. [Information architecture](#3-information-architecture)
4. [Screen specifications](#4-screen-specifications)
5. [Design system](#5-design-system)
6. [Engineering changes](#6-engineering-changes)
7. [Host changes](#7-host-changes)
8. [Roadmap](#8-roadmap)
9. [Verification](#9-verification)
10. [Risks](#10-risks)
11. [What happens first](#11-what-happens-first)

---

## 1. Goal and definition of done

**Six jobs, all doable from the phone:** command, watch, decide, intervene, review, configure.

**Desktop-only by design (unchanged):** pairing and revoking phones, vault and Google-account connection, restarting the engine.

**Definition of done**

| # | Criterion | Measured by |
|---|---|---|
| 1 | All 8 P0 and 44 P1 findings closed; at least 90% of P2 closed; every P3 triaged | Findings table in the audit, checked off |
| 2 | Every row of the parity scorecard is ✅, or waived by the owner with a reason | Scorecard in audit §4 |
| 3 | Feedback timing: acknowledgment of a send within 100 ms; run card within 1 s; the current-action line changes, or a reassurance line appears, at least every 10 s | Timed screen recording of a real run |
| 4 | Any approval reachable in at most two taps from anywhere — notification (app open or closed), any tab, the lock screen | Scripted deep-link checks |
| 5 | All interactive elements have 48 dp targets and labels; streaming and status text are live regions; layout verified at 320 dp and 411 dp widths and 1.0× / 1.3× / 2.0× font scale | Semantics dump + screenshot matrix |
| 6 | The live link survives a full day in the background and reconnects after laptop sleep | Soak test across network changes and a sleep cycle |
| 7 | No frame over 100 ms attributable to streaming text during a 2,000-token reply; cold start under 1.5 s | `dumpsys gfxinfo` / Macrobenchmark |
| 8 | Buddy is a character in the chat: the desktop mascot — same drawing, colours and moods — sits beside every reply, reacts while Buddy works, speaks and waits, and greets the owner on the welcome screen (REQ-01) | Side-by-side screenshots against the desktop for every mood; semantics dump shows each mood in text as well |

---

## 2. Design principles

1. **The laptop thinks; the phone is presence.** Nothing executes on the phone. Every control sends an intent to the laptop; every screen is a view of laptop state.
2. **Never silent.** Every state has a visible, explained indicator: working, waiting for you, offline, paused, failed, stopped. Silence is the worst failure mode.
3. **Acknowledge instantly, explain continuously, finish loudly.** Within 0.1 s something responds; by 1 s the working state is on screen; past 10 s there is progress, an estimate and a way to interrupt.
4. **Answer on top, work underneath.** The result is primary. Steps, tool calls and reasoning are one tap away — never in the way, never hidden.
5. **Decisions in context, with everything needed to decide.** An approval states what, where, how much and what happens next.
6. **Everything is interruptible.** Stop is one tap away while anything runs; steering never loses the transcript.
7. **Respect the thumb and the keyboard.** Primary actions sit at the bottom, the composer never hides, targets are 48 dp.
8. **The same Buddy everywhere.** Continuity with the desktop: same sessions, same widgets, same policy, same look — and the same character. On the phone, Buddy is the desktop's mascot, not a logo or a generic avatar (owner requirement REQ-01).
9. **Progressive disclosure.** Simple by default; power one tap deeper — model, reasoning level, arguments, rules.
10. **Trust is a feature.** A readable record of what was done, plain statements of what Buddy can do, controls that feel reversible.

---

## 3. Information architecture

### 3.1 Proposed structure

```
┌───────────────────────────────────────────────┐
│ ☰   (mascot·state)  Session title      ⟳ 2  ! 1 │  top bar on every screen
├───────────────────────────────────────────────┤
│                                               │
│                 Screen content                │
│                                               │
├───────────────────────────────────────────────┤
│      Chat              Tasks            Hub   │
└───────────────────────────────────────────────┘

 ☰        Chats drawer — search, New chat, sessions by date, bots
 Chat     transcript + composer; run card and decision cards appear in place
 Tasks    Active · Waiting on you · Done;  filters: Chats · Routines · Coding
 Hub      Remote · Laptop · Activity log · Routines · Coding · Settings · About
```

### 3.2 What changes and why

| Today | Proposed | Why |
|---|---|---|
| Chat · Approvals · Activity · More | Chat · Tasks · Hub | Approvals and Activity occupy half the bar and are empty most of the time; five features sit two taps deep |
| Approvals tab | **"Needs you" pill in every top bar** + decision cards inside the chat + Tasks ▸ Waiting on you | Approvals become more prominent, not less: they appear where the work is, with a numbered indicator everywhere, and notifications open the exact card |
| Activity tab | Hub ▸ Activity log; the live part moves into the chat (tool chips, run card) | The fine-grained log is a reference surface; the live part belongs next to the conversation |
| More list | Tasks promoted to a primary destination | Background work (routines, coding, extra chat runs) has no home today |
| Remote behind More | Reachable from the run card ("Take over"), Tasks waits, a Hub card, an app shortcut and a Quick Settings tile | A permanent tab invites accidental taps on a live-desktop control |
| Letter icons | Real icons with numbered badges | Two tabs currently share the letter "A" |

**Alternative** if four destinations are preferred: Chat · Tasks · Remote · Hub. This is decision **D-07** in the audit; the plan assumes three.

### 3.3 Global status

Shown in the top bar of every screen; a problem also raises a slim banner directly under the bar.

| State | Indicator | Banner |
|---|---|---|
| Live, idle, nothing pending | Mascot (idle) — nothing else | none |
| Working | "⟳ 2" pill (coral) → Tasks ▸ Active | none |
| Needs a decision | "! 1" pill (amber, red for payments/deletes) → decision sheet | none |
| Reconnecting | Mascot (offline) | "Reconnecting to your laptop…" |
| Offline | Mascot (offline) | "Laptop offline. Buddy may still be working — Retry" |
| Autonomy paused | Mascot (alert) | "Autonomy is paused on the laptop — Resume" |

### 3.4 Deep links

One intent parser serves cold start, warm start (`onNewIntent`), app shortcuts and notifications.

| Link | Opens |
|---|---|
| `botbuddy://approval/{id}` | Decision sheet for that card (fetched if not in memory) |
| `botbuddy://session/{id}` | Chat on that session |
| `botbuddy://run/{id}` | Chat bound to that run's session, run card expanded |
| `botbuddy://task/{id}` | Tasks ▸ task detail |
| `botbuddy://routine/{id}/run/{runId}` | Routine result / briefing |
| `botbuddy://remote` | Remote |
| `botbuddy://chat/new` | New chat |
| `botbuddy://activity` | Activity log |

---

## 4. Screen specifications

Wireframes are for a 411 dp-wide phone; the 320 dp layout stacks or scrolls the same elements.

### 4.1 Chat

```
┌──────────────────────────────────────────┐
│ ☰  🤖  Christmas sweater for Koiv…  ⌄  !1 │
├──────────────────────────────────────────┤
│                     ╭───────────────────╮│
│                     │ I want to buy a   ││  user: coral gradient,
│                     │ Christmas sweater…││  right, ≤ 82% width
│                     ╰───────────────────╯│
│ 🤖 ╭─────────────────────────────────────╮│
│    │ I'll look for Christmas sweaters … ││  assistant group: one
│    ╰─────────────────────────────────────╯│  mascot per run, 4 dp
│     ⌄ ⚙ Searched Zalando · H&M · Boozt ✓ │  between segments
│    ╭─────────────────────────────────────╮│
│    │ Found some good options. Boozt …   ││
│    ╰─────────────────────────────────────╯│
│    ╭─────────────────────────────────────╮│
│    │ [img]  Happy Seasons · Reindeer 25 €││  products: stacked cards
│    │ [img]  Happy Seasons · Snowflake 25€││
│    │ [img]  Classic blue             20 €││
│    ╰─────────────────────────────────────╯│
│     ✓ Done · 2 m 41 s · 9 steps · 1 ask ▸ │  run summary
├──────────────────────────────────────────┤
│ ╭──────────────────────────────────────╮ │
│ │ 🤖 Checking sizes at Boozt           │ │  run card (while working)
│ │ Step 5 · 1 m 32 s       ▸ steps   ■  │ │
│ ╰──────────────────────────────────────╯ │
│ ╭──────────────────────────────────────╮ │
│ │ 💳 PAYMENT · waits for you           │ │  decision card (when pending)
│ │ Pay 45,90 € to Boozt                 │ │
│ │ Card ····1234 → Koivuviita 7 B 5     │ │
│ │ [  Approve  ]  [  Deny  ]    always ▸│ │
│ ╰──────────────────────────────────────╯ │
│ ┌──────────────────────────────────────┐ │
│ │  ＋   Message Buddy…             ➤  │ │  composer
│ └──────────────────────────────────────┘ │
│   ⚡ deepseek-flash ⌄  ·  Auto Review  →  │  options row (scrolls)
├──────────────────────────────────────────┤
│      Chat              Tasks       Hub   │
└──────────────────────────────────────────┘
```

**Transcript**

- Assistant messages are grouped by run (`runId` from `/messages`; fallback: consecutive assistant messages). One 28 dp mascot per group, aligned to its first line (owner requirement REQ-01; drawing in §5.4); 4 dp between segments; 16 dp between groups. Today every segment is a separate, identically spaced card.
- User bubble: coral gradient (`#FF7A59 → #E8624A`), dark text, 18 dp radius, 6 dp tail at the top right, at most 82% width — as on the desktop.
- Assistant bubble: panel gradient, 18 dp radius, tail at the top left. Tables, code and widgets may use the full width.
- Date separators (Today / Yesterday / date). Time appears in a small muted line under a group on long-press.
- Long-press on a bubble: Copy, Copy markdown, Select text.
- Links are cyan with a dotted underline; a tap opens a preview sheet with "Open in browser", so an accidental tap on an untrusted link goes nowhere.
- Tool activity appears as a collapsed chip row between segments ("⚙ Searched Zalando · H&M · Boozt ✓"); tap expands the individual calls.
- Failed runs show a system row "⚠ Buddy hit a problem: {error} · Retry"; stopped runs show "— stopped by you —".
- **Scrolling follows the end only while the user is at the bottom.** Otherwise a "↓ New messages" chip appears. The end stays visible when the keyboard opens.

**The mascot as the chat character** — owner requirement REQ-01. The drawing, its moods and the animation rules are in §5.4; this is where it appears in the chat.

| Where | Size | Mood |
|---|---|---|
| Beside every assistant group, aligned to its first line | 28 dp | idle — a still frame, so history does not shimmer while it is read |
| Latest group while nothing runs | 28 dp | idle, with the desktop's slow bob and blink — the one animated mascot on screen |
| Current run, before the first token | 28 dp | listening |
| Current run, reply streaming | 28 dp | speaking |
| Run card and working row | 32 dp | listening; **alert** while a decision is pending |
| Welcome screen | 96 dp | idle, with bob and blink; a tap makes it hop |

- The desktop aligns its mascot to the bottom of each row; the phone aligns it to the top of a group, because a group can be longer than the screen.
- When a decision is pending for this session, the live mascot turns **alert** and the line beside it is Buddy asking: "I need your okay to send this email ▸". A tap opens the decision (the Approvals screen in R1; the in-chat card from R2).
- When a run finishes, the live mascot is **happy** for about 1.5 s and then idle. When it fails or is stopped, the mascot is **concerned** until the next message. When the link is down, it is **offline**.
- Lines beside the live mascot are written in Buddy's voice — short and plain, first person where there is a subject: "Searching Boozt for Christmas sweaters", "I need your okay to pay 45,90 €". Tool names stay exact in the step list.
- Avatars beside finished groups are not buttons. In the run card (R2) the mascot is the tap target that toggles ▸ Details.
- Exactly one mascot animates per screen. Every mood is also stated in words, and the image itself carries no label for TalkBack.

**Welcome (empty session)** — the mascot at 96 dp, "Hey, I'm Buddy.", the desktop's capability line, its four suggestions as one-tap cards, plus recent sessions.

**Offline** — the transcript stays on screen under the banner; Send is disabled with the caption "Laptop offline".

### 4.2 Run card — the working state

> **Superseded (2026-12-19, run-strip loop — owner-ordered chat de-cram, release
> v1.7.3 / code 31):** the run card described below is dissolved. Its replacement: a
> **display-only `RunStrip` inside the composer**, above the input row — mascot (head
> poking over a `surfaceVariant` band, mood choreography as below) + a 1 Hz status line
> ("{action} · {elapsed}" / "Step N · {elapsed}" / "Still …" / "This is taking longer
> than usual" / "Waiting for your okay…" / "Connection lost — Buddy is still working on
> the laptop"), no tap actions; the ▸ Details step list, the 16 KB "Thinking…" peek,
> the screenshot thumbnail and the "Ask for a progress summary" long-press are removed
> (the live transcript rows — thinking bubble, reply streaming, tool chips — carry the
> narration; Tasks/Activity keep screenshots). **Stop moved into the composer's circular
> button**, which morphs Send↔Stop (run active + empty draft → Stop; typing → Send with
> queue semantics), superseding §4.3's "Stop lives in the run card"; §4.3's "an IME Send
> action is available" is superseded by enter-inserts-a-newline (`ImeAction.Default`,
> multi-line field; the ↵ chip button is retired). Pinned decision cards and the
> Needs-you pill still render above the composer (AC-CU-3). Evidence:
> `.state/evidence/run-strip/`; amendment note also in `docs/CHAT_UX_PLAN.md`.

This is the fix for the core complaint. One component owns everything the user sees while Buddy works.

**States:** `acknowledged` → `running` → (`waiting_decision` | `waiting_owner` | `connection_lost`) → `completed` | `failed` | `stopped`.

**While running, the card shows:**

| Element | Behaviour |
|---|---|
| Mascot (32 dp) | Buddy's face on the card (REQ-01): **listening** while a step runs, **alert** while a decision is pending, a **happy** or **concerned** look as the card collapses into the run summary. Tap toggles ▸ Details |
| Current action | A human phrase: "Searching Boozt for Christmas sweaters", "Running a command", "Editing report.docx", "Thinking", "Writing". Derived from the tool name and arguments |
| Progress line | "Step 5 · 1 m 32 s". The step count is the number of tool calls in this run |
| Latest screenshot | 48 × 32 dp thumbnail when the run produced one; tap for full screen |
| ▸ Details | Expands the step list (each call with ✓ / ⟳ / ✗ and duration) and a collapsible "Thinking…" peek of the streamed reasoning |
| ■ Stop | 48 dp, always visible; haptic on tap |

**Timing rules**

- The card appears when the send request succeeds — before the server's `run.started` event arrives — so it is on screen within about a second.
- If nothing happens for 10 s, the action line cycles to "Still {action} — 45 s". After 60 s of silence: "This is taking longer than usual ▸".
- Long-press offers "Ask for a progress summary" (queues a message).
- On finish the card collapses into the run summary chip in the transcript.

**Reconnect** — if the link drops mid-run the card reads "Connection lost — Buddy is still working on the laptop"; on reconnect the run is re-fetched and the card resumes.

### 4.3 Composer

```
┌────────────────────────────────────────┐
│ [thumb ×] [file ×]                     │  attachments, when any
│ ┌────────────────────────────────────┐ │
│ │  ＋   Message Buddy…           ➤  │ │  one row; field grows 1–6 lines
│ └────────────────────────────────────┘ │
│  Buddy sees this after this step · Send now   ← only while running
│  ⚡ deepseek-flash ⌄ · high ⌄ · Auto Review → │  options row, scrolls sideways
└────────────────────────────────────────┘
```

- **Send button states:** dim arrow (empty) → coral arrow (ready) → spinner (sending) → while running, the arrow means **Queue** and a caption offers **Send now** (interrupt). This matches the desktop's Send / Queue / Stop / Stop & redirect with clearer wording. Stop lives in the run card.
- **Options row scrolls horizontally and never wraps** — the direct fix for the overflow.
- The model chip opens a sheet with providers as groups, a search field, one row per model, and an **Effort** slider whose stops are the model's supported ZCode levels (for example DeepSeek Off/Low/High/Max, Z.ai Low/High/Max, Meta Minimal/Low/Medium/High/Extra High), defaulting to High when supported. There is no Automatic option: every picker requires a concrete model, starting from the last explicit pick (including effort) or the concrete provider default.
- The "Do anything" checkbox becomes a **permission chip** ("Auto Review" / "Full access") once the host supports task-level elevation (HW-6, decision D-08). Every chat opens on Full Access; the choice sticks across messages until changed. Payments, blocked tools, and safety blocks still apply.
- **Keyboard:** the composer docks above the keyboard; the bottom bar hides while typing; an IME Send action is available.
- **Draft** survives tab switches and process death. **Failed sends keep the text** and mark the bubble "Not sent · Tap to retry".
- **Attachments:** chips with thumbnail or file icon, size, an × to remove, and a progress ring while uploading. Limits (8 files, 25 MB each) are checked before upload.
- Haptics: light tick on send, firmer on stop.

### 4.4 Approvals

**Four ways to reach a decision, all the same card:**

1. Inside the chat, above the composer, for the current session
2. The "Needs you" pill in any top bar → sheet listing every pending card
3. Tasks ▸ Waiting on you
4. A high-priority notification that opens the exact card

```
╭──────────────────────────────────────────╮
│ 💳 PAYMENT                      24 min   │  class in words + expiry
│ Pay 45,90 € to Boozt                      │  verb phrase
│                                          │
│ To       Boozt (boozt.com)               │  key facts from the
│ Amount   45,90 €                         │  redacted arguments
│ Card     ····1234, expires 11/28         │
│ Ship to  Koivuviita 7 B 5, 02130 Espoo   │
│                                          │
│ ▸ Show exactly what runs                 │  raw redacted args
│ Buddy pauses here until you decide.      │
│                                          │
│ [   Approve   ]   [   Deny   ]   always ▸│
╰──────────────────────────────────────────╯
```

- **Class in words**, not a code: Payment (red), Delete or security change (amber), Send or publish, Everyday action (cyan).
- **Key facts** are extracted from the redacted arguments per tool — command, recipient and subject, file path, merchant and amount — falling back to a key-value list. "Show exactly what runs" reveals the raw redacted arguments.
- **Approve** is the single primary button; **Deny** is outlined in red. Both 48 dp.
- **Always** opens a sheet stating the rule in plain words and asks to **hold to confirm** (600 ms ring plus haptic) — decision D-06.
- **Expiry** counts down each minute and turns red under five minutes; chat- and phone-origin cards read "waits for you".
- After the host's 80-second window the copy changes to: "Buddy paused here. Approve and it continues automatically."
- A decided card collapses to one line: "✓ You approved · 14:32".
- Buttons disable while a decision is in flight; approve and deny have different haptics.
- Optional, off by default: a biometric check before approving a payment (D-06).
- **Past decisions** are listed below the pending ones.

**Autonomy pause** — when the laptop pauses autonomy, a red banner appears on every screen with Resume; the top-bar overflow has "Pause everything" (cancel all runs and pause), the phone's equivalent of the desktop kill switch.

### 4.5 Widgets

A faithful port of the desktop's seven widget types, laid out for a phone.

| Widget | Rendering | Interaction |
|---|---|---|
| `products` | Stacked cards: image, two-line title, coral price, tag and shop chips | Tap → detail sheet (image, About, Details) → **Buy now** → inline confirm → sends "Order the …" — exactly as on desktop |
| `places` | Stacked cards: label, address, notes | **Save address** (needs HW-4), Open in Maps |
| `choice` | Prompt plus full-width option rows | Tap sends the option |
| `chips` | Wrapped chips | Tap sends |
| `image` | Rounded image with caption | Tap → full-screen pinch zoom |
| `link` | Preview card: site, title, description, image | Tap → "Open on phone" / "Open on the laptop" |
| `order-status` | Vertical stepper: done, active (pulsing), to-do | Static |
| unknown or malformed | Collapsed "Widget unavailable" chip | Never raw JSON; never silently missing |

The desktop's type inference is ported, so a widget whose `type` the model omitted still renders.

### 4.6 Chats drawer

Search, **New chat**, sessions grouped by date with relative times and the active one highlighted, a bot switcher when several bots exist. Swipe actions for rename and delete arrive with HW-2.

### 4.7 Tasks

The place where all background work lives, with the same live run card used in chat.

- **Segments:** Active · Waiting on you · Done. **Filters:** Chats · Routines · Coding.
- **Active card:** title, source, live action and elapsed time, Stop.
- **Waiting card:** what it waits for — a decision card inline, or an owner wait with **Take control** and **Resume**.
- **Done card:** title, duration, "N steps · N approvals", deliverable file chips.
- **Detail sheet:** runs (status, mode, model, time), waits, approvals (who decided), the step list and a screenshot strip.
- **Take control is a round trip:** Take control → Remote with the banner "You're controlling the laptop: {reason}" → **I'm done** → back to the task → Resume. This is Grok Bot's takeover loop.

### 4.8 Activity log

Grouped by run with kind icons and human titles; expand for the detail as markdown; screenshots full width with tap-to-zoom; filters (Tools · Results · Errors · Approvals · Screenshots); pull-to-refresh.

### 4.9 Hub

| Card | Contents |
|---|---|
| **Remote** | State (available / laptop locked / turned off), Open |
| **Laptop** | Connection diagnostics, power and lock state, autonomy and approval mode, remote-control setting, host and app versions, Check for update |
| **Activity log** | Section 4.8 |
| **Routines** | Schedule, next run, last result; detail with run history and the briefing as markdown; Run now, pause, edit, delete, create |
| **Coding** | Recent projects and a folder browser, prompt, model, start; progress in Tasks; result with file chips |
| **Settings** | Notification categories, stay connected, default model, biometric for payments, offline cache, "What Buddy can do" |
| **About** | Version, Unpair with plain wording |

### 4.10 Remote

- **Two modes:** *Direct* (tap to click, pinch to zoom 1–4×, two-finger pan when zoomed) and *Trackpad* (a relative pointer with a visible cursor; two-finger drag scrolls; long-press is a right click).
- Landscape full-screen; a red "Controlling your laptop" banner with Stop; a frame-rate indicator.
- A ripple marks every tap; input pauses briefly while a click is in flight, so double taps do not double-click.
- The real keyboard drives typing; a special-key row adds Esc, Tab, Enter, Backspace, modifiers and arrows.
- Laptop locked or helper missing is a clear state with Retry.
- Clicks map to the fitted picture (R0 fix), and frames arrive over one long-lived stream (HW-5).

### 4.11 Notifications

| Channel | Importance | Fires | Content | Opens |
|---|---|---|---|---|
| Approvals | High (heads-up) | A card is created | "{Class}: {verb phrase}" with the amount for payments | that card |
| Needs you | High | An **owner-action** wait or clarifying question (not timers/email/page/file waits) | "{What} needs you" | that task |
| Results | Default | A run finishes or fails **while the app is in the background** | "Done: {first line}" / "Failed: {reason}" | that session |
| Briefings | Default | A routine finishes | "{Name} ready" plus the summary | that run |
| Link (ongoing) | Min | While the service runs | Static "Linked to your laptop" — never progress or "Buddy is working" | the app |

Rules: notifications exist only for finished tasks or actions that require the owner; nothing fires for a screen the user is already looking at; action notifications are cancelled once resolved; routine results are one alert (the generic run result is suppressed); system Do Not Disturb is respected; each category can be muted; notification permission is requested after the first successful reply, with an explanation.

Every notification carries the mascot as its large icon, drawn in the matching mood — alert for approvals, happy for results, concerned for failures — as a still image. The small icon stays a monochrome silhouette.

The live link moves from a `dataSync` foreground service to `specialUse` (declared and documented), with a defensive `onTimeout` handler — removing the six-hour cutoff.

> **Amended 2026-12-16 (owner Android refinement):** every Android model picker requires a concrete model (no Automatic) with a model-specific effort slider inherited from ZCode's own per-model levels; every chat opens on Full Access and keeps the choice until changed; notifications are limited to finished tasks and owner actions, with the required link notification static and minimized.

---

## 5. Design system

### 5.1 Tokens

| Token | Value | Used for |
|---|---|---|
| `bg` | `#0A0C11` with two static radial glows (cyan top-left, coral bottom-right, ≤ 8%) | Screen background |
| `panel → panel2` | `#121620 → #171C28` | Assistant bubbles, cards |
| `panelHigh` | `#1D2331` | Chips, code background |
| `border` | `#242B3A` | Decorative dividers |
| `outlineStrong` **(new)** | `#606B80` (≈ 3.4 : 1 on panel) | Input borders — today's outline is 1.28 : 1 |
| `text` / `muted` / `muted2` | `#E9EDF7` / `#8D96AB` / `#626B80` | Text |
| `coral` | `#FF7A59` (user bubble ends at `#E8624A`) | Primary actions, user, working |
| `cyan` | `#4FD1C5` | Links, code, accents |
| `warn` / `danger` / `ok` | `#F0B35B` / `#FF5F6D` / `#5FD48A` | Waiting / failure / success |

All text pairs already pass 4.5 : 1. Screens reference theme roles, not raw colours.

### 5.2 Typography (sp)

| Style | Size / line height | Used for |
|---|---|---|
| Title | 22 | Screen titles |
| Headline | 16 / semibold | Card titles, action phrases |
| Body | 16 / 24 | Chat text (up from 14) |
| Secondary | 14 / 20 | Details, captions |
| Label | 14 / medium | Buttons |
| Caption | 12 | Timestamps, chips |
| Code | 13 monospace, 1.4 line height | Code and arguments |

System font, as on the desktop.

### 5.3 Shape and iconography

- Bubbles 18 dp with a 6 dp tail corner; cards 16 dp; sheets 28 dp at the top; chips 10 dp; inputs 14 dp; primary buttons pill-shaped.
- Rounded-style icons (Material Symbols Rounded or a hand-picked set of about 30 vectors): chat, checklist (Tasks), hub, desktop (Remote), shield (approvals), receipt (activity), warning, working, add, send.
- **Brand pack:** adaptive launcher icon (the mascot's head, from the geometry in §5.4: navy head, cyan eyes, coral antenna on a navy background), monochrome variant, splash, notification silhouette, shortcut icons. The R0 launcher icon is already this head, as a static vector; the full pack follows in R5-01. Today no launcher icon is declared at all.

### 5.4 Mascot

**Owner requirement REQ-01:** the desktop mascot is the character the owner chats with on the phone — the same drawing, the same colours, the same moods — and it is visible in the chat. The phone does not have this character today: its `MascotHead` is a coral rounded tile with two cyan dots, used on the pairing and status screens (`PairScreen.kt:165-178`). That tile is replaced everywhere, not extended.

**Anatomy — ported 1 : 1 from the desktop** (`App.tsx:64-74`, `styles.css:1041-1117`). Positions are percentages of the mascot's square box unless marked "of the head".

| Part | Position and size | Look |
|---|---|---|
| Head | left 12 %, top 16 %, 76 % × 58 % | rounded rectangle (42/42/38/38 % horizontal, 48/48/42/42 % vertical radii), gradient `#2C3446 → #171C28` at 155°, 1 dp edge `#3A4459`, soft inner highlight and drop shadow |
| Eyes | of the head: top 40 %, 13 % × 22 %, 24 % in from each side | round, cyan `#4FD1C5`, with an 8 px glow |
| Mouth | of the head: left 42 %, bottom 18 %, 16 % × 7 % | a smile: bottom edge 1.5 dp `#FF9A7D`, round ends |
| Antenna | centred, top 0, 4 % × 20 % | stalk `#3A4459` |
| Antenna tip | 16 % wide, centred on the stalk, just above the box | coral `#FF7A59`, with a 10 px glow that reaches 16 px on the pulse |
| Body | left 26 %, bottom 2 %, 48 % × 22 % | rounded, gradient `#232A39 → #141822`, 1 dp edge `#333C50` |

The desktop has two moods and three animations, and all three are kept: the whole figure **bobs** (rises 2 dp and returns, every 4.5 s), and in its "listening" mood the antenna tip **glows** in a 1.4 s pulse and the eyes **blink** on a 3.2 s cycle.

**Moods**

| Mood | When | Drawing and animation |
|---|---|---|
| idle | Nothing running | The desktop's idle: slow bob, occasional blink |
| listening | Run started and no text yet; a tool call in progress | The desktop's "listening": antenna glow pulse, eyes blinking |
| speaking | Reply text is streaming | Eyes brighter, the smile opening and closing gently (1.2 s), antenna glow steady |
| alert | A decision waits for the owner | Antenna tip amber, eyes wide; a short double-bounce and one haptic on entry, then still |
| happy | Run completed | Eyes as arcs, wider smile; holds 1.5 s, then idle |
| concerned | Run failed or was stopped | Antenna dim, eyes half closed, flat mouth; holds until the next message |
| offline | Link to the laptop is down | Eyes as dashes; no animation |

**Sizes:** 20 dp in the top bar (with R3-01) · 28 dp beside assistant groups · 32 dp in the run card · 48 dp in empty states and on the Status screen · 64 dp on pairing · 96 dp on the welcome screen. For comparison, the desktop uses 26–28 px beside list items and replies, 44–46 px in panels and 64–92 px on its splash, onboarding and welcome screens. Glows scale with the mascot; the desktop's are fixed in pixels.

**Rules**

- One animated mascot per screen — the live one. Avatars in history and the top-bar mascot are still frames that only change expression.
- Animation stops when the mascot is off-screen, when the app is in the background and when the system's animations are switched off.
- The mascot never carries information on its own. Every mood is also stated in words next to it, and the image itself has no label for TalkBack.
- The mascot never appears beside the owner's own messages.
- It is drawn in code (a `Canvas` in a 100 × 100 unit space) — no image assets, no animation library — so it is sharp at every size and density and shares its geometry with the launcher icon.

### 5.5 Motion and haptics

- Feedback animations 150–250 ms; nothing that responds to a tap runs longer than 300 ms.
- The run card and decision card slide in; the send button morphs between states; the streaming cursor blinks once a second.
- Haptics: send (tick), stop (firm), approve (confirm), deny (reject), hold-to-confirm (progress ticks).

---

## 6. Engineering changes

| Area | Change | Phase |
|---|---|---|
| Navigation | Replace the `when (tab)` switch with navigation-compose: back stack, predictive back, `SaveableStateHolder` per destination, one intent parser for cold start, `onNewIntent`, shortcuts and notifications | R0 (state, back, intents) · R3 (three destinations) |
| Run state | New `RunStore`: one state machine per run (status, started at, steps, current action, last event, reasoning buffer, latest screenshot), fed by SSE and reconciled through REST. `running` becomes per run instead of global | R0 (basic) · R2 (full) |
| Chat state | Session-scoped; delta emissions throttled to about 50 ms; `queued` and failure flags on messages | R0–R1 |
| SSE handling | Handle every event the host emits: `message.queued`, `notify`, `autonomy.changed`, `task.updated`, `routine.started/paused/finished`, `gmail.newMessage`, `reasoning.delta` | R1–R2 |
| Markdown | Parse once per settled content; streaming segments render as light text with inline styles and switch to full markdown when the segment closes; custom components for code (horizontal scroll, copy, collapse) and tables (horizontal scroll) | R1 |
| Insets | `enableEdgeToEdge()`; `Scaffold` with safe-drawing insets; `imePadding()` on chat | R0 |
| Service | `specialUse` foreground service with `onTimeout`; one event collector, created in `onCreate`; foreground detection via `ProcessLifecycleOwner`; ongoing notification doubles as progress | R0 · R2 |
| Widgets | `inferWidget()` ported from the desktop; one composable per type; malformed fallback | R0 (contract) · R1 (kit) |
| Mascot | One `BuddyMascot(mood, size)` composable drawing the desktop's mascot in a `Canvas`; a pure `mascotMoodFor(…)` mapping (run state, streaming, pending decision, link state → mood) with JVM unit tests; animation only on the live instance | R1 (drawing, moods, chat placement) · R2 (run-card choreography) |
| Dependencies to add | navigation-compose, lifecycle-process, core-splashscreen, an icon set | R0–R3 |
| Build | R8 and resource shrinking on; baseline profile | R5 |
| Evaluate early | Compose BOM upgrade (unlocks markdown renderer ≥ 0.35 and current Material 3). Time-boxed in R0; not required | R0 |

---

## 7. Host changes

> **Numbering note (added 2026-12-13, answer-classifier loop CU-13):** the HW id space
> continues beyond this table — HW-1…HW-8 live here in §7; HW-9…HW-19 in
> `docs/VAULT_PLAN.md` §12; HW-20…HW-22 in `docs/SKILLS_PHONE_PLAN.md` §9; **HW-23…HW-26
> live in `docs/ANSWER_CLASSIFIER_PLAN.md` §9** (migration v6 + the classification
> endpoint/client/tailnet rule). The split stands; prior IDs are never reused.

All are additive; none changes the approval policy. Additions to the tailnet allowlist are limited to endpoints that cannot leak secrets or bypass approvals, and are listed for the owner's review.

| ID | Change | Unblocks | Audit refs |
|---|---|---|---|
| **HW-1** | `GET /system`: laptop power and battery, session lock, remote-control enabled, autonomy paused, running runs | Laptop screen, status bar | STAT-03, STAT-02 |
| **HW-2** | `PATCH /sessions/:id` (title), `DELETE /sessions/:id`, `DELETE /routines/:id` | Chats drawer actions, routine delete | HOST-03, SESS-02, AUTO-03 |
| **HW-3** | `GET /folders?path=` bounded to configured roots, plus recent coding projects | Coding project browser | HOST-03, AUTO-04 |
| **HW-4** | Allow for device tokens: `POST /addresses`; read (and, if the owner agrees, write) `approvalMode` and `model.default`; read `GET /tool-permissions` | Places "Save address", Settings, "What Buddy can do" | HOST-04 |
| **HW-5** | `GET /remote/stream`: one chunked frame stream, click acknowledgement, optional cursor overlay | Remote v2 | REM-03 |
| **HW-6** | `POST /chat { elevated: true }` → task-level elevation, or retire the control | Permission chip | HOST-02, COMP-07 |
| **HW-7** | `/messages` includes `queued` and a `placeholder` flag instead of the sentinel string; approvals carry a humanised `title` | Chat correctness, decision cards | HOST-05, HOST-07 |
| **HW-8** | Signal whether the desktop app is in the foreground (for notification de-duplication) | Notifications | NTF-03 |

The phone already receives every SSE event it needs; no new events are required.

**Vault extension (2026-12-13):** the vault loop shipped its own host changes — they are
numbered **HW-9…HW-19 and live in `docs/VAULT_PLAN.md` §12** (do not renumber this table):
unified `/vault/items` routes + reveal, `/internal/vault/login` dot-boundary hardening,
eleven new allowlist rules (vault manager + capture + full address parity), per-bot
`/bots/:id/tools` + `--disallowed-tools` wiring, and the capture loop
(`/internal/vault/request` → `vault_request` waits → `vault.requested` / `vault.resolved`
SSE → fulfill/deny/expiry with D-V1 auto-save and D-V3 origin-conditional expiry). The
phone's vault manager (V-09…V-13), capture UI (V-14) and the Needs-you pill merge shipped
against them; the pill count is now `approvals + pending captures` on every surface.

**Skills & plugins extension (2026-12-13):** the skills-phone loop shipped its own host
changes — they are numbered **HW-20…HW-22 and live in `docs/SKILLS_PHONE_PLAN.md` §9**
(do not renumber this table, the vault's, or those): the six-rule skills allowlist family
(five reads + the one `PUT /bots/:id/tools` write, method- and path-pinned), device
attribution on that write (`phone:<device-id>`), and the host gate. The phone's
Hub ▸ Skills & plugins screen (browse + per-bot toggles) shipped against them.
HW-1…HW-8 remain the table above; HW-9…HW-19 remain in `docs/VAULT_PLAN.md` §12.

**Chat UX extension (2026-12-13):** the chat-ux loop (contract `docs/CHAT_UX_PLAN.md`
rev 1) added **NO HW items — zero host changes** (locked decision D-CU-17: phone-only
territory; every route/field/SSE event it needed already existed). The numbering split
stands exactly as above: HW-1…HW-8 in this §7 table, HW-9…HW-19 in `docs/VAULT_PLAN.md`
§12, HW-20…HW-22 in `docs/SKILLS_PHONE_PLAN.md` §9; nothing was renumbered and no
future loop may file new host work under those ranges retroactively.

---

## 8. Roadmap

Sizes: **S** ≤ half a day · **M** 1–2 days · **L** 3–5 days of focused engineering. Each phase ships as one release and is independently valuable.

### Phase R0 — Stabilise → v0.5.0

Removes all eight P0s and 20 of the 44 P1s. Several later items depend on it: nothing about the working state can even be verified until the composer stops swallowing the screen.

| ID | Work item | Size | Closes |
|---|---|---|---|
| R0-01 | Composer relayout: one input row; horizontally scrolling options row; queue and steer affordances | S | WORK-02, COMP-02, COMP-03, COMP-04, COMP-12, COMP-14 |
| R0-02 | Insets and keyboard: edge-to-edge, `imePadding`, IME send action, bottom bar hides while typing | S | COMP-01, COMP-10, VIS-07 |
| R0-03 | Intent routing: one parser, `onNewIntent`, item deep links, shortcuts | M | APPREQ-01, NAV-04, NAV-07, NAV-09, NTF-01 |
| R0-04 | Navigation shell: Back returns instead of exiting; screens keep their state | M | NAV-02, NAV-03, COMP-05 |
| R0-05 | Send pipeline: instant acknowledgment, retry on failure, run state per session, recover after disconnect | M | WORK-03, WORK-06, COMP-06, WORK-08 |
| R0-06 | Scroll: follow the end only when at the bottom; "new messages" chip | S | WORK-01 |
| R0-07 | Widget contract fix: `title`, `items`, type inference, malformed fallback | S | RICH-01, RICH-02, RICH-04 |
| R0-08 | Remote clicks mapped to the fitted picture; full error text with Retry | S | REM-01, REM-07 |
| R0-09 | Approval guards: in-flight lock, hold-to-confirm for Always, ticking expiry | S | APPR-04, APPR-05, APPR-08 |
| R0-10 | Service and icons: `specialUse` + `onTimeout`, single collector, launcher and notification icons | M | NTF-02, NTF-04, VIS-01, ENG-05 |
| R0-11 | Offline banner on every screen; real error states with Retry | M | STAT-01, TASK-06 |
| R0-12 | Hygiene: JSON nulls, main-thread I/O, labelled Stop and attach, basic semantics, outline contrast | S | ENG-02, COMP-11, COMP-13, FILE-02, FILE-06, A11Y-01, A11Y-02, VIS-03 |
| R0-13 | Reopen the last conversation on start; result notifications open their conversation | S | SESS-07, NTF-01 |

**Progress.** The v0.4.1 hotfix (2026-12-04) already delivered the core of this phase: all eight P0s, plus COMP-03, COMP-05, COMP-11, NAV-04, NAV-07, NAV-09, RICH-04, RICH-05, APPR-05, APPR-08, A11Y-01, SESS-04, SESS-07 and most of CHAT-04. What remains in R0: Back returning instead of exiting and per-tab state (R0-04), instant send acknowledgment with per-session run state (R0-05), the "new messages" chip (R0-06), task and routine deep links (R0-03), hold-to-confirm (R0-09, after D-06), the service type and icons (R0-10), the offline banner and real error states (R0-11), and the rest of R0-12.

### Phase R1 — Chat parity with the desktop → v0.6.0

The desktop's chat on the phone. This phase also delivers owner requirement REQ-01: the mascot as the chat character (R1-11, built together with R1-01 so the avatar is the real mascot from its first appearance).

| ID | Work item | Size | Closes |
|---|---|---|---|
| R1-01 | Transcript layout: assistant groups with the mascot avatar (R1-11), coral user bubbles, date separators, run summaries, failure and stop rows | L | CHAT-01, CHAT-02, CHAT-04, SESS-04, SESS-05, WORK-09 |
| R1-02 | Markdown kit: code blocks, tables, links, images, copy and selection, streaming cursor | L | CHAT-05, CHAT-07, CHAT-08, CHAT-09, CHAT-14, CHAT-16, WORK-05, A11Y-04 |
| R1-03 | Widget kit: all seven types, detail sheets, Buy flow, lightbox | L | RICH-03, RICH-05, RICH-06, RICH-07, RICH-08 |
| R1-04 | Model sheet with provider groups and search | M | COMP-08 |
| R1-05 | Chats drawer: search, grouping by date, active highlight | M | SESS-01 |
| R1-06 | Welcome screen: large mascot, greeting, suggestions | S | CHAT-10 |
| R1-07 | Complete SSE handling: queued messages, notify, errors in chat | M | CHAT-11, CHAT-12, CHAT-13, HOST-01, HOST-05 |
| R1-08 | Streaming performance: parse once, throttle deltas | M | CHAT-06, ENG-03 |
| R1-09 | Tool chip rows between segments | M | Foundation for the run card (phase R2) |
| R1-10 | Theme roles, layered surfaces, type scale | M | VIS-04, VIS-05, VIS-06, CHAT-15 |
| R1-11 | **Mascot as the chat character (owner requirement REQ-01):** the desktop drawing ported to Compose with seven moods; the avatar beside every assistant group; a large pose on the welcome screen; alert look while a decision waits; replaces the coral tile on the pairing and status screens | M | VIS-02 |

### Phase R2 — Working and deciding → v0.7.0

| ID | Work item | Size | Closes |
|---|---|---|---|
| R2-01 | `RunStore` and the run card: action phrases, steps, elapsed, screenshot, reassurance | L | WORK-04, WORK-10 |
| R2-02 | Composer while running: Queue and Send now | S | COMP-03, COMP-04 (final) |
| R2-03 | Reasoning peek | S | WORK-07 |
| R2-04 | Decision cards v2: key facts, exact arguments, paused state, trail, history; Needs-you pill and sheet | L | APPR-02, APPR-03, APPR-06, APPR-07, APPR-09, APPR-10, APPR-12, HOST-06, HOST-07 |
| R2-05 | Autonomy awareness and Pause everything | M | STAT-02 |
| R2-06 | Notification rules and the working-state notification | M | WORK-11, NTF-03, NTF-05, NTF-07 |
| R2-07 | Reconnect reconciliation | S | WORK-08 (final) |
| R2-08 | Mascot in the run card: mood changes on each step, decision, finish and failure; tap toggles details. Haptics across the app | S | A11Y-05 |

### Phase R3 — Command centre → v0.8.0

| ID | Work item | Size | Closes |
|---|---|---|---|
| R3-01 | Navigation to Chat · Tasks · Hub; global status bar; icons and badges | M | NAV-01, NAV-05, NAV-06, NAV-08, APPR-11, A11Y-03 |
| R3-02 | Tasks v2: segments, filters, live updates, timeline rows, Stop run, take-control round trip | L | TASK-02, TASK-03, TASK-04, TASK-08 |
| R3-03 | Activity log v2 | M | TASK-01, TASK-05, TASK-07 |
| R3-04 | Routines v2: history, briefing, edit, delete | M | AUTO-01, AUTO-02, AUTO-03 |
| R3-05 | Coding v2: projects and folder browser, model, progress | M | AUTO-04 |
| R3-06 | Hub: Laptop, Settings, About | M | STAT-03, STAT-04, STAT-05, HOST-04 |
| R3-07 | Bot switcher; session rename and delete | M | SESS-02, SESS-03, HOST-03 |
| R3-08 | Permission chip replacing "Do anything" | M | COMP-07, HOST-02 |

### Phase R4 — Remote and files → v0.9.0

| ID | Work item | Size | Closes |
|---|---|---|---|
| R4-01 | Remote v2: zoom, trackpad mode, landscape, feedback, keyboard, frame stream | L | REM-02, REM-03, REM-04, REM-05, REM-06, ENG-04 |
| R4-02 | Files and attachments: lazy PDF pages, office previews, deliverables card, removable attachment chips | M | FILE-01, FILE-03, FILE-04, COMP-09 |

### Phase R5 — Platform and delight → v1.0.0

| ID | Work item | Size | Closes |
|---|---|---|---|
| R5-01 | Brand pack: adaptive, monochrome and splash icons | S | VIS-01 (full) |
| R5-02 | Accessibility pass: full semantics, headings, live regions, font-scale review | M | A11Y-02 (full) |
| R5-03 | Build performance: R8, shrinking, baseline profile | S | ENG-01 |
| R5-04 | Entry points: shortcuts, Quick Settings tile, permission timing | M | NTF-06 |
| R5-05 | Owner-gated additions: voice dictation (D-01), share-in (D-02), home-screen widget (D-03), inline notification actions (D-04), offline cache (D-05), biometric option (D-06) | S–M each | SESS-06, FILE-05 |
| R5-06 | Documentation and release notes | S | — |

**Coverage:** checked by script — all 138 audit findings are assigned to a work item above. The only exception is HOST-08 (a note for the trust model, no UI change). By phase of first closure: R0 45 findings (all 8 P0), R1 34, R2 18, R3 26, R4 10, R5 4.

**Total size:** 16 S · 24 M · 7 L, plus the six owner-gated items in R5-05.

### Phase V — Full-gap verification (sprint 13) → release gate

Owner-ordered (2026-12-05): after R5 ships, before the final report, prove the whole plan
landed — technically and in the emulator UI — and that it feels like top-tier mobile UI/UX.
Two questions, both must end 100 % YES; every NO triggers root-cause → fix plan → fix rounds
through the canon loop (implementer → verifier until `ISSUES: none`).

**Model assignment (owner-ordered, THIS SPRINT ONLY):** the investigation and fix-plan
writing run on **GLM-5.4** (the `canon-analyst` role); fixes run on **glm-5.3-flash**
(`canon-implementer`); verification stays with `canon-verifier`. Exclusive to sprint 13 —
the analyst role retires when this phase closes.

**V-1 — Finding-by-finding cross-check (1 : 1 against the audit).**

Instructions:

1. Generate the gap matrix by script, not by hand: every finding ID in
   `docs/MOBILE_UX_AUDIT.md` (all 138 + REQ-01) becomes a row with columns
   `finding · phase · shipped evidence · verdict (YES / PARTIAL / NO)`. Pre-fill the
   evidence column from the sprint verification records (`.state/sprint-*-verification.md`)
   and the codebase (file:line), then re-open the app and confirm each YES live where the
   finding is user-visible.
2. Walk every screen on the emulator (Chat, Tasks, Hub + each Hub sub-screen, decision
   sheet, run card during a real browsing run, Remote, notifications shade) at 1.0× and
   1.3× font scale, plus one 320 dp pass, confirming the visible findings live.
3. Re-check every **named partial / deferred / carried** item recorded across the
   verification files (e.g. places save-button pending HW-4, alert partials pending a real
   card, NTF-05 in-app toggles, summary-chip steps/asks): each must now be YES, or carry an
   explicit owner-signed deferral with its reason.
4. Technical leg: for each finding, one file:line proof or test name. The audit's own
   evidence pointers (e.g. `ChatScreen:450`) must not match the old defect any more.

Acceptance:

- 138/138 findings + REQ-01 verdict YES with evidence paths; zero PARTIAL, zero NO — or the
  NOs are fixed in this phase and re-verified to YES.
- HOST-08 (trust-model note) is the only allowed exception, as declared in the audit.
- The gap matrix is committed to `.state/` with the run's evidence.

**V-2 — Top-UI/UX quality pass ("does it look and feel top-tier?").**

Instructions — judge the shipped app against the plan's own design system (§4–5) and the
benchmark behaviour (§7), screen by screen, not against good intentions:

1. **Design-system conformance**: colours/roles, radii, tails, type scale, chips, cards and
   sheets match §5 token-for-token on every screen (screenshot diff against the wireframes
   in §4); no raw-colour leftovers, no mixed styles.
2. **Motion and feedback**: every tap gives feedback ≤ 150 ms; the mascot obeys the
   one-animated-mascot rule; animations stop off-screen/background; haptics fire on send,
   stop, approve, deny and hold.
3. **Empty, error and edge states**: every screen has a designed empty state, an error
   state with Retry, and sane behaviour offline (banner) — no dead ends at any font scale
   or width.
4. **Consistency**: same gesture means the same thing everywhere; no screen invents a
   pattern another screen doesn't use; wording follows one voice (Buddy first-person for
   status lines).
5. **Benchmark spot-checks**: the run card narrates in words; decisions state what, where,
   how much before approval; results are readable at a glance; nothing requires leaving the
   app for a core flow.
6. **Performance and smoothness**: `gfxinfo` clean during a 2 000-token reply and a
   1 200-message transcript fling; cold start under 1.5 s; no jank from the mascot.

Acceptance:

- Every screen passes a written screen-by-screen checklist (kept in `.state/`) with zero
  open MEDIUM+ UX findings; LOW findings are fixed or owner-waived with a reason.
- Two independent passes agree: the verifier's live walkthrough AND one fresh cold-read of
  the screens against this checklist (no self-grading).
- The known benchmark comparisons (Grok Bot / Muse patterns in audit §7.2) are each either
  met or recorded as owner-deferred.

**V-3 — Process and deliverables.**

- Fix rounds follow the standing loop: gap/UX findings → implementer → verifier until
  `ISSUES: none`; each round recorded in `.state/sprint-13-verification.md`.
- A regression sweep runs after every fix round (the sprint 1–12 acceptance nets).
- Deliverables before the final report: the gap matrix, the UX checklist, the updated
  fix-status block in `docs/MOBILE_UX_AUDIT.md`, and release notes covering R0 → V.
- Duration guidance: the cross-check leg is ~1 day, the UX pass ~1 day; fix rounds are
  unbounded until both acceptances are 100 % YES.

---

## 9. Verification

| Layer | Method |
|---|---|
| Device matrix | Emulator at 320 × 640 dp (API 35) as the stress case and a 411 × 892 dp profile matching the Galaxy S24; font scale 1.0× / 1.3× / 2.0×; the owner's phone for sign-off |
| Unit tests (JVM) | Intent parser, widget inference, run state machine, tool-name humaniser |
| Host tests | `pnpm --filter @botbuddy/host test` extended for each host change |
| Regression checks | The six reproductions in audit §6 become scripted checks; each must pass after its phase |
| Visual review | Screenshots compared against the wireframes at the end of each phase, stored under `docs/assets/` |
| Accessibility | Semantics dump shows a label for every interactive node; TalkBack pass on chat, decision card and composer |
| Mascot (REQ-01) | Each mood at 28, 32 and 96 dp screenshotted beside the desktop's rendering; no animation frames from history avatars while scrolling (`dumpsys gfxinfo`); animation stops with system animations off and in the background |
| Performance | `dumpsys gfxinfo` or Macrobenchmark during a long streamed reply; cold-start timing |
| Background | Soak test: app backgrounded for several hours across network changes and a laptop sleep cycle; the link must recover and a test approval must still arrive |
| Security | From a phone token, `/internal/*`, `/vault/*` and non-approved `/settings/*` still return 403/404 after each allowlist change |

---

## 10. Risks

| Risk | Impact | Mitigation |
|---|---|---|
| Compose upgrade breaks the build | Delays R1 | Time-boxed evaluation in R0; the current renderer stays workable through custom components |
| The navigation change feels unfamiliar | Owner discomfort | D-07 sign-off before R3; Approvals remains one tap from anywhere from R0 onward |
| `specialUse` service type | Only relevant to store distribution; this app is sideloaded | Declared and documented; a "Stay connected" toggle keeps the user in control |
| Allowlist additions widen the attack surface | Security | Limited to the listed endpoints; owner review (HW-4); security check after each change |
| Remote control feels sluggish over a relayed Tailscale path | Poor control experience | Single frame stream (HW-5); quality selector; connection diagnostics on the Laptop screen |
| Mascot animations cost battery | Drain | One animated mascot per screen, only while visible and only while its mood is active; still frames in history and in notifications |
| Scope creep | Delay | Phases ship independently; R0 alone removes every P0 |

---

## 11. What happens first

1. **R0**, in the listed order. R0-01 and R0-06 together fix the complaint that started this work: the composer stops growing and the working state is actually on screen. The v0.4.1 hotfix has shipped that core (see the progress note under Phase R0); the remaining R0 items come next.
2. **Owner requirement REQ-01** — the mascot as the chat character — is delivered at the start of R1, together with the grouped transcript (v0.6.0). If the owner wants the character sooner, the drawing and a first placement in the current transcript can be pulled into v0.5.0; the grouped layout then reuses it.
3. Decisions needed before later phases: **D-06** (hold-to-confirm) for R0-09; **D-07** and **D-08** before R3; **D-01** to **D-05** before R5.
4. Desktop follow-ups, small and independent: show arguments on approval cards, stop force-scrolling, wire or remove "Do anything".

---

*Audit findings, evidence and sources: [`MOBILE_UX_AUDIT.md`](./MOBILE_UX_AUDIT.md).*
