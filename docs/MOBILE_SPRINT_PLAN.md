# Bot Buddy Mobile — Sprint Implementation Plan

**What this is:** the redesign roadmap (`MOBILE_UX_PLAN.md` §8) cut into twelve bounded sprints, each with a goal, concrete work items, acceptance checks and something to try at the end — plus **sprint 13**, the owner-ordered full-gap verification gate (Phase V) that closes the run before the final report. The audit and the plan stay the reference of record — findings keep their `R0`–`R5` labels and phases keep their version numbers — this document only sequences the work inside the phases.

- **Inputs:** [`MOBILE_UX_AUDIT.md`](./MOBILE_UX_AUDIT.md) (138 findings, REQ-01) · [`MOBILE_UX_PLAN.md`](./MOBILE_UX_PLAN.md) (48 work items, host changes HW-1…HW-8, decisions D-01…D-08)
- **Date:** 2026-12-04 · **Applies to:** `apps/mobile`, `apps/host`, three small desktop follow-ups

---

## Contents

1. [Cadence and ground rules](#1-cadence-and-ground-rules)
2. [Where the work stands](#2-where-the-work-stands)
3. [The sprints at a glance](#3-the-sprints-at-a-glance)
4. [Sprint 0 — done: the v0.4.1 hotfix](#4-sprint-0--done-the-v041-hotfix)
5. [Sprints 1–2 — R0, to v0.5.0](#5-sprints-12--r0-to-v050)
6. [Sprints 3–5 — R1, to v0.6.0](#6-sprints-35--r1-to-v060)
7. [Sprints 6–7 — R2, to v0.7.0](#7-sprints-67--r2-to-v070)
8. [Sprints 8–10 — R3, to v0.8.0](#8-sprints-810--r3-to-v080)
9. [Sprint 11 — R4, to v0.9.0](#9-sprint-11--r4-to-v090)
10. [Sprint 12 — R5, to v1.0.0](#10-sprint-12--r5-to-v100)
11. [Sprint 13 — Phase V: full-gap verification](#11-sprint-13--phase-v-full-gap-verification-owner-ordered-release-gate)
12. [Decisions and gates](#12-decisions-and-gates)
13. [Definition of done for every sprint](#13-definition-of-done-for-every-sprint)

---

## 1. Cadence and ground rules

- **One sprint = one bounded block of work** that ends in a build that installs and runs against the real host. Most fit in one week of focused engineering; the three heaviest (sprints 3, 5, 7) may take eight or nine working days — if a week proves short, the sprint's last item slides forward without changing what the phase's release contains.
- **Sizes** are the plan's: **S** ≤ half a day, **M** 1–2 days, **L** 3–5 days. Sprint effort totals use midpoints (S 0.5 · M 1.5 · L 4).
- **Releases** ship at the end of each phase — after sprints **2, 5, 7, 10, 11 and 12** — each one staged to `Documents\Bot Buddy\apks\` so the phone can update in place (**More ▸ Status ▸ Check for update**).
- **Order inside a phase is deliberate:** each sprint's items are chosen so the next sprint builds on finished ground (the mascot before the markdown kit, the run card before the decision cards, the navigation shell before Tasks v2).
- **Every sprint is verified against the real host** on the emulator, using the audit's reproductions (audit §6) as the regression set. No sprint ends on code review alone.

Roughly **74 focused days** end to end — around fifteen calendar weeks — with something installable after sprints 2, 5, 7, 10, 11 and 12.

## 2. Where the work stands

- **Sprint 0 is already done** (2026-12-04): the v0.4.1 hotfix closed all eight P0 findings and a first batch of P1s — see *Fix status* in audit §1. Sprint 1 starts from what that left open, listed at the top of audit §1.
- **Owner requirement REQ-01** (the desktop mascot as the chat character) is specified in plan §4.1 and §5.4 and lands in **sprint 3**. If the owner wants the character sooner, R1-11's drawing and a first placement in the current transcript can be pulled into sprint 2; the grouped transcript then reuses it unchanged.
- **Work items are never renumbered.** A sprint that delivers only part of an item (R0-03, R0-09, R0-12) says which findings remain.

## 3. The sprints at a glance

| Sprint | Version | Theme | Work items | Effort | Gate |
|---|---|---|---|---|---|
| 0 ✅ | v0.4.1 | Hotfix: all eight P0s + first P1s | — | done | — |
| 1 | — | Nothing lost: navigation and the send pipeline | R0-04, R0-05, R0-06, R0-12 (rest) | ~4 d | — |
| 2 | **v0.5.0** | Link, service and guards | R0-10, R0-11, R0-09 (rest), R0-03 (rest), desktop: stop force-scroll | ~4.5 d | D-06 |
| 3 | — | The transcript becomes the desktop's | R1-01, R1-11 (REQ-01), R1-10, R1-06 | ~7.5 d | — |
| 4 | — | Text that reads | R1-02, R1-08, R1-09 | ~7 d | — |
| 5 | **v0.6.0** | Widgets and the room around the chat | R1-03, R1-04, R1-05, R1-07 (+HW-7) | ~9 d | — |
| 6 | — | The run card | R2-01, R2-02, R2-03, R2-07 | ~5.5 d | — |
| 7 | **v0.7.0** | Decisions you can make well | R2-04, R2-05, R2-06, R2-08 (+HW-8), desktop: approval arguments | ~8.5 d | — |
| 8 | — | Chat · Tasks · Hub | R3-01, R3-06 (+HW-1, HW-4) | ~4 d | D-07 |
| 9 | — | Tasks and the record | R3-02, R3-03 | ~5.5 d | — |
| 10 | **v0.8.0** | Control and identity | R3-04, R3-05, R3-07, R3-08 (+HW-2, HW-3, HW-6) | ~7.5 d | D-08 |
| 11 | **v0.9.0** | Remote and files | R4-01 (+HW-5), R4-02 | ~6 d | — |
| 12 | **v1.0.0** | Platform and delight | R5-01…R5-06 | ~4.5 d + gates | D-01…D-05 |

---

## 4. Sprint 0 — done: the v0.4.1 hotfix

Shipped 2026-12-04 and verified live on the emulator against the real host. Recorded here so the sprint history starts at the truth; details in audit §1 *Fix status*.

- All eight P0s: working indicator visible and following, composer height stable, keyboard insets, queue-while-running, product names, chips, approval notification tap, remote click mapping (code-verified, not exercised on the live desktop).
- Plus: draft persistence, reopen-last-chat, session deep links, in-flight decision guard, ticking expiry, labelled controls, no forced scrolling.
- **Delivered from the roadmap:** R0-01, R0-02, R0-07 and R0-08 in full; R0-13 and most of R0-03 (chat-session links done — task and routine links remain, in sprint 2); parts of R0-09 and R0-12.

**Still open and carried into the sprints below:** NAV-02, NAV-03, COMP-06, WORK-03, WORK-06, WORK-08, NTF-02, NTF-04, VIS-01, VIS-03, STAT-01, TASK-06, ENG-02, APPR-04, and the remains of R0-03, R0-09 and R0-12.

---

## 5. Sprints 1–2 — R0, to v0.5.0

### Sprint 1 — Nothing lost: navigation and the send pipeline

**Goal:** moving around the app never loses anything, and a send is never silently dropped.

| Item | Size | Delivers |
|---|---|---|
| R0-04 | M | Back returns instead of exiting; every screen keeps its state (`SaveableStateHolder`) |
| R0-05 | M | Instant send acknowledgment, retry on failure, run state per session, recover after a disconnect |
| R0-06 | S | The "↓ New messages" chip — the last part of WORK-01 |
| R0-12 (rest) | S | JSON `null` text, main-thread I/O, file-chip overflow, basic semantics, outline contrast |

**Closes (open findings):** NAV-02, NAV-03, WORK-03, WORK-06, COMP-06, WORK-08 (reconcile part), ENG-02, COMP-13, FILE-02, FILE-06, A11Y-02 (basic), VIS-03 · finishes WORK-01 and COMP-05.

**Acceptance checks**

1. From any sub-screen, Back returns to where you came from; from a tab it never exits the app.
2. Type, switch to Approvals, return: draft, scroll position and tab state survive; process death restores them too.
3. Send with the laptop unreachable → "Not sent · Tap to retry"; retry succeeds; no duplicate message on reconnect.
4. Scrolling up to read a long reply is never interrupted; the chip appears and taps back down.
5. No literal `null` anywhere; file chips wrap; outline contrast ≥ 3 : 1.

**Demo:** mid-run, type a message, hop tabs, come back — everything is where you left it.

### Sprint 2 — Link, service and guards → **v0.5.0**

**Goal:** the link outlives Android's six-hour `dataSync` limit, offline is honest, and "Always allow" becomes a deliberate gesture.

| Item | Size | Delivers |
|---|---|---|
| R0-10 | M | `specialUse` service + `onTimeout` handler, one event collector, launcher and notification icons |
| R0-11 | M | Offline banner on every screen; real error states with Retry (tasks included) |
| R0-09 (rest) | S | Hold-to-confirm on "Always allow" — **gate D-06** |
| R0-03 (rest) | S | Task and routine deep links |
| Desktop | S | Stop force-scrolling the desktop transcript |

**Closes:** NTF-02, NTF-04, ENG-05, VIS-01, STAT-01, TASK-06, APPR-04, NAV-09 and NTF-01 (final) · **Gate:** D-06 (default if no answer: implement the hold).

**Acceptance checks**

1. A soak test across a laptop sleep cycle keeps the link; `onTimeout` reconnects instead of dying silently.
2. Airplane mode: every screen shows the offline banner; tasks show their error with Retry.
3. The launcher icon is Buddy's head; notifications use the branded icon.
4. "Always allow" needs a 600 ms hold with a filling ring and haptic; a plain tap explains itself.
5. Tapping a task or routine notification opens that exact task or routine.

**Release v0.5.0:** bump version, stage the APK, owner updates in place, changelog written, AGENTS.md status line updated.

---

## 6. Sprints 3–5 — R1, to v0.6.0

### Sprint 3 — The transcript becomes the desktop's

**Goal:** the chat finally looks and feels like the PC — and Buddy is a character in it (REQ-01).

| Item | Size | Delivers |
|---|---|---|
| R1-01 | L | Grouped replies, coral user bubbles, date separators, run summaries, failure/stop rows |
| R1-11 | M | The desktop mascot ported with its seven moods; beside every reply group; 96 dp on the welcome screen; replaces the tile everywhere (**REQ-01**) |
| R1-10 | M | Theme roles, layered surfaces, type scale |
| R1-06 | S | Welcome screen: greeting, capability line, suggestions |

**Closes:** CHAT-01, CHAT-02, CHAT-04, SESS-04 (final), SESS-05, WORK-09, VIS-02, VIS-04, VIS-05, VIS-06, CHAT-15, CHAT-10 (part) · **Gate:** none.

**Acceptance checks**

1. Side-by-side with the desktop: groups, bubble colours, radii and tails match; date separators present.
2. The mascot renders all seven moods at 28 / 32 / 96 dp and matches plan §5.4's geometry; exactly one mascot animates on screen.
3. A decision pending turns the mascot **alert** with Buddy's spoken line beside it.
4. TalkBack never reads the mascot image itself; every mood is also stated in words.
5. Empty session shows the mascot, greeting and four one-tap suggestions.

**Demo:** a shopping run on the emulator — Buddy listens, replies grouped under its face, the sweater options as stacked cards.

### Sprint 4 — Text that reads

**Goal:** everything Buddy writes is as readable and as fast as the desktop's rendering.

| Item | Size | Delivers |
|---|---|---|
| R1-02 | L | Markdown kit: code (scroll, copy, collapse), tables (scroll), links, images, copy/select, streaming cursor |
| R1-08 | M | Parse once per settled segment; throttle deltas |
| R1-09 | M | Tool chip rows between segments ("⚙ Searched Zalando · H&M · Boozt ✓") |

**Closes:** CHAT-05, CHAT-07, CHAT-08, CHAT-09, CHAT-14, CHAT-16, WORK-05, A11Y-04, CHAT-06, ENG-03 · **Gate:** none.

**Acceptance checks**

1. Long-press copies or selects text; the copy-markdown affordance works like the desktop's.
2. A wide table scrolls sideways instead of crushing; a long code block collapses and copies.
3. A streaming cursor blinks at the end of growing text; images in markdown render.
4. `dumpsys gfxinfo` during a 2,000-token reply shows no frame over 100 ms from rendering.

**Demo:** ask for a markdown-heavy answer (headings, table, code) and read it comfortably on the phone.

### Sprint 5 — Widgets and the room around the chat → **v0.6.0**

**Goal:** all seven desktop widgets work, and the chat has its surroundings: model picker, chat history, full event handling.

| Item | Size | Delivers |
|---|---|---|
| R1-03 | L | Widget kit: all seven types, detail sheets, Buy flow with inline confirm, image lightbox |
| R1-04 | M | Model sheet: provider groups, search, reasoning levels |
| R1-05 | M | Chats drawer: search, date grouping, active highlight |
| R1-07 | M | Full SSE handling: queued badge, errors in chat, `notify` lines |
| HW-7 | S | Host: `/messages` gains `queued`/`placeholder`; approvals carry a humanised `title` |

**Closes:** RICH-03, RICH-05, RICH-06, RICH-07, RICH-08, COMP-08, SESS-01, CHAT-10 (final), CHAT-11, CHAT-12, CHAT-13, HOST-01, HOST-05 · **Gate:** none. Heaviest sprint; R1-05 may slide to sprint 6's start if the week runs short.

**Acceptance checks**

1. Products: detail sheet, Buy now → inline confirm → the order message sends — same flow as desktop.
2. Chips and choice options send their value; image opens full-screen; link opens its preview sheet; order-status draws the stepper.
3. A queued message shows its badge; a failed run shows an error row in the chat; a `notify` line appears.
4. Model sheet groups providers with search; the drawer finds a chat by title in under a second.

**Release v0.6.0:** host tests extended for HW-7, APK staged, changelog.

---

## 7. Sprints 6–7 — R2, to v0.7.0

### Sprint 6 — The run card

**Goal:** while Buddy works, one component says what is happening, for how long, with a way to stop — the fix for the original complaint, finished properly.

| Item | Size | Delivers |
|---|---|---|
| R2-01 | L | `RunStore` + the run card: action phrase, steps, elapsed, screenshot, reassurance, ▸ Details |
| R2-02 | S | Composer while running: Queue and Send now (final wording) |
| R2-03 | S | Reasoning peek inside Details |
| R2-07 | S | Reconnect reconciliation: the card resumes after a link drop |

**Closes:** WORK-04, WORK-10, COMP-03 (final), COMP-04 (final), WORK-07, WORK-08 (final) · **Gate:** none.

**Acceptance checks**

1. The card is on screen within 1 s of sending — before `run.started` arrives.
2. The action line changes, or the reassurance line appears, at least every 10 s during a real browsing run.
3. Step count and elapsed time match the host's activity for the same run; the screenshot thumbnail opens full screen.
4. Stop is always reachable at 48 dp and actually stops; long-press queues a progress summary.
5. Kill and restore the network mid-run: the card returns to a consistent state.

**Demo:** "find me a Christmas sweater" end to end, narrated by the run card.

### Sprint 7 — Decisions you can make well → **v0.7.0**

**Goal:** an approval states what, where, how much and what happens next — in the chat, on the card, everywhere.

| Item | Size | Delivers |
|---|---|---|
| R2-04 | L | Decision cards v2: key facts, exact arguments, paused state, trail, history; Needs-you pill and sheet |
| R2-05 | M | Autonomy awareness: paused banner + "Pause everything" |
| R2-06 | M | Notification rules; the working-state notification; no duplicates while watching |
| R2-08 | S | Mascot mood choreography on the run card; haptics across the app |
| HW-8 | S | Host: signal when the desktop app is in the foreground (de-dup) |
| Desktop | S | Show redacted arguments on desktop approval cards too |

**Closes:** APPR-02, APPR-03, APPR-06, APPR-07, APPR-09, APPR-10, APPR-12, HOST-06, HOST-07, STAT-02, WORK-11, NTF-03, NTF-05, NTF-07, A11Y-05 · **Gate:** none.

**Acceptance checks**

1. A payment card shows merchant, amount and card; "Show exactly what runs" reveals the raw redacted arguments.
2. A run blocked on a decision shows the card in chat, the mascot **alert**, and the 80-second wording ("Buddy paused here. Approve and it continues automatically.").
3. Decided cards collapse to "✓ You approved · 14:32"; past decisions are listed.
4. While the app is on screen, no finish notification fires; the ongoing notification shows the current action.
5. Approve and deny have distinct haptics; buttons disable in flight.

**Release v0.7.0:** APK staged, changelog.

---

## 8. Sprints 8–10 — R3, to v0.8.0

### Sprint 8 — Chat · Tasks · Hub

**Goal:** the information-architecture change lands: three destinations, a global status bar, real icons. **Gate D-07 before starting** (default if no answer: proceed).

| Item | Size | Delivers |
|---|---|---|
| R3-01 | M | Navigation to Chat · Tasks · Hub; the "Needs you" pill in every top bar; icon set; badges |
| R3-06 | M | Hub: Laptop (battery, lock, remote gate), Settings, About |
| HW-1 | S | Host: `GET /system` — power and battery, session lock, autonomy paused, running runs |
| HW-4 | S | Host: device-token reads for settings and tool permissions |

**Closes:** NAV-01, NAV-05, NAV-06, NAV-08, APPR-11, A11Y-03, STAT-03, STAT-04, STAT-05, HOST-04 · **Gate:** D-07.

**Acceptance checks**

1. Three destinations; predictive back works; per-tab state intact from sprint 1.
2. The Needs-you pill shows the count everywhere and opens the decision sheet in two taps from anywhere.
3. The Laptop screen shows real battery, lock and autonomy state; icons render (no letters).

### Sprint 9 — Tasks and the record

**Goal:** tasks and the activity log become readable records of what Buddy did — Muse's audit trail.

| Item | Size | Delivers |
|---|---|---|
| R3-02 | L | Tasks v2: segments, filters, live updates, timeline rows, Stop run, take-control round trip |
| R3-03 | M | Activity log v2: human entries, tool detail, screenshot reuse |

**Closes:** TASK-01, TASK-02, TASK-03, TASK-04, TASK-05, TASK-07, TASK-08 · **Gate:** none.

**Acceptance checks**

1. A multi-step run shows as timeline rows with per-step status and duration, live.
2. Take control round-trips: Remote opens, and returning marks the hand-back.
3. Activity entries read as sentences with humanised tool names; raw JSON is one tap away, not the default.

### Sprint 10 — Control and identity → **v0.8.0**

**Goal:** the owner can manage routines, projects, chats and permissions from the phone. **Gate D-08** for the permission chip (default: wire real elevation).

| Item | Size | Delivers |
|---|---|---|
| R3-04 | M | Routines v2: history, briefing view, edit, delete |
| R3-05 | M | Coding v2: project picker with folder browser (HW-3), model, progress |
| R3-07 | M | Bot switcher; session rename and delete (HW-2) |
| R3-08 | M | Permission chip replacing "Do anything" (HW-6, D-08) |
| HW-2 | S | Host: `PATCH /sessions/:id`, `DELETE /sessions/:id`, `DELETE /routines/:id` |
| HW-3 | S | Host: `GET /folders?path=` bounded to configured roots, recent coding projects |
| HW-6 | S | Host: task-level elevation on `POST /chat`, or retire the control |

**Closes:** AUTO-01, AUTO-02, AUTO-03, AUTO-04, SESS-02, SESS-03, HOST-03, COMP-07, HOST-02 · **Gate:** D-08.

**Acceptance checks**

1. A routine is edited, run now, and deleted from the phone; its history shows past briefings.
2. A chat is renamed and deleted; **the test sessions from this audit's verification are removable** — that is the acceptance proof.
3. The coding run starts in a picked folder and shows progress.
4. The permission chip reflects the real elevation state sent with `/chat`; "Do anything" is gone as a dead control.

**Release v0.8.0:** APK staged, changelog.

---

## 9. Sprint 11 — R4, to v0.9.0

**Goal:** remote desktop becomes comfortable and files become first-class results.

| Item | Size | Delivers |
|---|---|---|
| R4-01 | L | Remote v2: zoom, trackpad mode, landscape, click feedback, keyboard, one frame stream (HW-5) |
| R4-02 | M | Files: lazy PDF pages, office previews, deliverables card, removable attachment chips |
| HW-5 | S | Host: `GET /remote/stream` — one chunked frame stream, click acknowledgement, optional cursor overlay |

**Closes:** REM-02, REM-03, REM-04, REM-05, REM-06, ENG-04, FILE-01, FILE-03, FILE-04, COMP-09 · **Gate:** none.

**Acceptance checks**

1. A tap on the laptop lands exactly where aimed (letter-box aware) with visible feedback; two-finger scroll works.
2. Pinch-zoom and trackpad mode both usable one-handed; landscape works.
3. A PDF opens to the page you jump to without loading every page; a produced file appears in a deliverables card with save/share.

**Release v0.9.0:** APK staged, changelog.

---

## 10. Sprint 12 — R5, to v1.0.0

**Goal:** platform polish and the owner-gated additions. **Gates D-01…D-05** (and the biometric half of D-06) decide which of R5-05's items are built; defaults if no answer: ship without them.

| Item | Size | Delivers |
|---|---|---|
| R5-01 | S | Brand pack: adaptive/monochrome/splash icons |
| R5-02 | M | Full accessibility pass: semantics, headings, live regions, font scales |
| R5-03 | S | R8 + resource shrinking, baseline profile |
| R5-04 | M | Entry points: shortcuts, Quick Settings tile, permission timing |
| R5-05 | S–M each | Only as decided: voice dictation, share-in, home-screen widget, inline actions, offline cache, biometric option |
| R5-06 | S | Documentation and release notes |

**Closes:** VIS-01 (full), A11Y-02 (full), ENG-01, NTF-06, SESS-06, FILE-05, plus the gated items · **Gates:** D-01…D-05.

**Acceptance checks**

1. TalkBack passes over chat, decision card and composer; 1.3× and 2.0× font scales verified.
2. Cold start under 1.5 s with the baseline profile; APK size reduced by shrinking.
3. Every decided R5-05 item passes its own plan-spec checks (§4 of the plan).

**Release v1.0.0:** APK staged, release notes, AGENTS.md and OWNER_GUIDE updated.

---

## 11. Sprint 13 — Phase V: full-gap verification (owner-ordered release gate)

**Goal:** prove the whole plan landed — technically and in the emulator UI — and that the result looks and feels like top-tier mobile UI/UX. Owner order (2026-12-05): between the end of sprint 12 and the final report, both of these must be 100 % YES; anything less goes through fix rounds (implementer → verifier until `ISSUES: none`) before the report. The design-level detail lives in the plan's **Phase V** section; this is the sprint-level operating spec.

**Model assignment (owner-ordered, THIS SPRINT ONLY):** sprint 13's investigation and plan writing run on **GLM-5.4** via the `canon-analyst` role; fix implementation runs on **glm-5.3-flash** via `canon-implementer`; verification stays with `canon-verifier`. This assignment is exclusive to sprint 13 — no other sprint, loop, or task uses the analyst role or this split, and the role retires when sprint 13 closes.

**Inputs:** `docs/MOBILE_UX_AUDIT.md` (all 138 findings + REQ-01), the plan's Phase V section, every `.state/sprint-*-verification.md` record (round findings, named partials, deferred items, watch items), the current build on the emulator.

**Work items**

| Item | Size | Delivers |
|---|---|---|
| S13-1 | M | **Gap matrix by script**: every audit finding (138 + REQ-01) → `finding · phase · shipped evidence (file:line or test) · live-confirmed? · verdict (YES/PARTIAL/NO)`. Evidence seeded from `.state/sprint-*-verification.md` + the codebase, then confirmed live in the app for user-visible findings |
| S13-2 | M | **Named-partials sweep**: every partial/deferred/carried item recorded across the verification files (places save-button, alert partials, NTF-05 toggles, summary-chip steps/asks, watch items…) — each closed to YES or owner-signed deferral |
| S13-3 | M | **Emulator UI walkthrough**: every screen (Chat, Tasks, Hub + all Hub sub-screens, decision sheet, run card during a browsing run, Remote, notification shade) at 1.0× and 1.3× font scale plus one 320 dp pass — confirming the visible findings live, not just in code |
| S13-4 | M | **Top-UI/UX quality pass**: screen-by-screen checklist judging the shipped app against the plan's design system (§4–5), motion/feedback rules, empty/error/offline states, gesture and voice consistency, benchmark behaviours (audit §7.2: run card narrates, decisions state what/where/how much, no app-exits for core flows), performance (gfxinfo during a 2 000-token reply, 1 200-message transcript fling, cold start) |
| S13-5 | M | **Fix rounds**: every NO/PARTIAL and every MEDIUM+ UX finding → root cause → fix → verifier re-check, until both acceptances are 100 % YES (LOWs fixed or owner-waived with a reason) |

**Acceptance criteria — both must be 100 % YES**

1. **Completeness**: 138/138 findings + REQ-01 verdict YES with evidence paths; zero PARTIAL, zero NO; HOST-08 (trust-model note) is the only declared exception. Every named partial is either closed, or an owner-signed deferral with its reason is on record.
2. **Quality**: the screen-by-screen UX checklist passes with zero open MEDIUM+ findings (LOWs fixed or owner-waived); two independent passes agree — the verifier's live walkthrough AND one fresh cold-read against the checklist (no self-grading).
3. **Regression**: the sprint 1–12 acceptance nets still pass after every fix round; zero `FATAL EXCEPTION`s; host/host-adjacent gates stay green.
4. **Deliverables**: the gap matrix + UX checklist in `.state/`, the fix-status block in `docs/MOBILE_UX_AUDIT.md` updated to final, release notes covering R0 → V.

**Gates:** none new — D-01…D-08 were resolved by their defaults in earlier sprints; any new question discovered during the gap analysis goes to the owner in the final report.

**Exit:** both acceptances 100 % YES → the final owner report (which every sprint's UAT checklist feeds), then the run closes.

---

## 12. Decisions and gates

| Decision | Question | Needed before | Default if no answer |
|---|---|---|---|
| **D-06** | Hold-to-confirm on "Always allow" | Sprint 2 | Implement the hold (recommended) |
| **D-07** | Navigation becomes Chat · Tasks · Hub | Sprint 8 | Proceed (recommended) |
| **D-08** | Wire "Do anything" to real elevation, or remove it | Sprint 10 | Wire it via HW-6 (recommended) |
| **D-01…D-05** | Voice, share-in, widget, inline actions, offline cache | Sprint 12 | Ship without the gated extras |
| — | Mascot (REQ-01) earlier than sprint 3 | Sprint 2 | Keep it in sprint 3 |

## 13. Definition of done for every sprint

1. **Host tests green** (`pnpm --filter @botbuddy/host test`); any host change in the sprint adds its own tests.
2. **Acceptance checks of the sprint pass on the emulator against the real host**, and the audit §6 reproductions still pass (regression set).
3. **Unit tests** for the sprint's pure logic (mood mapping, markdown segmentation, run state machine, notification rules).
4. **Evidence saved:** screenshots to `docs/assets/`, capture notes in the sprint's changelog entry.
5. **Version and delivery:** version bumped; at phase ends a release APK is staged to `Documents\Bot Buddy\apks\` with a changelog the owner can read, and AGENTS.md's status line is updated.
6. **No silent partials:** anything not finished is named in the changelog with where it moved — never dropped.
