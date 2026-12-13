package com.botbuddy.mobile.data

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How a finished run ended, as the chat should present it (WORK-09). */
enum class OutcomeStatus { COMPLETED, FAILED, STOPPED }

/**
 * The outcome of the run that just finished, recorded by [ChatStore.onRunFinished]. The
 * chat keeps only the latest one: it renders as a row under the last reply group and is
 * cleared as soon as a new send or run starts (sprint-3 contract, R1-01).
 */
data class RunOutcome(
    val sessionId: String,
    val status: OutcomeStatus,
    val finishedAtMs: Long,
    val error: String = "",
    /** When the run started (send receipt / run.started) — 0 for reloaded history. */
    val startedAtMs: Long = 0,
    /** F-21: tool calls the run made — the summary row's "· N steps". */
    val steps: Int = 0,
    /** F-21: decisions answered during the run — the summary row's "· 1 ask". */
    val asks: Int = 0,
    /**
     * CU-10 (docs/ANSWER_CLASSIFIER_PLAN.md §5.1): the id of the run that finished, from
     * the `run.finished` payload — the classification retry trigger (1) captures it so the
     * just-finished run's group can be folded as soon as its labels land.
     */
    val runId: String = "",
)

/** Host `createdAt` values are ISO instants; anything unreadable means "time unknown". */
fun parseIsoMs(iso: String): Long =
    runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)

/** One renderable row of the chat transcript (R1-01). */
sealed interface TranscriptItem {
    /** Stable LazyColumn key. */
    val key: String

    /** Small muted centered label — Today / Yesterday / "4 Dec". */
    data class DateSeparator(val label: String, private val dayEpoch: Long) : TranscriptItem {
        override val key: String get() = "date-$dayEpoch"
    }

    /**
     * Consecutive assistant messages of one run, drawn as a single bubble with one mascot
     * (CHAT-01, REQ-01). [isLive] is true while any of its messages is still streaming.
     *
     * CU-11 (docs/ANSWER_CLASSIFIER_PLAN.md §5.2, superseding CU-02's final/earlier split):
     * closed groups carry the LABEL-DRIVEN fold — [answerRows] are the rows that render
     * visible (original order) and [progressRows] are the rows folded behind
     * "▸ Earlier updates (N)" (original order). A fold exists ONLY when a ready label set
     * says so (D-AC-1): until labels arrive — or on any classification failure — every
     * non-placeholder row is an answer row and [progressRows] is empty. Missing/unknown
     * labels bias to visible; placeholder rows are in neither list (sentinels are status,
     * not updates — D-CU-8 carried forward). Live groups carry [answerRows] = all rows and
     * an empty [progressRows] and render exactly as they stream.
     */
    data class AssistantGroup(
        val runId: String,
        val messages: List<ChatMessageUi>,
        val isLive: Boolean,
        val answerRows: List<ChatMessageUi>,
        val progressRows: List<ChatMessageUi>,
    ) : TranscriptItem {
        override val key: String get() = "group-${messages.first().id}"
    }

    data class UserMessage(val message: ChatMessageUi) : TranscriptItem {
        override val key: String get() = "user-${message.id}"
    }

    /** "✓ Done · 2 m 41 s · 9 steps · 1 ask" after a completed run (F-21; zero parts omitted). */
    data class RunSummaryRow(val durationMs: Long, val steps: Int = 0, val asks: Int = 0) : TranscriptItem {
        override val key: String get() = "run-summary"
    }

    /** "⚠ Buddy hit a problem: … · Retry" after a failed run. */
    data class FailureRow(val error: String, val retryText: String) : TranscriptItem {
        override val key: String get() = "run-failure"
    }

    /** "— stopped by you —" (WORK-09). */
    data class StoppedRow(val error: String) : TranscriptItem {
        override val key: String get() = "run-stopped"
    }
}

/**
 * Folds the raw `/messages` list into the desktop's transcript shape:
 *
 *  - consecutive assistant messages of one run form one group; a user message breaks any
 *    group; a blank runId (live deltas carry none) joins the group that is open, so the
 *    streaming tail merges into the run it belongs to;
 *  - a date separator precedes the first row of each new local day (CHAT-04);
 *  - a fresh run outcome renders one row after the last group — done with its duration,
 *    failure with a retry affordance, or the stopped marker (WORK-09, CHAT-12);
 *  - a closed group folds `progress`-labeled rows per the run's ready classification
 *    ([labels]: runId → messageId → "answer"|"progress"); without labels nothing folds
 *    (CU-11, docs/ANSWER_CLASSIFIER_PLAN.md §5.2).
 *
 * Pure and cheap: a single pass building lists, safe to re-run on every streamed delta.
 */
