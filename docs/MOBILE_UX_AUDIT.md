# Bot Buddy for Android — UI/UX Audit

**What this is:** a critical analysis of the Android thin client against the desktop chat interface, plus a sweep of how leading mobile autonomous-agent apps are designed, listing every area that needs improvement.

- **Audited:** `apps/mobile` v0.4.0 (versionCode 4) · desktop renderer in `apps/desktop` · host contract in `apps/host`
- **Date:** 2026-12-04
- **Companion:** [`MOBILE_UX_PLAN.md`](./MOBILE_UX_PLAN.md) — the target design and the phased roadmap that fixes every finding below (each finding carries a `R0`–`R5` phase reference).
- **Fix status:** all eight P0s and a first batch of P1s are closed in the **v0.4.1 hotfix** — see *Fix status* in section 1. The findings tables remain the baseline record of v0.4.0.
- **Owner requirement REQ-01** (2026-12-04): the desktop mascot is the character the owner chats with, visible in the chat — recorded in section 1. It moves VIS-02 to phase R1.
- **Phase V final (sprint 13, 2026-12-05):** the R0–R5 roadmap shipped through twelve verified sprints (v0.4.1 → v1.0.0), then a full-gap verification (script-generated matrix over all 138 findings + REQ-01, a live screen-by-screen UX pass, and a 47-item fix plan in three rounds) re-verified the FINAL build: **every finding YES except HOST-08 (exempt trust-model note) and the explicitly owner-deferred rows** (SESS-06, FILE-05, STAT-04/HOST-04 writes, AUTO-03 free-text creation, NTF-05 in-app toggles, NTF-07 in-app categories, FILE-03 Excel/PowerPoint depth — each an owner decision recorded in the fix-plan register), and **zero open MEDIUM+ UX findings**. Details: `.state/sprint-13-gap-matrix.md`, `.state/sprint-13-ux-checklist.md`, `.state/sprint-13-fix-plan.md`, `.state/sprint-13-verification.md`.

---

## Contents

