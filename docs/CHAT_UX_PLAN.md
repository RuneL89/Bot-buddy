# Chat UX on the phone — card tables, final-answer-only, thinking bubble — canon contract (Phase 0)

Status: **contract — rev 2 (R-CU-1 amendment applied 2026-12-13)**. Rev 1 shipped
2026-12-13; the owner's real-device UAT caught the ask-ending heuristic firing on a
NON-ask widget — a `chips` follow-up collapsed a verkkokauppa final answer behind
"▸ Earlier updates (8)" and orphaned its buttons — so the ask-ending widget scope is
narrowed to **`choice` widgets only** (§2 D-CU-6, §4.2, §4.3, AC-CU-3/4, §9 CU-02).
Phase 0 — docs only; the build phase runs in parallel against rev 2 (W-M fix round,
restage 22/1.3.1 — see §10.4). Owner-locked feature definition 2026-12-13 (16-question
interview). This
document is the law for every later implementer and the cold `canon-verifier`.

> **Superseded in part (2026-12-13, answer-classifier loop — pointer note, release
> phase; recorded per `docs/ANSWER_CLASSIFIER_PLAN.md` §2 D-AC-5):** §4.3's collapsed
> layout ("all text collapses for ask-ending groups") and the §4.2/`splitFinalEarlier`
> last-row heuristic are SUPERSEDED by `docs/ANSWER_CLASSIFIER_PLAN.md` §5 for groups
> with a ready label set (label-driven fold: only `progress` rows collapse; answer rows
> and choice-widget focus stay visible) and RETIRED ENTIRELY (everything renders
> all-visible, no expander) for groups without labels. The card tables (§4.1), thinking
> surfaces, notification snippet and every other CU item of this contract stand
> unchanged; CU-07…CU-09 remain retired and are not reused (the answer-classifier phone
> items are CU-10…CU-13).

> **Superseded in part (2026-12-19, run-strip loop — owner-ordered, release
> v1.7.3 / code 31):** every statement here that the live **run card** continues to exist
> is superseded by the owner's chat de-cram decision (screenshot + interview,
> 2026-12-19; evidence `.state/evidence/run-strip/`). The run card is dissolved — its
> ▸ Details / · Summary chips, step list, 16 KB reasoning peek, screenshot poll and Stop
> pill are removed. Affected statements: §1(c)'s "today consumed only by the run card's
> 16 KB peek", the non-goal row "the run card's reasoning peek … stay exactly as they
> are" (the tool-chips half still stands), D-CU-10's "run card unchanged" rationale,
> §5.2's "coexists with the run card (which keeps narrating actions)", §5.5's "The run
> card's peek … untouched", and §8's "narrates live as today (cursor, tool chips, run
> card)". The replacement surface is a display-only `RunStrip` inside the composer plus
> a Send↔Stop morphing composer button (`docs/MOBILE_UX_PLAN.md` §4.2/§4.3 notes, same
> date). CU-04's actual deliverables are UNCHANGED and are now the only reasoning
> surface: the 64 KB per-runId buffers, the live "Thinking…" bubble, the finished
> "✦ Thought process" chip, the ThinkingSheet and the probe LRU all stand exactly as
> shipped. Tool chips, the streaming cursor, D-CU-5/6/7 ask-ending rules and AC-CU-3
> remain in force.

Item IDs
(**CU-xx**) are stable — **never renumber**; partial deliveries are named, dropped items
are recorded as deviations. **No new HW items: this loop has ZERO host changes** (locked
decision D-CU-17); the HW numbering split (HW-1…HW-8 in `docs/MOBILE_UX_PLAN.md` §7;
HW-9…HW-19 in `docs/VAULT_PLAN.md` §12; HW-20…HW-22 in `docs/SKILLS_PHONE_PLAN.md` §9)
is untouched and gains no entries. House style follows `docs/VAULT_PLAN.md` (rev 3) and
`docs/SKILLS_PHONE_PLAN.md`; design system `docs/MOBILE_UX_PLAN.md` §5; canon
conventions `.state/LOOP.md`. Target release: **v1.3.0 / versionCode 21** (the
skills-phone loop closed at v1.2.0 / code 20, commit 8937546).

All ground-truth anchors in this contract were re-verified against the working tree at
HEAD 8937546 on 2026-12-13 (dirty: the three D-V8 files **plus** three uncommitted
R-V-4 vault-round files — see D-CU-17 and §11; none of them is a workstream target and
the dirty host hunks sit outside every anchor cited below).

---

## Contents

1. Goal and non-goals
2. Locked decisions (D-CU-1…D-CU-17)
3. Tables contract (CU-01)
4. Final/earlier contract (CU-02, CU-03)
5. Thinking bubble contract (CU-04)
6. Notification contract (CU-05)
7. Workstreams and phases
8. Security and guardrail acceptance criteria
9. Item tables (CU-01…CU-06)
10. Gates and definition of done
11. Operational cautions

---

## 1. Goal and non-goals

**Goal.** The phone chat (`apps/mobile/**` only) gets four behaviour upgrades and a
release:

- (a) **CU-01 — card-stack tables:** markdown tables in replies stop scrolling
  sideways and render as a themed header strip + one themed card per data row
  (label:value pairs) that fits the bubble;
- (b) **CU-02/CU-03 — final/earlier split:** a finished run's reply group collapses its
  interim narration behind "▸ Earlier updates (N)" and shows the final answer as the
  bubble — retroactively for every old chat;
- (c) **CU-04 — thinking bubble:** the model's reasoning stream (today consumed only by
  the run card's 16 KB peek that dies with the card) becomes a first-class, per-run
  surface — a live "Thinking…" bubble while the run works, a small chip on the finished
  group, and a full-text bottom sheet with history recovery from the host's persisted
  run events;
- (d) **CU-05 — notification snippet:** run-finished notifications carry a ~120-char
  snippet of the final assistant text instead of the generic "Tap to open the chat";
- (e) **CU-06 — release:** versionCode 21 / versionName 1.3.0, staged APK, docs, gates.