fun buildTranscript(
    messages: List<ChatMessageUi>,
    outcome: RunOutcome?,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    labels: Map<String, Map<String, String>> = emptyMap(),
): List<TranscriptItem> {
    val items = mutableListOf<TranscriptItem>()
    var open: MutableList<ChatMessageUi>? = null
    var lastDay: Long? = null
    val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)

    fun closeGroup() {
        val group = open
        open = null
        if (group.isNullOrEmpty()) return
        val live = group.any { it.pending }
        // CU-11: the fold is label-driven (D-AC-2 — the retired splitFinalEarlier
        // heuristic's replacement). Live groups keep every row as-is; a closed group
        // folds only what a ready label set for its run marks `progress` — an absent set
        // (never requested / loading / unavailable) leaves everything visible.
        val (answerRows, progressRows) = if (live) {
            group.toList() to emptyList()
        } else {
            foldByLabels(group, labels[group.first().runId].orEmpty())
        }
        items += TranscriptItem.AssistantGroup(
            runId = group.first().runId,
            messages = group.toList(),
            isLive = live,
            answerRows = answerRows,
            progressRows = progressRows,
        )
    }

    fun separatorBefore(createdAtMs: Long) {
        if (createdAtMs <= 0L) return
        val day = LocalDate.ofInstant(Instant.ofEpochMilli(createdAtMs), zone)
        if (day.toEpochDay() == lastDay) return
        lastDay = day.toEpochDay()
        items += TranscriptItem.DateSeparator(label = dayLabel(day, today, locale), dayEpoch = day.toEpochDay())
    }

    for (message in messages) {
        if (message.role == "user") {
            closeGroup()
            separatorBefore(message.createdAtMs)
            items += TranscriptItem.UserMessage(message)
            continue
        }
        val current = open
        val joins = current != null &&
            (message.runId.isBlank() || current.first().runId.isBlank() || current.first().runId == message.runId)
        if (joins) {
            current?.add(message)
        } else {
            closeGroup()
            separatorBefore(message.createdAtMs)
            open = mutableListOf(message)
        }
    }
    closeGroup()

    when (outcome?.status) {
        OutcomeStatus.COMPLETED -> items += TranscriptItem.RunSummaryRow(
            runDurationMs(outcome, items),
            steps = outcome.steps,
            asks = outcome.asks,
        )
        OutcomeStatus.FAILED -> items += TranscriptItem.FailureRow(
            error = outcome.error.ifBlank { "something went wrong on the laptop" },
            retryText = messages.lastOrNull { it.role == "user" }?.content.orEmpty(),
        )
        OutcomeStatus.STOPPED -> items += TranscriptItem.StoppedRow(error = outcome.error)
        null -> Unit
    }
    return items
}

/**
 * Duration shown on the summary row. Live runs know their true elapsed (started → finished);
 * message-timestamp spread is only the history fallback — the host writes a batch of rows at
 * completion, so their spread can read as "0 s" while the run took minutes (sprint-6 ISSUE-1).
 */
private fun runDurationMs(outcome: RunOutcome?, items: List<TranscriptItem>): Long {
    val fromOutcome = outcome?.let { o ->
        if (o.startedAtMs > 0 && o.finishedAtMs > o.startedAtMs) o.finishedAtMs - o.startedAtMs else 0L
    } ?: 0L
    if (fromOutcome > 0L) return fromOutcome
    return lastGroupDurationMs(items)
}

/** Duration shown on the summary row: first-to-last message time of the last group. */
private fun lastGroupDurationMs(items: List<TranscriptItem>): Long {
    val group = items.lastOrNull { it is TranscriptItem.AssistantGroup } as? TranscriptItem.AssistantGroup
        ?: return 0L
    val times = group.messages.map { it.createdAtMs }.filter { it > 0L }
    if (times.size < 2) return 0L
    return (times.max() - times.min()).coerceAtLeast(0L)
}

private fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofPattern("d MMM", locale))
}