1. [Verdict](#1-verdict)
2. [How this audit was done](#2-how-this-audit-was-done)
3. [What "never leave the app" requires](#3-what-never-leave-the-app-requires)
4. [Desktop → phone parity scorecard](#4-desktop--phone-parity-scorecard)
5. [Findings by area](#5-findings-by-area)
6. [Reproduced defects](#6-reproduced-defects)
7. [Benchmark: how leading mobile agents do it](#7-benchmark-how-leading-mobile-agents-do-it)
8. [Where the phone already leads](#8-where-the-phone-already-leads)
9. [Desktop gaps the phone should not inherit](#9-desktop-gaps-the-phone-should-not-inherit)
10. [Decisions for the owner](#10-decisions-for-the-owner)
11. [Sources](#11-sources)

---

## 1. Verdict

The Android app works as a remote control — pairing, streaming chat, approvals, uploads, remote desktop and in-app updates all function end to end — but as an interface it is a **prototype**, not a product. Of 48 desktop chat-and-control capabilities checked, **12 are fully carried over, 15 partly, and 21 are missing**. None of the desktop's seven interactive widgets works correctly on the phone. The things that make the desktop feel like Bot Buddy — the mascot, coral user bubbles, the live activity strip, approval cards inside the chat, wide readable tables, the welcome screen — are all absent.

The specific complaint that triggered this audit ("no indication that it's thinking or working") is not a missing spinner. It has four stacked causes — the first was reproduced live, the rest are read directly from the code:

1. **The composer swallows the screen the moment a run starts.** While Buddy works, a "Stop & redirect" button gets zero width, wraps to one character per line, and stretches the composer from 126 dp to about 410 dp. The message list is squeezed to a 16 px strip, so the working indicator is pushed off-screen for the entire run.
2. **Auto-scroll aims at the wrong item.** The list scrolls to the *last message*, but the working indicator is the item *after* it. By code analysis it also aligns to that message's top rather than its end, so a streaming reply taller than the screen would hide its own newest text (this second effect cannot be observed on the emulator until the composer is fixed, because the list is squeezed to nothing).
3. **Nothing acknowledges a send until the server's event arrives.** There is no optimistic state between tapping Send and the `run.started` event; if the live link happens to be reconnecting, there is no indicator at all.
4. **What indicator exists says almost nothing:** three small dots and a raw tool name ("mcp__botbuddy-browser__read_page · 12s").

Beyond that, the audit found **138 findings: 8 at P0, 44 at P1, 61 at P2, 25 at P3.** The eight P0s:

| # | ID | P0 defect | User-visible effect |
|---|---|---|---|
| 1 | WORK-01 | Working indicator sits below the visible area | You cannot tell that Buddy is working |
| 2 | WORK-02 | Composer balloons while a run is active | Message list collapses to a strip; nothing can be sent while Buddy works |
| 3 | COMP-01 | Keyboard insets never handled | Keyboard covers the attach/model row and bottom bar; composer at risk on taller phones |
| 4 | COMP-02 | Second composer row overflows on narrow screens | "Stop & redirect" invisible, "Do anything" breaks mid-word |
| 5 | RICH-01 | Product widget reads the wrong field | Shopping cards show prices with blank names (your screenshot) |
| 6 | RICH-02 | Chips widget reads the wrong shape | Renders as an empty card |
| 7 | APPREQ-01 | Approval notification tap is ignored when the app is open | "Approval needed" → tap → nothing happens |
| 8 | REM-01 | Remote clicks mapped to the wrong place | Taps on the remote desktop land offset — on your real laptop |

WORK-02 and COMP-02 share one root cause (the overflowing row) and are fixed together.

**Severity scale used throughout**

| Level | Meaning |
|---|---|
| **P0** | Breaks a core flow or is unsafe: working state invisible, cannot input, cannot reach an approval, wrong clicks on the laptop |
| **P1** | Major gap versus the desktop or versus basic mobile expectations: loses user data, hides state, blocks a capability |
| **P2** | Polish, consistency, resilience: weak empty/error states, missing affordances the desktop has |
| **P3** | Hygiene and engineering quality |

### Fix status — v0.4.1 hotfix (2026-12-04)

The eight P0s turned out to be small, unambiguous defects, so they were fixed ahead of the larger redesign. The build is staged as `botbuddy-5-0.4.1.apk`; on the phone install it via **More ▸ Status ▸ Check for update**. "Live" means reproduced before and confirmed after on the emulator against the real host.

| ID | Fixed in v0.4.1 | Verification |
|---|---|---|
| WORK-01 | Scrolling follows the true end — the working row, then the newest line of a streaming reply — and stops when the owner scrolls up to read | Live |
| WORK-02, COMP-02 | The options row scrolls sideways as one line; the composer keeps its height while Buddy works | Live |
| COMP-01 | The shell shrinks to the room above the keyboard; the bottom bar steps aside while typing | Live on the emulator (Android 15); to be confirmed on the phone |
| COMP-03 | Typing during a run turns the button into Queue, and the queued message is answered | Live |
| COMP-05 | The draft survives tab switches | Live |
| RICH-01 | Product names read from `title` | Live, on the owner's own shopping session |
| RICH-02 | Chips render as buttons; widget type inference added | Live |
| RICH-04 | A malformed widget stays visible as text instead of vanishing | Code |
| RICH-05 | Link-widget URL is tappable | Code |
| APPREQ-01 | Notification and shortcut intents are handled while the app is open; approvals open the Approvals screen | Live |
| NAV-04 | The "New chat" shortcut works | Live |
| NAV-09, NTF-01 | A result notification carries its conversation and opens it (links for tasks and routines are still to do) | Live |
| NAV-07 | A deep link is not replayed on rotation; the current tab is restored | Code |
| REM-01 | Clicks map through the letter-boxed picture | Code only — deliberately not exercised, because it would click on the live desktop |
| APPR-05 | One decision in flight at a time | Code |
| APPR-08 | Expiry counts down | Code |
| COMP-11, A11Y-01 | Attach control is an icon with a label; the Stop button is labelled | Live |
| SESS-04 | A new chat no longer carries the draft over | Live |
| SESS-07 | The app reopens the last conversation after a restart | Live |
| CHAT-04 | Mostly closed — no more forced scrolling; the "new messages" chip is still to do (R0-06) | Live |

**Still open from R0:** Back exits sub-screens (NAV-02), other per-tab state (NAV-03), a failed send loses its text (COMP-06), send acknowledgment and per-session run state (WORK-03, WORK-06, WORK-08), the six-hour link limit (NTF-02), the collector leak (NTF-04), icons (VIS-01), outline contrast (VIS-03), the offline banner (STAT-01), swallowed errors (TASK-06), JSON `null` text (ENG-02), and hold-to-confirm on "Always allow" (APPR-04, decision D-06).

### Owner requirements recorded after the first pass

Stated by the owner on 2026-12-04, after the first version of the audit and the plan. A requirement is not a defect: nothing is broken, but the design must include it. Both documents now carry it.

| ID | Requirement | What it changes |
|---|---|---|
| REQ-01 | "I want to add the bot mascot from the desktop as a character also in the app version. I want to be able to see it in the chat as the character I'm chatting with." | VIS-02 moves from phase R2 to **R1** and grows: the desktop's drawing is ported as it is (the phone's tile is a different drawing), the mascot sits beside Buddy's replies as it does on the desktop (one per reply group), it greets the owner on the welcome screen, and it has moods for listening, speaking, waiting, success, failure and offline. Plan: §4.1, §5.4 and work item R1-11 |

---

## 2. How this audit was done

Four parallel read-only audits were run against the repository, then their claims were verified by hand:

| Audit | Coverage |
|---|---|
| Desktop UI inventory | Every element and interaction in `apps/desktop` (7 files, ~4,300 lines), with the host endpoint and SSE event behind each |
| Host ↔ client parity | Every host route, the tailnet allowlist, every SSE event, and which client handles what |
| Code quality review | All 20 Kotlin files, manifest and resources against Compose, Material 3 and accessibility guidance; WCAG contrast computed for every text/background pair |
| External research | 22 web searches on Grok Bot, Meta Muse, ChatGPT Agent, Claude, Perplexity, Gemini, Manus and platform guidance |

**Verification on top of the audits.** Claims were not accepted from code reading alone where they could be tested:

- A live emulator (Android 15 / API 35, 320 × 640 dp) running v0.4.0 against the real host was driven through every screen and through five defect reproductions (a sixth reproduction comes from the owner's own phone screenshot) — section 6.
- The desktop window was captured for the side-by-side comparison.
- The three most load-bearing research sources (Meta's Muse announcement, the Muse review, the Grok Bot mobile write-up) and the two Android platform rules cited (foreground-service timeouts, edge-to-edge) were re-fetched and confirmed.

**Caveats**

- The emulator is 320 dp wide; the owner's Galaxy S24 is about 406 dp. Width-dependent failures are worst cases on the emulator. Where a finding depends on width, the document says how it behaves on the phone (by calculation from the owner's screenshot where possible).
- TalkBack was not run (accessibility findings are from code and semantics tree), and no performance profiling was done (performance findings are from code structure).
- Two audit conclusions were corrected by the verification pass and are **not** relied on: the code auditor's rating of markdown widget handling as good (it is not — see §5.4), and the code auditor's claim that the desktop shows approval arguments (it does not — neither client does; see §9).

---

## 3. What "never leave the app" requires

The goal is that any task can be started, watched, decided, steered and reviewed from the phone. That decomposes into six jobs. Each is rated for the phone today.

| Job | What the owner needs | Phone today | Verdict |
|---|---|---|---|
| **Command** | Say what to do, with context: text, photos, files, links, voice | Text, photo, camera, file. No voice, no share-in, no link previews | ◐ Partial |
| **Observe** | Always know: is it working, on what, for how long, what has it done | Invisible in practice (P0); when visible, a raw tool name | ✗ Fails |
| **Decide** | See what Buddy wants to do, with enough detail to judge, and approve/deny in two taps | Cards exist, but no arguments shown, nothing in chat, notification tap broken | ◐ Partial |
| **Intervene** | Stop, steer, queue, take over, pause everything — from any screen | Stop exists in two places; steer is invisible; queue unreachable; take-over is two menus deep | ◐ Partial |
| **Review** | Find results, files, and a readable record of what was done | File chips and PDF/image preview work; no deliverables summary; activity is raw rows | ◐ Partial |
| **Configure** | Model, routines, connection, updates, trust settings | Model per send, presets, update check, unpair | ◐ Partial |

The single biggest gap is **Observe**. For an agent that runs for minutes at a time on another machine, the interface's first job is to make invisible work visible. Today the phone does the opposite: it is quietest exactly when Buddy is busiest.

---

## 4. Desktop → phone parity scorecard

Status: ✅ carried over · ◐ partly carried over or broken · ❌ missing

### Chat and messages

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 1 | Reply split into segments at paragraph and tool boundaries | ✅ | Per `messageId`, same as desktop |
| 2 | Markdown: bold, lists, headings, quotes | ✅ | Since v0.4.0 |
| 3 | Markdown tables | ◐ | No horizontal scroll; columns crush |
| 4 | Code blocks: language label, copy button, collapse over 12 lines | ❌ | Plain wrapping monospace |
| 5 | Streaming cursor (▍) | ❌ | |
| 6 | "Working on it…" placeholder | ◐ | Only on reload, not live |
| 7 | Mascot avatar on every assistant row | ❌ | Owner requirement REQ-01 |
| 8 | Coral-gradient user bubble | ❌ | Grey on the phone |
| 9 | Copy message | ❌ | |
| 10 | Links open in browser | ✅ | |
| 11 | Images inside markdown | ❌ | Alt text only |
| 12 | `products` widget (carousel, detail sheet, Buy → confirm) | ❌ | Names blank |
| 13 | `places` widget (Confirm saves address) | ❌ | |
| 14 | `choice` widget | ◐ | Options work; prompt ignored |
| 15 | `chips` widget | ❌ | Empty card |
| 16 | `image` widget with lightbox | ❌ | |
| 17 | `link` preview card | ❌ | Non-tappable URL text |
| 18 | `order-status` stepper | ❌ | |
| 19 | Widget type inference + "unrecognized widget" fallback | ❌ | Malformed widgets vanish silently |

### Composer

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 20 | Send / Queue / Stop / Stop & redirect | ◐ | Queue unreachable; steer invisible |
| 21 | Model picker with provider groups and reasoning levels | ◐ | Flat list, ungrouped |
| 22 | "Do anything" elevation | ◐ | Cosmetic on **both** platforms |
| 23 | Attachments | ✅ | Phone-only feature |
| 24 | Composer grows with text | ✅ | Better than desktop (which scrolls internally) |

### Working state

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 25 | "Buddy is thinking…" in the header | ❌ | |
| 26 | Mascot "listening" glow | ❌ | Owner requirement REQ-01 |
| 27 | Activity peek strip above the composer | ◐ | Raw tool name; usually off-screen |
| 28 | Activity popup (last 8 events) | ❌ | Separate tab instead, ungrouped |

### Approvals

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 29 | Approval card: class badge, risk, origin, expiry | ✅ | Origin not shown |
| 30 | Allow once / Always allow / Deny | ✅ | Same policy |
| 31 | Approval dock inside the chat | ❌ | |
| 32 | Recent decision history | ❌ | |
| 33 | Notification opens the approvals | ◐ | Works only from a cold start |
| 34 | Pending count in navigation | ◐ | A dot replaces the icon letter |

### Sessions

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 35 | Session list and new chat | ✅ | Dropdown, capped at 12 |
| 36 | Active session indication | ◐ | Title only |

### Activity and tasks

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 37 | Activity feed rows | ◐ | Raw titles, no kind badges |
| 38 | Inline screenshots | ✅ | No zoom |
| 39 | Task list with status badges | ✅ | Done tasks listed first |
| 40 | Task timeline: per-run and per-approval rows | ❌ | Counts only |
| 41 | Take control / Resume on owner waits | ✅ | |

### Routines and coding

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 42 | Routine presets, pause/enable, run now | ✅ | |
| 43 | Routine meta: schedule, next run, unopened count | ◐ | Next run uncertain |
| 44 | Start a coding run | ◐ | No folder picker, no model select |

### System

| # | Desktop capability | Phone | Note |
|---|---|---|---|
| 45 | Connection status visible | ◐ | Status screen only |
| 46 | "Autonomy paused" banner | ❌ | |
| 47 | Welcome screen with suggestions | ❌ | |
| 48 | Mascot branding throughout | ◐ | Pairing and Status screens only — and a different drawing |

**Tally: 12 ✅ · 15 ◐ · 21 ❌.** Widgets: 0 of 7 fully carried over.

---

## 5. Findings by area

File references are abbreviated:

| Short name | Path |
|---|---|
| `ChatScreen` | `apps/mobile/app/src/main/java/com/botbuddy/mobile/ui/ChatScreen.kt` |
| `ChatStore` | `apps/mobile/app/src/main/java/com/botbuddy/mobile/data/ChatStore.kt` |
| `LiveConnection` | `apps/mobile/app/src/main/java/com/botbuddy/mobile/data/LiveConnection.kt` |
| `MainActivity` | `apps/mobile/app/src/main/java/com/botbuddy/mobile/MainActivity.kt` |
| `LiveService` | `apps/mobile/app/src/main/java/com/botbuddy/mobile/LiveService.kt` |
| `ApprovalsScreen`, `ActivityScreen`, `RemoteScreen`, `Theme`, `MarkdownText` | same `ui/` folder |
| `Manifest` | `apps/mobile/app/src/main/AndroidManifest.xml` |
| `App.tsx`, `widgets.tsx`, `Markdown.tsx`, `styles.css` | `apps/desktop/src/renderer/src/` |
| `server.ts`, `tailnet.ts`, `approvals.ts`, `runner.ts`, `store.ts` | `apps/host/src/` |

"Verified" in the Evidence column means it was reproduced on the emulator (section 6).

### 5.1 Working state and progress — the core complaint

The phone has one indicator: a row of three 6 dp dots and a line of small muted text, placed as the last list item. That is not enough for work that takes minutes, and three separate defects keep it off-screen.

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| WORK-01 | P0 | **Working indicator is below the fold.** Auto-scroll targets the last *message* (`messages.size - 1`); the indicator is the item after it. By analysis of the same call, it aligns to that message's top, so a streaming reply taller than the screen would also hide its newest text (not observable until WORK-02 is fixed) | `ChatScreen:227-229`, `:313-315` | R0 |
| WORK-02 | P0 | **Composer balloons during a run.** "Stop & redirect" is given zero width and wraps to one character per line; composer grows 126 → ~410 dp and the list is squeezed to 16 px | `ChatScreen:366-436`, `:431-435` · verified | R0 |
| WORK-03 | P1 | **No acknowledgment of a send.** The user bubble is added only after the POST returns; `running` is set only by the `run.started` event. If the live link is down, there is no indicator at all | `ChatScreen:256-257`, `ChatStore:83-88` | R0 |
| WORK-04 | P1 | **Indicator says nothing useful.** Raw tool name plus seconds, or "thinking…". No humanised action, step count, progress, or screenshot | `ChatScreen:489-521`, `ChatStore:38-47` | R2 |
| WORK-05 | P1 | **No distinction between waiting and streaming.** Desktop has a blinking cursor and a "Working on it…" bubble; phone has neither | `styles.css:432-437` vs `ChatScreen:459` | R1 |
| WORK-06 | P1 | **`running` is global, not per session.** Any run — a routine, a coding run, another bot — switches the chat into Stop mode; any `run.finished` switches it off | `ChatStore:83-88`, `:109-118` | R0 |
| WORK-07 | P1 | **Reasoning is thrown away.** The host streams `reasoning.delta` events; the phone discards them (so does the desktop) — free "thinking" content | `runner.ts:294`, `LiveConnection:127-138` | R2 |
| WORK-08 | P1 | **Disconnect mid-run leaves the UI stuck "working".** Only `run.finished` clears the state; the timer ticks up forever | `ChatStore:109-118` | R0 |
| WORK-09 | P2 | No run summary on completion (duration, steps, approvals) and no "stopped by you" marker | `ChatStore:109-118` | R1 |
| WORK-10 | P2 | No handling for dead air: a two-minute tool call shows nothing new | `ChatScreen:489-521` | R2 |
| WORK-11 | P2 | Nothing in the status bar while backgrounded ("Buddy is working · step 3"); the phone only notifies on finish | `LiveService:65-73` | R2 |

### 5.2 Chat transcript and message rendering

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| CHAT-01 | P1 | Every segment is a separate bubble with identical spacing and no avatar. Desktop groups them visually with a 28 px mascot per assistant row. The host already returns `runId` and `createdAt`, enough to group a turn. The avatar beside a group is the desktop's mascot (owner requirement REQ-01) | `ChatScreen:446-486`, `App.tsx:1198-1233`, `store.ts:360-373` | R1 |
| CHAT-02 | P1 | User bubbles are grey (`surfaceVariant`); on desktop they are coral gradient with dark text. The phone does not "look like the PC" | `ChatScreen:456`, `styles.css:400-428` | R1 |
| CHAT-04 | P1 | No timestamps or date separators; the message model carries no time field | `ChatStore:10-16` | R1 |
| CHAT-05 | P1 | No way to copy or select text: no long-press copy, no `SelectionContainer` | whole file | R1 |
| CHAT-06 | P1 | **Whole message re-parsed as markdown on every token.** `splitContent` and the markdown parser run on every recomposition with no memoisation — quadratic work over a reply, on the main thread | `ChatScreen:450`, `MarkdownText:19-54` | R1 |
| CHAT-07 | P2 | Code blocks wrap instead of scrolling; no language label, copy button, or collapse | `MarkdownText.kt` vs `Markdown.tsx:42-62` | R1 |
| CHAT-08 | P2 | Tables have no horizontal scroll; multi-column tables crush into unreadable cells | `MarkdownText.kt` | R1 |
| CHAT-09 | P2 | Images inside markdown render as alt text only (no image module installed) | `app/build.gradle.kts:68-69` | R1 |
| CHAT-10 | P2 | Empty chat shows one line of hint text; desktop shows the mascot, a capability line, and four one-tap suggestions | `ChatScreen:305-309`, `App.tsx:1175-1196` | R1 |
| CHAT-11 | P2 | "queued" badge can never appear: `/messages` omits the field and the `message.queued` event is ignored | `store.ts:360-373`, `LiveConnection:127-138` | R1 |
| CHAT-12 | P2 | Run errors are not shown in chat. A failed run looks like silence | `LiveConnection:127-138` | R1 |
| CHAT-13 | P2 | `notify` events (Buddy's own updates, e.g. "Order started") are ignored | `LiveConnection:127-138` | R1 |
| CHAT-14 | P3 | Placeholder detected by matching the literal string "Working on it…" | `ChatScreen:459` | R1 |
| CHAT-15 | P3 | Assistant bubbles capped at 340 dp; file chips limited to three and overflow on long paths | `ChatScreen:454`, `:474-481` | R1 |
| CHAT-16 | P2 | No streaming cursor at the end of growing text | `styles.css:432-437` | R1 |

### 5.3 Composer and input

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| COMP-01 | P0 | **Keyboard insets are never handled.** No `imePadding`, no edge-to-edge setup, no `windowSoftInputMode`. With target SDK 35 Android enforces edge-to-edge and the keyboard overlays the app. Verified: attach/model row and bottom bar hidden behind the keyboard. On a taller phone the composer sits lower and is at risk of being covered entirely — needs a check on the device | `MainActivity:128`, `ChatScreen:267`, `Manifest:16-18` · verified | R0 |
| COMP-02 | P0 | **Second composer row overflows on narrow screens.** Three text items compete for 288 dp; "Stop & redirect" gets zero width (invisible), "Do anything" breaks mid-word ("Do anythin g") | `ChatScreen:366-436` · verified | R0 |
| COMP-03 | P1 | **Queueing is unreachable.** While a run is active the Send button is replaced by Stop, yet the placeholder promises "Queued while Buddy works…" | `ChatScreen:345-364`, `:340` | R0 |
| COMP-04 | P1 | "Stop & redirect" (steer) is the only way to send during a run — and it is invisible on narrow screens. Calculated from the owner's screenshot: about 27 dp remain on the S24, so the label wraps to four or five lines and is unusable | `ChatScreen:431-435` | R0 |
| COMP-05 | P1 | **Draft is lost on every tab switch.** Composer state is plain `remember`; switching tabs disposes the screen | `ChatScreen:110`, `MainActivity:156-172` · verified | R0 |
| COMP-06 | P1 | **Failed send loses the text.** The composer is cleared before the network call; on error only a toast remains | `ChatScreen:234`, `:259-261` | R0 |
| COMP-07 | P1 | **"Do anything" does nothing.** The checkbox state is never sent to the host. The desktop has the same defect; the real elevation mechanism is the `scope: "task"` approval decision, which no client offers | `ChatScreen:112`, `:426-429`, `App.tsx:934-946`, `approvals.ts:178-180` | R3 |
| COMP-08 | P2 | Model picker is a flat dropdown of every model × reasoning level with no provider grouping; long labels overflow | `ChatScreen:400-425` vs `App.tsx:103-143` | R1 |
| COMP-09 | P2 | Attachments cannot be removed; chips show an emoji and 18 characters, no thumbnail or progress | `ChatScreen:320-334` | R4 |
| COMP-10 | P2 | No IME send action or keyboard options on the composer | `ChatScreen:336-343` | R0 |
| COMP-11 | P2 | Attach control is a raw emoji glyph (renders differently per phone; no accessibility label) | `ChatScreen:370` | R0 |
| COMP-12 | P3 | "Do anything" label wraps mid-word at narrow widths | `ChatScreen:428` · verified | R0 |
| COMP-13 | P3 | File-name lookup runs on the main thread | `ChatScreen:175-181`, `:187` | R0 |
| COMP-14 | P2 | Three controls do the same thing: Stop in the session bar, Stop in the composer, "Stop & redirect" | `ChatScreen:297-301`, `:345-354`, `:431-435` | R0 |

### 5.4 Rich content and widgets

The desktop defines seven widget types in `widgets.tsx:8-69`. The phone's `WidgetCard` (`ChatScreen:523-582`) was written against a different, assumed shape.

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| RICH-01 | P0 | **Products show prices with blank names.** Desktop items use `title`; the phone reads `name` | `ChatScreen:566-571` vs `widgets.tsx:8-17` · owner's screenshot | R0 |
| RICH-02 | P0 | **Chips render as an empty card.** Desktop shape is `{type:"chips", items:[…]}`; the phone looks for `chips` or `options` keys | `ChatScreen:544-548` vs `widgets.tsx:41` | R0 |
| RICH-03 | P1 | `places` (with Confirm → save address), `image` (with lightbox), `link` preview, and `order-status` are not implemented; they fall through to a generic title card | `ChatScreen:523-582` | R1 |
| RICH-04 | P1 | No type inference (desktop infers the type when the model omits it); malformed widget JSON silently vanishes instead of showing "unrecognized widget" | `ChatScreen:95`, `:100` vs `widgets.tsx:46-69` | R0 |
| RICH-05 | P1 | Link-widget URL is plain text with no click handler | `ChatScreen:576-578` | R1 |
| RICH-06 | P2 | No product images, detail sheet, About/Details rows, or Buy → confirm → "Order the…" flow | `widgets.tsx:133-242` | R1 |
| RICH-07 | P2 | `choice` ignores its `prompt` text | `ChatScreen:539-558` | R1 |
| RICH-08 | P3 | Widget cards capped at 300 dp, narrower than text bubbles | `ChatScreen:536` | R1 |

### 5.5 Approvals and human-in-the-loop

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| APPREQ-01 | P0 | **Tapping an approval notification does nothing while the app is open.** The intent carries a tab extra that is read only in `onCreate`; `onNewIntent` is not overridden | `MainActivity:51-74`, `LiveService:103-106` · verified | R0 |
| APPR-02 | P1 | **Approvals are invisible in the chat.** The chat never reads pending approvals; a run blocked on a decision looks hung. Desktop shows up to two cards above the composer | `ChatScreen` (no reference to approvals), `App.tsx:1252-1256` | R2 |
| APPR-03 | P1 | Cards show only the class code, tool name and one risk sentence. The host already sends redacted arguments (the command, recipient, path, amount) but the card does not render them | `ApprovalsScreen:107-142` | R2 |
| APPR-04 | P1 | "Always allow" is one unguarded tap, visually equal to the others, and it creates a standing rule | `ApprovalsScreen:135-139`, `approvals.ts:166-176` | R0 |
| APPR-05 | P1 | No in-flight guard: two taps send two decisions | `ApprovalsScreen:62-78` | R0 |
| APPR-06 | P1 | No decision history and no "you approved at 14:32" trail | `ApprovalsScreen:56-60` | R2 |
| APPR-07 | P2 | Three buttons in a fixed row overflow at large font scales | `ApprovalsScreen:135-139` | R2 |
| APPR-08 | P2 | Expiry is computed once and never ticks; no urgency cue as the 30-minute window closes | `ApprovalsScreen:144-152` | R0 |
| APPR-09 | P2 | The host waits only 80 seconds for a decision before denying the step as "pending"; a later approval resumes the run automatically. The phone says none of this | `approvals.ts:16`, `:95`, `:198` | R2 |
| APPR-10 | P2 | "Waits for you" versus "expires in N minutes" is a single text line with no visual difference | `ApprovalsScreen:129-133` | R2 |
| APPR-11 | P2 | Pending count is a dot that replaces the navigation icon letter; no number | `MainActivity:137-143` | R3 |
| APPR-12 | P3 | No haptic distinction between approve and deny | whole file | R2 |

### 5.6 Navigation and information architecture

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| NAV-01 | P1 | Bottom bar uses letter placeholders: "C · A · A · M". Two destinations share the same letter | `MainActivity:112`, `:136-149` | R3 |
| NAV-02 | P1 | **System Back exits the app** from every "More" sub-screen instead of returning to the previous screen | `MainActivity:156-172` · verified | R0 |
| NAV-03 | P1 | **Tab switches dispose screens**: draft, scroll position, loaded models and pending attachments are all lost | `MainActivity:156-172` · verified | R0 |
| NAV-04 | P1 | The "New chat" app shortcut fires an action the activity never handles; it only opens the app | `res/xml/shortcuts.xml:8-12`, `MainActivity:55` | R0 |
| NAV-05 | P2 | Approvals and Activity occupy two of four primary slots but are usually empty; Tasks, Routines, Coding, Remote and Status are two taps deep | `MainActivity:112` | R3 |
| NAV-06 | P2 | No global status: connection, running count and pending approvals are not visible across screens | `MainActivity:118` | R3 |
| NAV-07 | P3 | Deep-linked tab is re-applied on every activity recreation (rotation, process restore) | `MainActivity:55`, `:64` | R0 |
| NAV-08 | P3 | Sub-screens keep "More" highlighted with no back affordance; no predictive-back or transition animations | `MainActivity:134` | R3 |
| NAV-09 | P2 | Notification deep links carry only a tab name, never a specific approval, task or session | `LiveService:103-106` | R0 |

### 5.7 Sessions, history and context

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| SESS-01 | P1 | Session switcher is a dropdown capped at 12 titles — no times, previews or search | `ChatScreen:277-294` | R1 |
| SESS-02 | P2 | No rename, pin, delete or archive (the host has no routes for these either) | `server.ts:410-420` | R3 |
| SESS-03 | P2 | No bot switcher: the phone always drives the first bot | `ChatScreen:219-221` | R3 |
| SESS-04 | P2 | "New chat" gives no confirmation and silently carries the composer draft over | `ChatStore:77-81` | R1 |
| SESS-05 | P3 | The session bar looks like a message: grey text, no chevron, so the transcript opens with what reads as a user line | `ChatScreen:269-276` | R1 |
| SESS-06 | P2 | Nothing is readable offline: with no connection the transcript is empty (in-memory only, by the original interview decision) | `ChatStore` (no persistence) | R5 |
| SESS-07 | P1 | **Every cold start lands on an empty chat** — nothing remembers which conversation was open, so after Android restarts the app the owner must reopen it from the dropdown | Verified: force-stop and relaunch shows "New chat" | R0 |

### 5.8 Activity, tasks and background work

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| TASK-01 | P1 | Activity is a flat list of raw rows — "Tool: Bash", "Result: tool", full MCP tool names wrapping mid-word, timestamps overlapping titles. Not grouped by run | `ActivityScreen:75-109` | R3 |
| TASK-02 | P1 | Tasks lists 94 completed tasks first; no "active" or "waiting" view; no live updates (`task.updated` ignored) | `TasksScreen.kt`, `LiveConnection:127-138` | R3 |
| TASK-03 | P2 | Task timeline shows counts, not rows: no per-run status/model/time, no approval rows | `TasksScreen.kt` | R3 |
| TASK-04 | P2 | No way to stop one specific run (the host allows `POST /runs/:id/cancel` for phones; unused) | `server.ts:509` | R3 |
| TASK-05 | P2 | Screenshots in Activity have no tap-to-zoom | `ActivityScreen:118-127` | R3 |
| TASK-06 | P2 | Refresh only on tab entry, no pull-to-refresh; errors are swallowed, so an unreachable laptop shows "No tasks yet." | `TasksScreen.kt:62-70`, `RoutinesScreen.kt:44-49` | R0 |
| TASK-07 | P3 | Activity list items have no keys | `ActivityScreen:64` | R3 |
| TASK-08 | P2 | Routine runs and coding runs have no "work in progress" presence — only chat runs show anything | — | R3 |

### 5.9 Routines and coding

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| AUTO-01 | P2 | No run history or last result per routine (`GET /routines/:id/runs` is reachable from phones; unused by both clients) | `server.ts:1050` | R3 |
| AUTO-02 | P2 | `routine.started`, `routine.paused` and `routine.finished` are ignored by the stores; a briefing exists only as notification text | `LiveConnection:127-138` | R3 |
| AUTO-03 | P2 | Presets only; no create or edit although the host accepts `POST /routines` from phones | `server.ts:960` | R3 |
| AUTO-04 | P2 | Coding requires typing a Windows path blind (desktop has a folder picker); no recent projects, model select, or progress view | `CodingScreen.kt` vs `App.tsx:1484-1499` | R3 |

### 5.10 Notifications, background link and continuity

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| NTF-01 | P1 | Notifications never deep-link to the item that caused them | `LiveService:103-106` | R0 |
| NTF-02 | P1 | **The live link dies after six hours a day.** The permanent connection runs as a `dataSync` foreground service; for apps targeting Android 15 the system permits 6 hours per 24, then calls `onTimeout` (not implemented) and the service is killed. Approvals then stop reaching the phone | `Manifest:26-29`, `LiveService:36-44` | R0 |
| NTF-03 | P2 | "Buddy finished the task" fires even while the user is looking at the chat, and carries no snippet of the reply; failures give no reason | `LiveService:65-73` | R2 |
| NTF-04 | P2 | Every `onStartCommand` adds another event collector and every app open calls `startForegroundService`; collectors accumulate | `LiveService:36-44`, `MainActivity:62`, `:78` | R0 |
| NTF-05 | P3 | No notification for clarifying questions or owner waits other than approvals; `gmail.newMessage` ignored | `LiveService:46-89` | R2 |
| NTF-06 | P3 | Notification and battery-optimisation permissions are requested on first pairing, before the user has seen any value | `MainActivity:80-94` | R5 |
| NTF-07 | P3 | No per-category muting or quiet hours; results are never bundled | `LiveService:143-160` | R2 |

### 5.11 Remote GUI

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| REM-01 | P0 | **Clicks land in the wrong place.** Coordinates are computed against the container box, but the frame is letter-boxed inside it (`ContentScale.Fit`). A two-monitor desktop mirrors into a strip about 82 dp tall and every tap is offset | `RemoteScreen:117-137`, `:140-145` | R0 |
| REM-02 | P1 | No zoom or pan; targets on the laptop are two to three millimetres on the phone | `RemoteScreen:140-145` | R4 |
| REM-03 | P1 | About 1.4 frames per second through repeated blocking POSTs; no tap feedback, so users tap twice | `RemoteScreen:65-81`, `:83-89` | R4 |
| REM-04 | P2 | "Two-finger drag = scroll" is documented but not implemented; scrolling is two buttons only | `RemoteScreen:50-53`, `:159-165` | R4 |
| REM-05 | P2 | Control row is overcrowded: "Keyboard" is clipped at 320 dp and the title wraps as "Remot e" next to a long error | `RemoteScreen:93-98`, `:159-165` | R4 |
| REM-06 | P2 | No landscape or full-screen mode, no trackpad mode; typing goes through a dialog instead of the keyboard | `RemoteScreen:168-191` | R4 |
| REM-07 | P3 | Frame width is fetched but unused (exactly what the click fix needs); errors are cut to 40 characters with no retry | `RemoteScreen:76`, `:95` | R0 |

### 5.12 Attachments, files and results

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| FILE-01 | P2 | PDF preview renders every page up front as full bitmaps; a long document exhausts memory | `FilePreview.kt:169-180` | R4 |
| FILE-02 | P2 | Save and share write files on the main thread | `FilePreview.kt:140-148` | R0 |
| FILE-03 | P2 | Word, Excel and PowerPoint files have no preview — only download/share, which pushes the user out of the app | `FilePreview.kt` | R4 |
| FILE-04 | P2 | No deliverables summary at the end of a run ("3 files created") | — | R4 |
| FILE-05 | P3 | No inbound share ("share this to Buddy"); excluded by the original interview, recommended for reconsideration | — | R5 |
| FILE-06 | P3 | Update download holds the whole APK in memory | `StatusScreen.kt:98`, `ApiClient.kt:125-136` | R0 |

### 5.13 Status, connection and trust

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| STAT-01 | P1 | **Offline is invisible outside the Status screen.** The connection state is collected in `MainActivity` but passed only to Status | `MainActivity:118` | R0 |
| STAT-02 | P1 | No awareness or control of autonomy pause: `autonomy.changed` is ignored; `POST /autonomy/pause` is allowed for phones but unused; the desktop kill switch has no phone equivalent | `LiveConnection:127-138`, `server.ts:768` | R2 |
| STAT-03 | P2 | Status shows a raw URL; no installed app version, no laptop power or lock state, no diagnostics | `StatusScreen.kt` | R3 |
| STAT-04 | P2 | Approval mode (Auto Review / Read only / Run everything) is neither visible nor changeable | `App.tsx:1616-1631` | R3 |
| STAT-05 | P3 | Unpair explanation is long and technical | `StatusScreen.kt` | R3 |

### 5.14 Branding, visual design and theming

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| VIS-01 | P1 | **No launcher icon is declared** — the phone shows the default system icon; shortcuts and notifications use generic platform icons | `Manifest:10-15`, `res/xml/shortcuts.xml:5`, `:16`, `LiveService:114`, `:135` | R0 |
| VIS-02 | P1 | **The mascot — the product's identity — is not the character the owner chats with.** It appears only on the pairing and status screens, it has no states, and it is not the desktop's drawing: a coral tile with two cyan dots, where the desktop draws a navy-headed robot with an antenna, cyan eyes, a coral smile and a body, and puts a 28 px copy beside every reply. **Owner requirement REQ-01** asks for that character in the chat; phase moved from R2 to R1 | `PairScreen.kt:165-178`; `App.tsx:64-74`, `:1200`; `styles.css:1041-1117` | R1 |
| VIS-03 | P2 | Outline colour fails contrast (#242B3A on #121620 = 1.28 : 1, needs 3 : 1): text-field borders and dividers are effectively invisible | `Theme:32` | R0 |
| VIS-04 | P2 | Nine screens import raw palette colours instead of theme roles | `ChatScreen:64-66` and others | R1 |
| VIS-05 | P2 | Flat cards: none of the desktop's depth (layered glows, panel gradients, 17/18 dp radii, bubble tails) | `styles.css:3-21`, `:400-428` | R1 |
| VIS-06 | P3 | Default Material typography; chat body at 14 sp is small for mobile reading | `Theme.kt` | R1 |
| VIS-07 | P3 | Status and navigation bar colours set through XML attributes Android 15 ignores | `res/values/styles.xml:3-7` | R0 |

### 5.15 Accessibility

Text contrast passes for every text/background pair (lowest 5.3 : 1). The failures are semantic.

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| A11Y-01 | P1 | The Stop button is an unlabelled coloured square — TalkBack users cannot stop a run | `ChatScreen:346-354` | R0 |
| A11Y-02 | P1 | No semantics anywhere: no live regions for streaming text or status, no headings, no state descriptions | whole app | R0 |
| A11Y-03 | P2 | Navigation icons are letters; expand/collapse state is not announced | `MainActivity:136-149`, `ActivityScreen:66-108` | R3 |
| A11Y-04 | P2 | Text cannot be selected | whole app | R1 |
| A11Y-05 | P3 | No haptics anywhere | whole app | R2 |

### 5.16 Performance and engineering quality

| ID | Sev | Finding | Evidence | Plan |
|---|---|---|---|---|
| ENG-01 | P2 | Release build is not minified or shrunk: 22.7 MB APK | `app/build.gradle.kts:40` | R5 |
| ENG-02 | P2 | JSON `null` values become the literal text "null" in chat and session titles (the approvals store has the fix; chat does not) | `ChatStore:55`, `:70` | R0 |
| ENG-03 | P3 | Per-token full list copy on every delta | `ChatStore:97-106` | R1 |
| ENG-04 | P3 | Remote loop allocates a new bitmap per frame with no reuse | `RemoteScreen:65-81` | R4 |
| ENG-05 | P3 | Unbounded `seenApprovals` set; dead code (`?: ""`, a tab constant nothing sends) | `LiveService:26`, `ChatStore:55`, `LiveService:181` | R0 |

### 5.17 Host and API gaps behind the UX gaps

Some fixes need host work. None of these is a bug in the host; they are missing surface.

| ID | Sev | Gap | Effect on the phone | Plan |
|---|---|---|---|---|
| HOST-01 | P1 | The phone ignores `message.queued`, `notify`, `autonomy.changed`, `gmail.newMessage`, `task.updated`, `routine.started`, `routine.paused` | Queued sends invisible, pause unknown, task status stale | R1 |
| HOST-02 | P1 | "Do anything" elevation is not wired to the chat endpoint | The control is a placebo on both clients | R3 |
| HOST-03 | P2 | No routes for session rename/delete, routine delete, folder browsing, laptop power state | Forces the owner to the desktop for these | R3 |
| HOST-04 | P2 | The tailnet allowlist blocks `POST /addresses` (needed for the places widget), approval-mode and default-model settings, tool permissions, skills, memory writes | Full parity impossible without host changes | R3 |
| HOST-05 | P2 | `/messages` omits `queued`; the first segment is the literal sentinel "Working on it…" | Clients string-match a placeholder | R1 |
| HOST-06 | P2 | 80-second decision window then late-approve resume needs explicit client states | See APPR-09 | R2 |
| HOST-07 | P3 | Approval payload has redacted args but no human-readable title | Cards need a verb phrase ("Pay 45,90 € to Boozt") | R2 |
| HOST-08 | P3 | Phone-origin marking relies on a client-supplied header rather than the authenticated device | Not a UX issue; noted for the trust model | — |

**Totals: 138 findings — 8 P0 · 44 P1 · 61 P2 · 25 P3.**

---

## 6. Reproduced defects

All reproductions were run on the emulator (Android 15, 320 × 640 dp) with v0.4.0 paired to the real host.

| # | Defect | Steps | Result | Evidence |
|---|---|---|---|---|
| 1 | Composer balloons while running (WORK-02, COMP-02) | Send "Reply with one short word"; capture at 0.4 s and 9 s | Composer 126 → 410 dp; message list 16 px; "Stop & redirect" absent from the view tree; "Do anything" 19 px wide | Images 2 |
| 2 | Keyboard covers controls (COMP-01) | Tap the composer | Keyboard overlays the attach/model row and the bottom navigation | Image 3 |
| 3 | Draft lost on tab switch (COMP-05) | Type "draft test"; open Approvals; return to Chat | Composer empty, placeholder shown | Images 4, 5 |
| 4 | Back exits the app (NAV-02) | More → Tasks; press Back | Foreground activity is the launcher | `dumpsys activity` |
| 5 | Notification tap ignored (APPREQ-01) | With the app open on Activity, deliver the approval intent exactly as the notification does | "Intent has been delivered to currently running top-most instance" — screen stays on Activity | `am start` output |
| 6 | Product names blank (RICH-01) | Owner's phone, any product card | Prices only | Code comparison; owner's screenshot |

![Chat, idle](assets/mobile-ux-audit/01-chat-idle.png)

*Image 1 — Chat at rest (320 dp emulator). Grey user bubbles, no avatars, letter navigation icons, session title that reads like a message.*

![Composer balloon during a run](assets/mobile-ux-audit/02-chat-running-composer-balloon.png)

*Image 2 — The same screen 0.4 s after Send, while Buddy is working. The composer fills two-thirds of the screen; the working indicator is in the 16 px strip under the title.*

![Keyboard covering the composer row](assets/mobile-ux-audit/03-keyboard-covers-composer.png)

*Image 3 — Keyboard open. The attach/model row and the bottom bar are behind it.*

![Draft typed](assets/mobile-ux-audit/04-draft-typed.png)

![Draft lost](assets/mobile-ux-audit/05-draft-lost-after-tab-switch.png)

*Images 4 and 5 — Before and after switching to Approvals and back.*

![Activity](assets/mobile-ux-audit/07-activity.png)

*Image 6 — Activity: raw tool rows, ungrouped, timestamps overlapping.*

![Remote](assets/mobile-ux-audit/11-remote.png)

*Image 7 — Remote: a two-monitor desktop mirrored into a strip about 82 dp tall, with the "Keyboard" control clipped at the right edge.*

Additional captures in `docs/assets/mobile-ux-audit/`: approvals (empty), More hub, routines, coding.

### After the v0.4.1 hotfix

The same situations, captured on the hotfix build.

![Working state visible, composer unchanged](assets/mobile-ux-audit/12-after-v0.4.1-working.png)

*Working: the composer keeps its height and "thinking…" sits directly under the message.*

![Keyboard with composer above it](assets/mobile-ux-audit/13-after-v0.4.1-keyboard.png)

*Keyboard open: the composer and its options row sit above the keyboard.*

![Product widget with names](assets/mobile-ux-audit/14-after-v0.4.1-products.png)

*The product widget from the owner's shopping session, now with names.*

![Chips widget](assets/mobile-ux-audit/15-after-v0.4.1-chips.png)

*Chips rendered as buttons, at the end of a long streamed reply.*

### Side by side: desktop versus phone

| Aspect | Desktop | Phone v0.4.0 |
|---|---|---|
| Assistant turn | 28 px mascot on every row; segments read as one reply | Bare cards, identical gaps; reads as separate messages |
| User message | Coral gradient bubble, dark text, tailed corner | Grey card |
| Working | "Buddy is thinking…" in the header; mascot glows; blinking cursor; "Working on it…" | Dots and a tool name, usually off-screen |
| Live activity | Peek strip above the composer with the latest tool; tap for the last eight | Nothing in chat |
| Approvals | Up to two cards above the composer | Separate tab only |
| Tables and code | Wide bubble, horizontal scroll, cyan header; code blocks with copy and collapse | Crushed tables; wrapping code |
| Navigation | Seven labelled items with icons; session list; bot card | "C · A · A · M" |
| Composer | "Tell Buddy what to do…", Send/Queue/Stop, model pill, "Do anything" | "Message Buddy…", Send or Stop, dropdown, checkbox that wraps |

---

## 7. Benchmark: how leading mobile agents do it

**About "Muse".** The product meant is almost certainly **Meta's Muse**, a personal AI agent announced on 8 September 2026 for iOS, Android and WhatsApp. It is the closest existing analogue to Bot Buddy: it books, e-mails, fills forms and shops on the user's behalf, keeps working after the app is closed, and asks before sensitive actions. Grok Bot (already the model for the desktop design — see `docs/GROK_BOT_TEARDOWN.md`) is the other close analogue. Both were benchmarked in detail.

### 7.1 Comparison

Entries summarise what each product does in each area, as reported by the research pass. ✔ marks sources re-fetched and confirmed for this audit.

| Product | Progress while working | Steering | Approvals | Results | Background and continuity |
|---|---|---|---|---|---|
| **Meta Muse** ✔ | Activity feed with tool-call lineage; "complete audit trail of everything it has done and plans to do" | Returns when it needs you | Checks before sends and purchases; separate gatekeeper agent | Library of documents and media | Keeps working after the app closes; animated avatar as the design signature |
| **Grok Bot mobile** ✔ | Shared view of the agent's computer | Take over, then "I'm done" to hand back | Card waits 5 minutes; approve later within the hour and it resumes; pre-grant by app; Ask / Never / Always | Routine run history | Desktop gets alerts first; phone only if unhandled for ~3 minutes; per-bot mute; dictation and voice as separate actions |
| **ChatGPT Agent** | On-screen narration of what it is doing | Interrupt, take over, stop and keep partial results; follow-ups without losing progress; progress summary on demand | Confirmations; Watch Mode for sends | Canvas, cards | Push on completion |
| **Claude Code (cloud)** | Real-time progress | Steer live while working | Per-command Allow Once / Always Allow | Results as reviewable change summaries | Parallel sessions |
| **Perplexity** | Named phases (interpret → search → read → write) with a live source count | Refine between steps | — | Numbered inline citations | — |
| **Gemini** | Works while you are away | Mid-task instructions | Pauses before purchase; per-task Always allow; spending cap | Receipts | Scheduled actions manager |
| **Manus** | Live "Manus's Computer" view | Intervene mid-task | Allow Once / Always Allow | Replayable sessions | Task list; cross-device resume |
| **Bot Buddy mobile (today)** | Dots plus a raw tool name, usually off-screen | Stop only; steer invisible; queue unreachable | Card with a risk sentence; no arguments; not in chat; notification tap broken | Plain bubbles; widgets broken | Live link dies after 6 h a day |

### 7.2 What the leaders do that Bot Buddy mobile does not

| Pattern | Exemplar | Bot Buddy mobile today | Findings |
|---|---|---|---|
| Say what you are doing, in words, as it happens | ChatGPT Agent, Muse | Raw tool name | WORK-04, TASK-01 |
| Keep a readable record of every step | Muse ("audit trail of done and planned") | Raw rows, ungrouped | TASK-01, TASK-03, AUTO-01 |
| Keep working after the app closes, and come back | Muse, Grok Bot | Works, but the link dies after 6 h | NTF-02 |
| Approvals wait long enough, and resume when approved late | Grok Bot: 5-minute card, 1-hour resume window | 80-second window, unexplained | APPR-09 |
| Show what will happen before it does | Muse, Claude Code | One risk sentence | APPR-03 |
| Scope "always allow" narrowly | Gemini, Manus, Grok Bot | Global standing rule, one tap | APPR-04 |
| Take over as a round trip: take control → "I'm done" | Grok Bot | Take control exists only inside task timelines; no hand-back ritual | TASK-03, REM-02 |
| One notification for what needs you; none for what does not | NN/g, Grok Bot's 3-minute fallback | Finish notifications while you are watching; duplicates the desktop toast | NTF-03, NTF-07 |
| Every notification opens the exact thing | ChatGPT | Tab name only, and ignored when open | APPREQ-01, NTF-01 |
| Dictation and voice as first-class inputs | Grok Bot | Not available | Decision D-01 |
| Accept input from outside the app (share sheet) | Gemini, ChatGPT | Not available | Decision D-02 |
| Deliverables outlive the chat | Muse Library | Files are chips in the transcript | FILE-04 |
| A living character that shows state | Muse's avatar; Grok's mascot design (the desktop's model) | Mascot on two screens only | VIS-02 |

### 7.3 Platform guidance that applies directly

| Guidance | Source | Applies to |
|---|---|---|
| **0.1 / 1 / 10 second rule.** Acknowledge within 0.1 s; show "working" by 1 s; beyond 10 s show progress, an estimate and a way to interrupt | NN/g, response times (research pass) | WORK-03, WORK-10 |
| **Spinners only for 2–10 s.** Longer waits need step counts or percent-done; animated progress roughly triples willingness to wait | NN/g, progress indicators (research pass) | WORK-04, WORK-10 |
| **Push only what needs the human; never burst; ask permission after first value, not at launch** | NN/g, push notifications (research pass) | NTF-03, NTF-06, NTF-07 |
| **Make clear what the system can do, why it did what it did, and support efficient correction** | Microsoft HAX guidelines (research pass) | APPR-03, TASK-01, STAT-04 |
| **Edge-to-edge is enforced for apps targeting SDK 35; "portions of your app may be obscured and you must handle insets"** | Android 15 behaviour changes ✔ | COMP-01 |
| **`dataSync` foreground services time out after 6 hours per 24** | Android 15 behaviour changes ✔ | NTF-02 |
| **48 dp minimum touch targets; text contrast 4.5 : 1, non-text 3 : 1** | Android accessibility guidance, WCAG | VIS-03, A11Y |

NN/g = Nielsen Norman Group. ✔ marks pages re-fetched for this audit. The research pass also noted that Material Design 3 has no dedicated AI-experience section; Google's AI-specific guidance lives in the People + AI guidebook.

### 7.4 Anti-patterns the phone currently exhibits

From the research pass's list, checked against the findings:

| Anti-pattern | Present? | Findings |
|---|---|---|
| The dead spinner with no explanation | Yes — worse: no indicator at all | WORK-01, WORK-02 |
| Hidden tool activity | Yes | TASK-01, WORK-04 |
| Computer view without context | Yes | REM-02, REM-03 |
| Walls of tool JSON | Yes (activity detail, raw tool names) | TASK-01, WORK-04 |
| Notification spam | Partly (fires while in use; duplicates desktop) | NTF-03 |
| Tiny tap targets | One case (file chips) | CHAT-15 |
| Ignoring predictive back and edge-to-edge | Yes | NAV-02, COMP-01 |
| Chat-only results | Yes | FILE-04 |

---

## 8. Where the phone already leads

These are better than the desktop and must be preserved through the redesign.

| Capability | Note |
|---|---|
| **Attachments** | Photo, camera and file upload with server-side path injection. The desktop has none. |
| **Model picker** | Refetched on every open, with reasoning levels expanded — the desktop's select does not refetch on open |
| **File previews** | Images and PDFs open in-app with save and share; the desktop shows paths as text |
| **Remote desktop** | Phone-only |
| **In-app updates** | Phone-only |
| **Composer growth** | Grows to five lines; the desktop's scrolls inside a one-line box |
| **Live Activity feed** | Merges live events into the persisted feed; the desktop keeps them in a separate in-memory popup |

---

## 9. Desktop gaps the phone should not inherit

Parity with the desktop is the floor, not the ceiling. The desktop inventory found these defects in the desktop itself; the plan fixes them on the phone and flags them for the desktop.

| Desktop gap | Also on phone | Handling |
|---|---|---|
| "Do anything" checkbox is never sent (COMP-07) | Yes | Fix properly on both or remove — decision D-08 |
| Approval cards show no arguments (APPR-03) | Yes | Fix on both |
| Force-scroll on every token, no respect for reading history | Yes | Fix on phone; desktop should follow |
| No session rename, search, pin or delete | Yes | Needs host routes |
| Composer does not grow | No (phone is better) | — |
| No timestamps in chat | Yes | Fix on both |
| Routine history route exists but no client uses it | Yes | Build on phone first |
| Settings lacks rules/permissions, tailnet, remote-control and update sections | n/a | Phone gets a focused subset |

---

## 10. Decisions for the owner

The original interview settled several points that the benchmark suggests revisiting. These are recommendations, not decisions; nothing in the plan depends on them until the phase noted.

**Already decided by the owner (2026-12-04):** the desktop mascot is the chat character in the app — requirement REQ-01 in section 1, delivered in phase R1.

| # | Question | Interview answer | Recommendation | Needed by |
|---|---|---|---|---|
| D-01 | Add push-to-talk voice dictation? | No voice | **Yes.** On-device speech recognition that sends text; no execution on the phone. Standard in every benchmarked app | R5 |
| D-02 | Accept inbound share sheet ("Share to Buddy" for links, text, images, files)? | No share sheet | **Yes.** It is the main on-ramp for a mobile agent | R5 |
| D-03 | Home-screen widget and Quick Settings tile? | No widget | **Yes.** A small status widget (running, needs-you) and an "Ask Buddy" tile | R5 |
| D-04 | Inline Approve/Deny on notifications? | Tap-through only | **Yes for low-risk classes only; never for deletes or payments.** | R5 |
| D-05 | Small encrypted read-cache so recent chats are readable offline? | In-memory only | **Yes, opt-in.** Does not execute anything on the phone | R5 |
| D-06 | Hold-to-confirm on "Always allow"? Optional biometric for payments? | No extra guard | **Hold-to-confirm: yes.** Biometric: offer as an opt-in setting, off by default | R0, R5 |
| D-07 | Change navigation to Chat · Tasks · Hub, with Approvals and Activity reachable through a persistent "Needs you" indicator and Tasks? | Four tabs incl. Approvals and Activity | **Yes.** Approvals get more prominence, not less, through a global indicator, in-chat cards and correct deep links | R3 |
| D-08 | "Do anything": wire it to real task-level elevation, or remove it? | Wanted per-task elevation | **Wire it.** Otherwise remove the control | R3 |

---

## 11. Sources

**Verified for this audit (re-fetched)**

- Meta, "Introducing Muse: a personal AI agent," 8 Sep 2026 — <https://about.fb.com/news/2026/09/introducing-muse-personal-ai-agent>
- Claire Vo on Muse, *How I AI* / Lenny's Newsletter, 16 Sep 2026 — <https://www.lennysnewsletter.com/p/muse-review-the-personal-ai-agent>
- "Grok Bot mobile app," 13 Nov 2026 — <https://aiprofitboardroom.com/blog/grok-bot-mobile-app>
- Android 15 behaviour changes (dataSync timeout; edge-to-edge enforcement) — <https://developer.android.com/about/versions/15/behavior-changes-15>
- Android foreground service types — <https://developer.android.com/develop/background-work/services/fg-service-types>
- Internal: `docs/GROK_BOT_TEARDOWN.md` (permission tri-state, approval modes)

**From the research pass (not re-fetched; product details marked as reported)**

- OpenAI, "Introducing ChatGPT agent" — <https://openai.com/index/introducing-chatgpt-agent/>
- Anthropic, "Claude Code on the web" — <https://claude.com/blog/claude-code-on-the-web>
- Perplexity, "Introducing Perplexity Deep Research" — <https://www.perplexity.ai/hub/blog/introducing-perplexity-deep-research>
- Google, tasks in the Gemini app — <https://blog.google/innovation-and-ai/products/gemini-app-tasks-in-gemini-free-new-features>
- Manus, "Manus's Computer" — <https://manus.im/blog/manus-my-computer-desktop>
- Nielsen Norman Group: [Response times](https://www.nngroup.com/articles/response-times-3-important-limits/), [Progress indicators](https://www.nngroup.com/articles/progress-indicators/), [Push notification mistakes](https://www.nngroup.com/articles/push-notification/), [Dimensions of AI chatbots](https://www.nngroup.com/articles/dimensions-of-ai-chatbots)
- Microsoft HAX, [Guidelines for Human-AI Interaction](https://www.microsoft.com/en-us/haxtoolkit/ai-guidelines/)
- Google, [People + AI guidebook](https://pair.withgoogle.com/guidebook)
- Android, [Edge-to-edge](https://developer.android.com/develop/ui/views/layout/edge-to-edge)

**Not verified by the research pass:** Muse's exact approval-card layout; Microsoft Copilot Actions' mobile flow; Grok Heavy mode and session-history design; Claude mobile notifications; Apple's generative-AI guidance wording. No quantitative study on how long users wait for agent tasks was found.

---

*Evidence captures: `docs/assets/mobile-ux-audit/`. Reproduction scripts and raw captures: `.e2e/` (not tracked).*