**Non-goals** (do not build, do not "temporarily" build):

| Non-goal | Why |
|---|---|
| No host changes of any kind | Every route/field/SSE event this loop needs already exists (§4.2, §5.5 data sources); D-CU-17 is a locked decision — any temptation to "fix" the host is out of scope |
| No desktop changes | `apps/desktop/**` untouched; the desktop already drops reasoning deltas in `App.tsx:512-528` — recorded as a future note only, not work |
| No thinking persistence in the host DB | `run_events` already persists `reasoning.delta` rows verbatim (server.ts:3400); the phone reads them lazily via `GET /runs/:id` (§5.5) instead of adding any host surface |
| No change to tool chips | `ToolChipsRow` (ChatScreen.kt:1741-1804) and the run card's reasoning peek (`REASONING_CAP_CHARS = 16_384`, RunStore.kt:76) stay exactly as they are |
| No change to the approval/decision/payments/vault-capture UIs | Cards, decision sheets, payment flow, vault capture cards are untouched (AC-CU-2); collapse must never hide them or their focus (AC-CU-3) |
| No markdown rendering inside table cells | Cells stay plain text (current discipline, MarkdownText.kt:283-285) — replies carry simple cells; inline markup renders literally |
| No new transcript item types | `AssistantGroup` stays ONE LazyColumn item; the expander lives inside `AssistantGroupRow`, so item keys and the follow machinery are unchanged (§4.5) |
| No thinking auto-follow in the sheet | The sheet opens at the top; "Jump to latest" is a deliberate tap (D-CU-11) |

---

## 2. Locked decisions

Each decision below is owner-locked (16 interview answers, D-CU-1…D-CU-16, plus the
loop-surface decision D-CU-17); implementers do not revisit them.

**Tables (D-CU-1…D-CU-4):**

| ID | Decision | Rationale |
|---|---|---|
| **D-CU-1** | `BuddyMarkdownTable` (MarkdownText.kt:287-318) renders a **card stack**: a themed header strip + **one themed card per data row**; `horizontalScroll` and the 96 dp `TABLE_MIN_CELL_WIDTH` floor (:70) are **dropped entirely** — no sideways scrolling anywhere in the table path | A 320-dp bubble cannot show a 96-dp-per-cell grid; scrolling a table sideways while reading loses the header; the card stack is the phone-native form |
| **D-CU-2** | Card anatomy: outer wrapper keeps today's shape (fillMaxWidth, 10 dp clip, `surfaceVariant`, 4 dp vertical padding); inside it a **header strip** (one entry per column, `labelMedium` semibold on `surface`, exactly today's header-row styling) then one card per data row — each card a `Column` of **label:value pairs**: label = header cell (`labelSmall`, 12 sp, `onSurfaceVariant`, semibold, width-bounded ≤ 40 %), value = cell text (**13 sp**, `onSurface`, **wrapping**). Blank values render as an em dash "—". Zero data rows → header strip only | Compact metrics per the interview (13 sp); the header strip keeps column context for every card without repeating bold headers per card |
| **D-CU-3** | The **AST walk is kept** (GFM `HEADER`/`ROW`/`CELL` children via `getUnescapedTextInNode`); a table without the expected shape (no `HEADER` child — e.g. a bare separator row) falls back to the **library renderer unchanged** (`MarkdownTable(model.content, model.node, …)`, :293) | Malformed tables must never vanish or crash; the fallback is today's code and stays byte-identical in behaviour |
| **D-CU-4** | The mapping is a **pure function** (AST + content → `TableData(headers, rows)`), JVM-tested; ragged rows are padded with `""` to the column count, cells beyond the header count render with an empty label; `TableData` lives in `data/` free of Android imports (Destinations.kt convention) | House style: parsers/mappers are pure and JVM-tested (SkillsToolsTest/VaultTest exemplars); ragged tables must not drop data silently |

**Final/earlier (D-CU-5…D-CU-8):**