/**
 * CU-11's pure label-driven fold (docs/ANSWER_CLASSIFIER_PLAN.md §5.2, D-AC-2 — the retired
 * `splitFinalEarlier` last-row heuristic's replacement): over one closed group's rows and
 * its run's ready label map (messageId → label), [answerRows] are everything not labeled
 * `progress` (original order) and [progressRows] the rows that fold behind
 * "▸ Earlier updates (N)" (original order).
 *
 * Visibility bias everywhere (D-AC-1/D-AC-3): a row with a missing or unknown label entry
 * is VISIBLE — the expander exists only when a ready label set explicitly says `progress`,
 * and an empty label map (never requested / loading / unavailable) folds nothing.
 * Placeholder rows never render and never count in either list (D-CU-8 carried forward;
 * the host never labels them either) — they leave `messages` for this partition only, so
 * N = progressRows.size is exactly the rows hidden. Trailing non-assistant rows (rare host
 * system rows like "Owner follow-ups delivered", server.ts resume notices) carry no label
 * and ride visible with [answerRows] — the bias default. Failure rows are ordinary rows:
 * before labels land they are visible like everything else.
 *
 * Pure over the `/messages` rows, so it re-derives on every transcript recompute — old
 * chats re-render the moment their labels arrive, with no migration and no stored flag.
 */
fun foldByLabels(
    rows: List<ChatMessageUi>,
    labels: Map<String, String>,
): Pair<List<ChatMessageUi>, List<ChatMessageUi>> {
    val renderable = rows.filterNot { isPlaceholderRow(it) }
    val progress = renderable.filter { labels[it.id] == "progress" }
    val answer = renderable.filterNot { labels[it.id] == "progress" }
    return answer to progress
}

/**
 * The widget type that counts as a genuine DECISION ask (§4.2 as amended, fix rounds 2-3):
 * a `choice` fence hands the owner a decision to make, so the group ends on an ask.
 * Everything else in the widget kit (products, places, image, link, order-status, chips)
 * is ANSWER content — a verkkokauppa answer ending in a follow-up `chips` row used to
 * collapse the WHOLE final answer behind "▸ Earlier updates (N)", leaving only orphaned
 * chip buttons. A chips row never ends a run as an ask on its own.
 */
const val ASK_WIDGET_TYPE = "choice"

/**
 * True when a parsed `bb-widget` segment is the ask kind ([ASK_WIDGET_TYPE]) — the lift
 * rule of D-AC-5: only CHOICE widgets render as the focus below the visible rows;
 * chips/products/places/order-status/image/link stay inline in their rows (answer content,
 * never ask triggers). Same kit resolver as [askWidgetFence].
 */
fun isAskWidget(widget: JSONObject): Boolean = inferWidgetType(widget) == ASK_WIDGET_TYPE

/**
 * True when [content] carries a `bb-widget` fence of the ask kind ([ASK_WIDGET_TYPE]).
 * The type resolves through the kit's OWN [inferWidgetType] (D-CU-6, fix round 3): the
 * declared `type` wins when it is a known one, otherwise the SHAPE decides — so a type-less
 * `{"options":[…]}` widget and an unknown-declared-type choice shape both fire ask-ending,
 * exactly as the chat renders them. Parses the fence bodies with the same shape the bubble
 * splitter uses (same [WIDGET_RE], same trim + JSONObject-or-skip), so a fence the chat
 * renders as a widget is exactly a fence this reads — a fence that is not a JSON object
 * renders as text and is never an ask.
 */
fun askWidgetFence(content: String): Boolean {
    for (match in WIDGET_RE.findAll(content)) {
        val json = runCatching { JSONObject(match.groupValues[1].trim()) }.getOrNull() ?: continue
        if (isAskWidget(json)) return true
    }
    return false
}

/**
 * The ask-focus rule, re-based to the group's VISIBLE rows (CU-12, D-AC-5 — supersedes
 * CU-02's final-row heuristic, which the retired `isAskEnding` carried): a closed group
 * ended by handing the owner something to act on when EITHER any of its ANSWER rows
 * carries an ask widget fence ([askWidgetFence] — `choice` only; chips/products/… are
 * answer content and never trigger it on their own; fences inside folded [progressRows]
 * never fire — folded widgets render dimmed in the expander, never as focus) OR a pending
 * approval/vault request exists for this run ([askRunIds] holds the run ids of the pending
 * asks, collected in ChatScreen; blank-runId cards never enter the set because they cannot
 * be attributed to a run). Generalized from "the final row" to ANY answer row: a choice
 * the model asked mid-answer is still the thing the eye should land on. Only `progress`
 * rows collapse; answer text stays visible above the lifted widget in every state. Pure —
 * the layout it drives is derived, never persisted.
 */
fun isAskEndingGroup(group: TranscriptItem.AssistantGroup, askRunIds: Set<String>): Boolean =
    group.answerRows.any { askWidgetFence(it.content) } ||
        (group.runId.isNotBlank() && group.runId in askRunIds)