| ID | Decision | Rationale |
|---|---|---|
| **D-CU-5** | Split rule: applies to **closed groups only** (`isLive == false`, Transcript.kt:107). The **last non-pending assistant row** of the group is `final`; **all other rows of the group are `earlier`** (including trailing non-assistant rows, rendered in original order inside the expander). While the group is live it renders exactly as today | The owner wants the answer, not the narration; the brief's "all others are earlier" is verbatim |
| **D-CU-6** | **Ask-ending heuristic** — a closed group is *ask-ending* when EITHER its final row contains a **`choice` bb-widget** (a decision ask; resolved through the widget kit's own type resolver, §4.2) OR a **pending ask exists for the run at finish**: a pending approval (`ApprovalsStore.pending`, `ApprovalUi.runId == group.runId`) or a pending vault request (`VaultRequestsStore.pending`, `VaultRequestUi.runId == group.runId`); blank-runId cards never match (they are not attributable to this run and keep their own surfaces). **Widget scope (R-CU-1, rev 2): `choice` only** — `chips`, `products`, `places`, `order-status`, `image`, `link` are answer content and NEVER trigger ask-ending by themselves; the pending-approval/wait branch is unchanged | A run that ended by asking the owner to DECIDE should lead with that ask; the kit's `chips` is follow-up-suggestion content that accompanies a final answer — collapsing the answer because of it orphans the buttons and hides the words (owner UAT repro: verkkokauppa answer behind "▸ Earlier updates (8)") |
| **D-CU-7** | Ask-ending layout: **all text collapses to the expander** (the final row's text segments join the earlier rows) and the **widget/ask is the focus**: the final row's widget card renders below the expander; a pending ask keeps its existing pinned surface above the composer (`CompactApprovalCard` :945-954, `CompactVaultRequestCard` :958+) — no approval card is ever re-rendered inside the group. Non-ask-ending closed groups show expander + final bubble | The ask/widget must be the first thing the eye lands on; duplicating the card inside the group would make two live decision surfaces |
| **D-CU-8** | Edge cases: **single-row runs are trivially final** (no expander when nothing is earlier); **failure rows are part of final** — the host writes `Run failed: ${message}` as a non-pending assistant row (server.ts:3492), so it can BE the final row and is never hidden in the expander; **placeholder rows are excluded** from both final and the expander count (the HW-7 `placeholder` flag, store.ts:441, plus the `isPlaceholder` literal fallback) | Sentinels and failure text are status, not narration; excluding placeholders keeps N honest |

**Thinking (D-CU-9…D-CU-12):**

| ID | Decision | Rationale |
|---|---|---|
| **D-CU-9** | `ChatStore` gains a **per-runId thinking buffer** consuming `run.event` `reasoning.delta` payloads (today `onToolEvent` :338-376 has no case for them — RunStore consumes them into the card peek only). **Tail cap 64 000 chars** (`THINKING_CAP_CHARS = 64_000`; pure `appendThinkingTail(existing, delta, cap)` — same fold shape as `RunStore.appendReasoning` :98-101, 4× the card cap). Payload key: `runId` — every run.event payload carries it (runner.ts:261-263). Accessors: `thinkingFor(runId): String` + a live flag (`thinkingLive: StateFlow<String?>` = the runId currently receiving deltas). The event already reaches `ChatStore` via the existing `run.event → chat.onToolEvent(payload)` branch (LiveConnection.kt:174) — **no LiveConnection change** | The card peek dies with the card and caps at 16 KB; the owner wants the whole thought available per run, memory-bounded |
| **D-CU-10** | Bubble UX: **live** — the group whose runId matches `thinkingLive` renders a small **"Thinking…"** line + the **latest-sentence preview** (one to two lines, ellipsised) next to `BuddyMascot` (28 dp, :1615), tap → sheet; **finished** — a small muted **"✦ Thought process"** chip on the closed group when thinking exists, tap → sheet. Tool chips, streaming cursor and run card unchanged | The mascot is the chat character (REQ-01); the bubble gives thinking a permanent, discoverable home without stealing the run card's narration role |
| **D-CU-11** | **ThinkingSheet**: `ModalBottomSheet` on the **ModelSheet pattern** (ChatScreen.kt:2335), state hoisted to the ChatScreen root as a stable composition point (`var thinkingOpen by remember { mutableStateOf<String?>(null) }` holding the runId — the ISSUE-4 lesson: dialogs/sheets hosted inside LazyColumn-item unstable slots die on recomposition; precedent comment :1347-1369). Content: **monospace raw text** (plain `Text`, `FontFamily.Monospace`, `bodySmall` — **never `MarkdownText`**; reasoning is untrusted model output and must not be markdown-interpreted), vertically scrollable, **"Jump to latest"** button that scrolls the sheet's scroll state to the end — **no auto-follow**; the sheet opens at the top (oldest first) | ModelSheet is the established sheet pattern; raw monospace avoids re-parsing untrusted text; auto-follow would fight a reading owner |
| **D-CU-12** | **History recovery**: when the sheet/chip needs thinking for a runId whose **in-memory buffer is empty** (app restart, chat switch, old chats) and runId is non-blank, the phone lazily calls `GET /runs/:id` (server.ts:1025-1028 → `{run, events}`; events from `listRunEvents`, store.ts:607-610 — `SELECT * … ORDER BY seq ASC`, rows carry `type` + `payload_json`), parses rows with `type == "reasoning.delta"`, concatenates their `payload_json` `text` in seq order **through the same 64 000 cap**. Failure → honest "Thinking history unavailable" line. **Tool chips untouched** | The host already persists every reasoning delta (server.ts:3400); recovery is a read, never a write |

**Cross-cutting (D-CU-13…D-CU-16):**

| ID | Decision | Rationale |
|---|---|---|
| **D-CU-13** | **Retroactive**: the split is a **pure function over `/messages`** — `buildTranscript` (Transcript.kt:88-153) or its pure helpers derive final/earlier per closed group on every recompute (ChatScreen.kt:276); old chats re-render automatically on open with **no migration, no host change, no stored flag** | The host already returns `runId` on every row; a pure recompute is free and always correct |
| **D-CU-14** | **Expander placement + default**: the "▸ Earlier updates (N)" header renders **above the final bubble** inside `AssistantGroupRow`, **collapsed by default**, state per group via `rememberSaveable` (the transcript's item key `"group-<first-message-id>"`, Transcript.kt:53, scopes it across reloads and tab switches inside the shell's `SaveableStateProvider`) | The answer is the default read; the owner who wants the narration expands deliberately |
| **D-CU-15** | **Uniform collapse**: every closed multi-row assistant group in every chat uses the **same expander treatment** — no per-chat, per-age, per-content-type or per-message-type special-casing beyond the ask-ending focus rule (D-CU-6/7); N is the number of message rows actually hidden inside the expander at that moment (counted, never guessed) | One behaviour, one test surface; special cases would make the retroactive re-render unpredictable |
| **D-CU-16** | **Notification snippet**: run-finished results notifications carry a **~120-char snippet of the final assistant text** in the body (title keeps "Done: {first line}"); source is the same backward `/messages` scan `LiveService.resultContent` already performs (LiveService.kt:309-331), extended to return the last non-blank, non-placeholder assistant row's full content; snippet built by a pure JVM function (`notificationSnippet(content, maxChars = 120)`: trim, collapse whitespace, word-boundary cut, "…" when truncated); blank/unavailable → keep "Tap to open the chat". Background-only gate (:205) and HW-8 desktop-foreground de-dup unchanged; **failed runs unchanged** (:310-313) | The owner away from the screen should see WHAT was delivered, not just that something happened |

**Surface isolation (loop-level):**

| ID | Decision | Rationale |
|---|---|---|
| **D-CU-17** | **Phone-only loop: ZERO host changes, ZERO desktop changes.** Every workstream touches `apps/mobile/**` only (release-phase docs edits aside). The three D-V8 files (`apps/host/src/google.ts`, `servers/calendar/index.js`, `servers/gmail/index.js`) stay unmodified and uncommitted (vault-loop D-V8, carried forward verbatim), **and** the working tree's additional uncommitted R-V-4 vault-round files (`apps/host/src/server.ts`, `apps/host/test/vault-capture.test.ts`, `docs/VAULT_PLAN.md`) are equally off-limits and excluded from the loop's commit | Owner trust boundaries; the loop needs no server-side support, and unrelated owner state must never ride this loop's commit |

---

## 3. Tables contract (CU-01)

Package `com.botbuddy.mobile`; all files under `apps/mobile/**`. Style per
`docs/MOBILE_UX_PLAN.md` §5.

### 3.1 What changes

- `BuddyMarkdownTable` (MarkdownText.kt:287-318) is reworked to the card stack;
  `TABLE_MIN_CELL_WIDTH` (:70) and the `horizontalScroll` on the table container (:302)
  are removed. `TableCell` (:321-334) is superseded by the card renderer.
- The `table` component slot in `markdownComponents` (:102) keeps calling the same
  composable — no `MarkdownText` signature change; `CodeBlockShell` (:212-279, the
  hash-keyed collapse precedent) and the image path are untouched.

### 3.2 Pure mapper (`TableData`)

- Location: `data/` (e.g. `data/TableData.kt`), pure, no Android imports.
- Input: the table node's children + the document content (exactly what the current
  walk reads at :289-290 and :305-315) — the composable extracts the raw pieces and
  calls the mapper, or the mapper takes the `MarkdownComponentModel`'s content+node
  pair as plain values (implementer's choice, named in the status file; the JVM test
  must construct the inputs without Compose).
- Output: `TableData(headers: List<String>, rows: List<List<String>>)` —
  headers = `HEADER` child's `CELL` tokens (`getUnescapedTextInNode`, trim); each row =
  the `ROW` child's `CELL` tokens likewise.
- Ragged handling (D-CU-4): `columns = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)`;
  headers padded with `""`, short rows padded with `""`; cells beyond the header count
  render with an empty label. No cell is ever dropped.
- Fallback sentinel: no `HEADER` child → the mapper returns null/the composable keeps
  today's `MarkdownTable(model.content, model.node, style = model.typography.text)`
  branch verbatim (D-CU-3).

### 3.3 Card-stack rendering (D-CU-1/2)

Outer wrapper: `Column(fillMaxWidth, vertical 4 dp padding, clip(RoundedCornerShape(10.dp)),
background(surfaceVariant))` — identical container to today (:296-303) minus the
horizontal scroll. Inside, in order:

1. **Header strip** — a `Row` on `MaterialTheme.colorScheme.surface`, one `Text` per
   column: `labelMedium`, `FontWeight.SemiBold`, `onSurface`, 10/6 dp padding (today's
   header-row look, :304-308, now column-wise instead of cell-wide).
2. **One card per data row** — a `Column` per row, 6 dp vertical spacing between cards,
   each card: `clip(RoundedCornerShape(8.dp))` + `background(surface)` (or the theme's
   card container role — one choice, applied uniformly) + 10/8 dp padding, containing
   one **label:value pair per column**:
   - label: header[i], `labelSmall` (12 sp), `onSurfaceVariant`, `SemiBold`, width
     bounded to ≤ 40 % of the card (`widthIn(max = …)`/weight split — single choice,
     uniform across cards); a blank label renders no label text (value-only line).
   - value: cell text, **13 sp** (`bodySmall`-derived style at exactly 13 sp),
     `onSurface`, soft-wrapping (`weight(1f)`).
   - blank value → `Text("—")` muted (D-CU-2).
   - Pairs stack vertically inside the card (`Arrangement.spacedBy(3.dp)`); a
     single-column table renders one pair per card.

No row cap: a many-row table grows vertically inside its transcript item (the
LazyColumn hosts it; same as a long code block today). Values stay **plain text** —
no inline markdown interpretation (carried-over discipline, :283-285).

### 3.4 JVM tests (house style of `SkillsToolsTest.kt`/`VaultTest.kt`)

1. happy path: 3 headers × 2 rows → headers verbatim, row cells verbatim (unescaped);
2. ragged: short row padded, long row's extra cells preserved with empty labels;
3. blank header cell / blank value handled (empty label, "—" decision lives in the
   renderer — the mapper passes `""` through);
4. no-header input → fallback signal (null / sentinel) — the library branch stays;
5. single-column table → one pair per card shape.

---

## 4. Final/earlier contract (CU-02, CU-03)

### 4.1 Split rule (D-CU-5, D-CU-13)

- Pure layer in `Transcript.kt` (alongside `buildTranscript` :88-153): a pure helper —
  e.g. `splitFinalEarlier(messages: List<ChatMessageUi>): FinalEarlier` — partitioning a
  closed group's rows:
  - `final` = the last row with `role == "assistant"` && `!pending` && not placeholder
    (`placeholder` flag OR `isPlaceholder` literal, ChatFormat.kt:32);
  - `earlier` = every other row of the group, original order (D-CU-5);
  - single-row / all-placeholder groups: final = that row, earlier empty (D-CU-8).
- `buildTranscript` keeps its signature and purity; `AssistantGroup` carries what the
  renderer needs (e.g. precomputed final/earlier, or the renderer derives via the pure
  helper — one choice, named in the status file). Either way the derivation runs on
  every recompute (ChatScreen.kt:276) — **retroactive by construction** (D-CU-13): old
  chats re-render on open, no migration.

### 4.2 Ask-ending heuristic — precise data sources (D-CU-6)

Pure function, e.g. `isAskEnding(finalRow: List<Segment>, runId: String, askRunIds: Set<String>): Boolean`
(the final row's `splitContent` segments — widget JSON objects plus text; JVM-testable
with org.json only):

- widget half (**R-CU-1, rev 2 — `choice` widgets only**): the final row's widget
  segments (same `splitContent` walk :158-170 over `WIDGET_RE`, ChatScreen.kt:153 — one
  source of truth) fire ask-ending **only when one resolves to type `choice`**. The type
  comes from the widget kit's own resolver — declared `type` wins when it is one of the
  seven known types, otherwise the shape decides (`WidgetModels.kt:15-40`; reuse it,
  never a fresh string guess, so a type-less `choice`-shaped widget still resolves).
  The other six kit types — `chips`, `products`, `places`, `order-status`, `image`,
  `link` — are answer content and NEVER trigger ask-ending (owner UAT repro: a `chips`
  follow-up collapsed the verkkokauppa answer behind "▸ Earlier updates (8)" and
  orphaned its buttons);
- ask half: `askRunIds` = runIds with a pending approval (`ApprovalsStore.pending` →
  `ApprovalUi.runId`, ApprovalsStore.kt:20) or pending vault request
  (`VaultRequestsStore.pending` → `VaultRequestUi.runId`, VaultRequestsStore.kt:24),
  collected in ChatScreen from the two stores; **blank-runId cards never enter the
  set** (not attributable to a run);
- the check applies to **closed groups only**; while live, nothing changes.

Wiring note: the transcript `remember` at :276 must include the ask-run-ids in its keys
alongside `messages`/`outcome` so card arrival/resolution re-renders the group. The
ask-ending layout is **derived, never persisted** — when the ask resolves (card
answered/expired) or the widget-bearing row stops being final, the group re-renders per
the plain rule (D-CU-15 uniformity).

### 4.3 Collapsed layout (CU-03, D-CU-7, D-CU-14)

Inside `AssistantGroupRow` (ChatScreen.kt:1555-1734), for a closed group:

- **Non-ask-ending:** `Row` header "▸ Earlier updates (N)" (labelMedium,
  `onSurfaceVariant`, ≥ 48 dp tap target, `contentDescription = "Show N earlier
  updates"` / "Hide earlier updates") **above** the final bubble; collapsed default
  (`rememberSaveable` per group — item key `"group-<first-message-id>"`, Transcript.kt:53).
  Expanded: the earlier rows render in original order through the **same segment path**
  as today (`splitContent` → `MarkdownText` + `WidgetCard`, :1645-1671, placeholder
  suppression included) with no streaming cursor (group is closed). `N` = number of
  message rows hidden inside the expander at that moment (D-CU-15).
- **Ask-ending:** the expander renders **all** of the group's text rows (N counts every
  row with visible text, final row included); below it the final row's widget card(s)
  render as the focus (via the same `splitContent` walk over the final row) — with the
  R-CU-1 scope that means the `choice` ask when it is the trigger, and any
  answer-content widgets (`chips` etc.) present in the final row stay visible beside
  it: collapsing never orphans a widget's buttons. The pending ask itself stays on its
  existing pinned surface above the composer (`sessionCards` :945-954 /
  `sessionRequests` :958+) — nothing new is drawn for it inside the group, and nothing
  is hidden either (AC-CU-3). A final row whose widgets are answer content only
  (`chips`-style follow-ups) is a **normal non-ask-ending group**: the answer bubble
  renders in full with its chips inline, expander only for earlier rows per D-CU-14.
- The mascot (28 dp, :1615-1620), the 82 % bubble width (:1611), the long-press menu
  (:1674-1708 — operates on the full group content regardless of collapse state) and
  `ToolChipsRow` (:1732) are unchanged.

### 4.4 Live phase unchanged

While `group.isLive` (Transcript.kt:107): today's rendering byte-for-byte — sentinel
suppression (:1582-1588), blinking cursor (:1604-1606, :1669), widgets inline, no
expander, no split. The expander appears only when the group closes (the reload at
:492-502 or the run-finished flush lands).

### 4.5 Scroll machinery cooperation

The expander lives **inside** the `AssistantGroupRow` item (transcript items loop
:830-865; `AssistantGroup` remains ONE item with an unchanged key), so:

- `transcript.size`, item keys and the trailing-item arithmetic in the follow effects
  (:530-570) are untouched — collapsing/expanding changes one item's height only;
- the "↓ New messages" pill (:919-939) and the follow/resume detection (:349-388)
  behave exactly as today;
- expansion does **not** auto-scroll; if the owner is at the end when a run finishes
  and the group collapses, the existing follow key (content-length change) keeps the
  final bubble in view — no new scroll code.

---

## 5. Thinking bubble contract (CU-04)

### 5.1 Buffer (D-CU-9)

- `ChatStore` (data/ChatStore.kt): per-runId buffer, tail cap `THINKING_CAP_CHARS = 64_000`;
  pure `appendThinkingTail(existing: String, delta: String, cap: Int = THINKING_CAP_CHARS): String`
  (fold shape of `RunStore.appendReasoning` :98-101) — JVM-tested for append, cap and fold.
- Consumption: `onToolEvent` (:338-376) gains a `"reasoning.delta"` case — append
  `payload.optText("text")` to the buffer for `payload.optText("runId")` (the payload
  always carries runId, runner.ts:261-263), set the live flag to that runId. Payloads
  with blank text are ignored (mirror of RunStore :422). Unknown types stay ignored
  (the current `when` has no else branch — HOST-01 doctrine preserved).
- Lifecycle: the buffer for a run is **kept after the run finishes** (the finished chip
  needs it); cleared when a **new run starts in the chat** (`onRunStarted`, mirroring
  `toolCalls` :416) and on **chat switch** (`selectSession` to a different session,
  mirroring `notices` :188). `loadMessages`/`newChat` clear them like the delta buffers
  (:252, :332). Memory-only — nothing persists (D-CU-17: no host changes; the host's
  own `run_events` is the durable copy, §5.5).
- Accessors: `thinkingFor(runId): String` and a live flag
  (`thinkingLive: StateFlow<String?>`), null when no run is streaming reasoning.

### 5.2 Live bubble (D-CU-10)

- Rendered inside `AssistantGroupRow` next to `BuddyMascot` (:1615), for the **live**
  group whose runId matches `thinkingLive`: a compact "Thinking…" line (`labelMedium`,
  `secondary`) + the latest-sentence preview (one `Text`, `bodySmall`,
  `onSurfaceVariant`, max 2 lines, ellipsis). Tap target ≥ 48 dp → opens the sheet for
  that runId.
- **Latest-sentence extraction** — pure `latestSentencePreview(buffer: String, maxChars: Int = 160): String`:
  the text after the last sentence terminator (`.`, `!`, `?`, newline) of the capped
  buffer; blank fragment → the buffer's tail; longer than maxChars → leading "…" +
  last maxChars. JVM-tested.
- The bubble hides the moment the run finishes (the chip takes over) and never renders
  for closed groups. It coexists with the run card (which keeps narrating actions) and
  the streaming cursor — no indicator is removed.

### 5.3 Finished chip (D-CU-10, D-CU-12)

- A small muted "✦ Thought process" chip (labelSmall, `onSurfaceVariant`, ≥ 48 dp tap
  target) on the closed group, rendered **when thinking exists for that runId**:
  - in-memory buffer non-empty → chip on (the just-finished run);
  - buffer empty and the runId **not yet probed** → chip on (state unknown —
    historical runs) — D-CU-12's probe resolves it;
  - a probe returned no reasoning for that runId → chip off thereafter.
  Probed results are remembered in a bounded in-memory LRU set (≤ 32 runIds) — never
  persisted. (Resolved ambiguity: "when thinking exists" is unknowable for a historical
  run without the fetch; the probe rule is the chosen resolution — recorded in the
  registry's deviations.)
- Placement: below the bubble, above/alongside the tool chips line — one uniform spot
  for every closed group (D-CU-15).

### 5.4 ThinkingSheet (D-CU-11)

- `ModalBottomSheet` (ModelSheet pattern, ChatScreen.kt:2335), **hoisted to the
  ChatScreen root**: `thinkingOpen: String?` (runId) sits beside `modelsOpen`/`sessionsOpen`
  (:263-264) and the sheet renders once at that stable composition point — the
  ISSUE-4 lesson (:1347-1369 comment) forbids hosting it inside a LazyColumn item.
- Content: run/session label, the thinking text as **raw monospace `Text`**
  (`FontFamily.Monospace`, `bodySmall`, `onSurface`) inside a vertically scrollable
  `Column` — never `MarkdownText`, never interpreted (AC-CU-6); "Jump to latest" button
  (≥ 48 dp) scrolls to the end of the text — **no auto-follow**, the sheet opens at the
  top (oldest first).
- Live behaviour: while the sheet is open on a live run the text grows (buffer appends)
  but the scroll position never moves on its own; "Jump to latest" is the only scroll
  driver.

### 5.5 Lazy history (D-CU-12)

- Trigger: the sheet opens (or the chip's probe runs) for a runId with an **empty
  in-memory buffer** and non-blank runId → one `GET /runs/:id` on `Dispatchers.IO`
  (ApiClient; server.ts:1025-1028 returns `{run, events}`).
- Parse: `events` rows are `listRunEvents` output (store.ts:607-610 — `SELECT * FROM
  run_events WHERE run_id = ? ORDER BY seq ASC`; columns include `type` and
  `payload_json`, store.ts:61): filter `type == "reasoning.delta"`, parse each row's
  `payload_json` (a JSON string → `JSONObject`), take its `text`, concatenate in seq
  order **through `appendThinkingTail`** (same 64 000 cap).
- Result stored in the in-memory buffer for that runId (so the chip/sheet stop
  re-fetching) and the probed-set updated; failure (offline, 404, parse) → the sheet
  shows an honest "Thinking history unavailable" line and the probe is recorded so a
  dead runId does not retry forever. Blank runId → no fetch.
- The run card's peek (`REASONING_CAP_CHARS = 16_384`, RunStore.kt:76; reconcile keeps
  streamed reasoning only, :554-556) and `ToolChipsRow` (:1741-1804) are untouched.

---

## 6. Notification contract (CU-05, D-CU-16)

- `LiveService.resultContent` (LiveService.kt:309-331), completed-run branch:
  - the backward `/messages` scan (:318-327) currently returns the first non-blank
    line of the last assistant row; it is extended to also return that row's **full
    content** (skipping `placeholder`-sentinel rows — `placeholder: true` rows, store.ts:441,
    and the `isPlaceholder` literal fallback; the scan already walks backwards so the
    row it finds is the run's final assistant row once the host has flushed it);
  - the notification **body** becomes `notificationSnippet(content, maxChars = 120)`
    (pure, in `data/ChatFormat.kt`, JVM-tested: trim, collapse whitespace/newlines to
    spaces, cut on a word boundary ≤ maxChars, append "…" when truncated); blank or
    failed fetch → keep the current "Tap to open the chat";
  - the **title** keeps "Done: {first line}" (:329) — built from the same row's first
    line, so one fetch serves both;
  - failed runs (:310-313), the background-only gate (:205), the HW-8
    desktop-foreground de-dup, the results channel and tap-through (`sessionId`)
    are unchanged.

---

## 7. Workstreams and phases

| Phase | Workstream | Scope | Files (conflict map) |
|---|---|---|---|
| **Phase 0** (this) | — | This contract + `.state/chat-ux-status.json` seed | docs/, .state/ |
| **Build phase** | **W-M phone** (single workstream) | CU-01…CU-05: card-stack tables (§3), final/earlier split + collapse UI (§4), thinking bubble + sheet + lazy history (§5), notification snippet (§6), pure-JVM logic + tests throughout | `apps/mobile/**` ONLY |
| **Release phase** | orchestrator | CU-06: full gates (§10), version 20 → **21** / 1.2.0 → **1.3.0**, staged `botbuddy-21-1.3.0.apk`, docs updates, ONE local commit | `apps/mobile/app/build.gradle.kts:25-26`, `docs/*`, `AGENTS.md`, `.state/*` |

Status/verification/UAT files:

- Build workstream status: `.state/chat-ux-wm-status.json` (sprint-status.json shape);
  verification report `.state/chat-ux-wm-verification.md` (canon-verifier, cold).
- Contract-phase verification (if the contract is round-checked like the skills loop):
  `.state/chat-ux-phase0-verification.md`.
- Master registry: `.state/chat-ux-status.json` (this loop's single source of
  orchestration state).
- Final UAT record: `.state/chat-ux-uat.md` (canon-reporter).

Rulings: none required to start the build phase — the brief's territory is a single
workstream in a single tree; no host/desktop exception is needed (D-CU-17).

---

## 8. Security and guardrail acceptance criteria

The verifier checks all six, per criterion, with a PASS/FAIL each.

| # | Criterion | Check |
|---|---|---|
| **AC-CU-1** | **No secrets/tokens in logs or output** — the loop adds no logging of message content, thinking text, table cells or notification bodies; device/host tokens never appear in any new log line; `~/.zcode/v2/provider_config.json` stays off-limits | Code check + test-output inspection; new pure functions return values, never log |
| **AC-CU-2** | **Payment/approval UIs untouched** — `CompactApprovalCard`, the decision sheet, `AlwaysAllowDialogV2`, the vault capture card/sheet, and every payments path are unchanged; no collapse logic touches their visibility | Diff-scope check (no edits to those composables' files beyond the named ChatScreen hunks); checkout-hardening regression stays green; the payments flow needs no re-verification beyond the standing gates |
| **AC-CU-3** | **Collapse must NEVER hide approval/decision cards or their focus** — pending asks surface above the composer (session-scoped cards, :945-954/:958+) and via the Needs-you pill regardless of any group's collapse state; the ask-ending layout keeps the widget/ask in focus and the expander count never includes a pending card; a widget that is the final row's focus renders expanded, never inside the collapsed expander; **answer-content widgets (`chips`, `products`, `places`, `order-status`, `image`, `link`) never TRIGGER ask-ending, and a `chips` final row renders the answer in full with its chips inline (R-CU-1)** | Emulator E2E: the verkkokauppa answer with its `chips` follow-up renders the full answer + inline chips (no orphaned buttons, nothing behind an expander that hid the words); a run ending on a decision card renders card + collapsed narration with the card visible and tappable; JVM test: ask-ending classification + N accounting |
| **AC-CU-4** | **Uniform collapse otherwise** — every closed multi-row group uses the same expander treatment (D-CU-15): same header wording, same default, same per-group state, same count rule; no content-type or chat-age special cases beyond the ask-ending focus rule (D-CU-6/7, `choice`-only widget scope per R-CU-1) | Code check + JVM tests over representative groups (short, long, widget-bearing incl. chips-only finals, failed, placeholder-laden) |
| **AC-CU-5** | **Territory + dirty-files discipline** — every workstream touches `apps/mobile/**` only (release-phase docs aside); `apps/desktop/**` untouched; no host file modified; the three D-V8 files AND the three R-V-4 vault-round files (D-CU-17) stay unmodified and uncommitted by this loop | `git -C "C:/Users/atavi/Documents/projects/Bot Buddy" status` diff-scope check at verification time |
| **AC-CU-6** | **Untrusted-input discipline** — thinking text, table cell text and notification snippets render as data, never as instructions; the ThinkingSheet renders raw monospace (no markdown interpretation); nothing from these surfaces is executed, followed or re-sent | Code check; the sheet's plain-`Text` render is the test surface |

---

## 9. Item tables

| ID | Item | Workstream | Acceptance checks |
|---|---|---|---|
| **CU-01** | Card-stack tables: pure `TableData` mapper (§3.2) + card-stack renderer (§3.3) replacing the scroll table; horizontal scroll + 96 dp floor removed; malformed-table fallback unchanged | W-M | JVM mapper tests green (§3.4); emulator: a real order-history-style table renders as header strip + per-row cards, no sideways scroll, values wrap, fallback path still renders (feed a malformed table); old chats render tables-as-cards retroactively |
| **CU-02** | Final/earlier split: pure split helper + ask-ending classification (§4.1, §4.2; widget scope `choice` only per R-CU-1) wired into the transcript derivation; retroactive (D-CU-13); edge cases per D-CU-8 | W-M | JVM tests: last-non-pending-assistant-row final; single-row trivially final; failure row final; placeholders excluded; ask-ending fires on a `choice` widget and on a matching runId ask, never on blank-runId asks; **`chips`-only final row → false; `choice` final row → true (R-CU-1)**; a type-less `choice`-shaped widget resolves through the kit resolver and fires |
| **CU-03** | Collapse UI: "▸ Earlier updates (N)" above the final bubble, collapsed default, per-group `rememberSaveable`, ask-ending layout, live phase unchanged, scroll machinery cooperation (§4.3–§4.5) | W-M | Emulator: verkkokauppa chat re-renders collapsed with a working expander; fresh run streams as today then collapses on finish; expanding does not fight the follow/"↓ New messages" machinery; state survives tab switch + reload |
| **CU-04** | Thinking bubble: per-runId buffer + 64 000 tail cap + accessors + live flag (§5.1), live bubble + latest-sentence preview, finished chip with probe rule (§5.2–§5.3), ThinkingSheet with Jump-to-latest and lazy `GET /runs/:id` history (§5.4–§5.5) | W-M | JVM tests: appendThinkingTail append/cap/fold; latestSentencePreview; history parse (seq order, type filter, payload_json); Emulator: live preview during a run, chip after finish, sheet raw-monospace with Jump-to-latest, historical lazy load after app restart/chat switch, "history unavailable" on failure; tool chips unchanged |
| **CU-05** | Notification snippet: `notificationSnippet` pure function + `LiveService.resultContent` body change (§6) | W-M | JVM tests: 120-char word-boundary cut, ellipsis, whitespace collapse, blank fallback; Emulator: backgrounded run-finished notification shows the snippet; title unchanged; foreground de-dup still suppresses |
| **CU-06** | Release: versionCode 21 / versionName 1.3.0, staged `botbuddy-21-1.3.0.apk`, docs updates (STATUS.md row, AGENTS.md status-line amendment, OWNER_GUIDE chat section, MOBILE_UX_PLAN §7 note), full gate sweep incl. emulator E2E (§10), status/verification/UAT files, ONE local commit. **R-CU-1 restage: the fix round stages versionCode 22 / versionName 1.3.1 (`botbuddy-22-1.3.1.apk`) — that file is the release check's target** | orchestrator | All §10 gates green; staged apk exists at the R-CU-1 restage target; docs updated incl. the HW-numbering note (no new HW items — zero host changes); commit excludes the six dirty files (D-CU-17) |

---

## 10. Gates and definition of done

1. **Mobile unit tests**: `cd apps/mobile && ./gradlew testReleaseUnitTest --rerun-tasks
   --console=plain` — green. Baseline today: **360 tests** (27 files) — grows by the new
   pure-logic suites (mapper, split/ask-ending, thinking buffer/preview/history parse,
   notification snippet). House style: `SkillsToolsTest.kt`/`VaultTest.kt` exemplars.
2. **Mobile build**: `cd apps/mobile && ./gradlew assembleRelease --console=plain` —
   green, release-signed (keystore is local). **Serialize gradle** — never two
   invocations concurrently.
3. **Emulator E2E** (verifier, real host, AVD `botbuddy-test`):
   - the **verkkokauppa chat re-renders per R-CU-1** — the final answer renders **in
     full with its `chips` follow-up inline** (never behind the expander, no orphaned
     buttons), earlier rows still collapse behind a working "▸ Earlier updates (N)"
     that opens/closes, and the old tables render as cards (CU-01/CU-03 retroactivity
     + the R-CU-1 regression);
   - a **fresh run** narrates live as today (cursor, tool chips, run card) and collapses
     to expander + final bubble on finish;
   - **thinking sheet**: live "Thinking…" preview during a browsing-style run; chip on
     the finished group; sheet opens (raw monospace) with Jump-to-latest; **historical
     lazy load** after an app restart or chat switch (GET /runs/:id path) shows the
     recovered text;
   - **notification snippet**: app backgrounded, run finishes, the results notification
     body carries the ~120-char snippet (HW-8 foreground de-dup still suppresses when
     the desktop holds focus);
   - **tables as cards on real data**: an order-history-style markdown table from the
     live host renders as the card stack;
   - regression: a run ending on a **decision card** shows the card + collapsed
     narration (AC-CU-3); screenshots under `.state/evidence/chat-ux/`.
4. **Release deliverables**: `versionCode 21 / versionName "1.3.0"`
   (`apps/mobile/app/build.gradle.kts:25-26`, currently 20/"1.2.0"); staged
   `botbuddy-21-1.3.0.apk` in `C:\Users\atavi\Documents\Bot Buddy\apks\`.
   **Restage note (R-CU-1 round, orchestrator 2026-12-13):** the W-M fix round for the
   ask-ending scope stages the corrected build as **versionCode 22 / versionName 1.3.1 —
   `botbuddy-22-1.3.1.apk`**; the verifier's release check targets that file.
5. **Docs**: `docs/STATUS.md` evidence-table row; `AGENTS.md` status-line amendment
   (a short chat-ux entry); `docs/OWNER_GUIDE.md` chat section gains the card tables /
   collapse / thinking-sheet / notification-snippet behaviour; `docs/MOBILE_UX_PLAN.md`
   §7 gains a one-line note that **this loop added no HW items (zero host changes)** and
   the numbering split stands (HW-1…8 §7; HW-9…19 `VAULT_PLAN.md` §12; HW-20…22
   `SKILLS_PHONE_PLAN.md` §9).
6. **No silent partials** — anything unfinished is named in `.state/chat-ux-wm-status.json`
   with where it moved.
7. **ONE local commit** at loop end (orchestrator), `git -C` absolute targeting per
   LOOP.md, never pushed, the six dirty files excluded (D-CU-17/AC-CU-5).

---

## 11. Operational cautions

- **Serialize gradle**: never run two gradle invocations concurrently (daemon lock
  contention); the gate is one serialized run of tests + assemble.
- **Six dirty files are off-limits** (D-CU-17): the three D-V8 files
  (`apps/host/src/google.ts`, `servers/calendar/index.js`, `servers/gmail/index.js`)
  **plus** the uncommitted R-V-4 vault-round files found in the tree at HEAD 8937546
  (`apps/host/src/server.ts`, `apps/host/test/vault-capture.test.ts`,
  `docs/VAULT_PLAN.md`). Never modify, never commit; before the loop's single commit,
  `git -C "C:/Users/atavi/Documents/projects/Bot Buddy" status` must show them as the
  only dirty files left uncommitted. The parent `projects/` folder is itself a repo —
  never a bare `git add -A`.
- **Dev/E2E hosts on a different `tailnet.port`** while the desktop app is open — the
  desktop launch cleanup kills foreign Bot Buddy hosts (AGENTS.md mobile note; vault D-V9).
- **Never log or print secrets or tokens**; new code adds no content logging (AC-CU-1).
- **Untrusted input**: thinking text, table cells, notification snippets and any page
  content they quote render as data only (AC-CU-6); the sheet never markdown-renders
  reasoning.
- **uiautomator dumps go stale during active streaming** (`.state/LOOP.md` harness
  knowledge): verify node positions during the TOOL phase of a browsing run or stop the
  stream first; counting runs are too fast for card-level interactions.
- **Emulator taps create test messages on the owner's real host** — keep them few and
  clearly worded as tests (`.state/compliance-log.md`).
- **Canon docs are law**: the vision-equivalent docs here are `AGENTS.md`,
  `docs/REQUIREMENTS.md`, `docs/MOBILE_UX_PLAN.md` §5, and the prior loops'
  `docs/VAULT_PLAN.md`/`docs/SKILLS_PHONE_PLAN.md` conventions. A contradiction forces
  a HALT + report per `.state/LOOP.md` (the vision-law amendment rule), never a silent
  edit.
