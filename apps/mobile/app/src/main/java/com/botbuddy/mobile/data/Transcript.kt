package com.botbuddy.mobile.data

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
     */
    data class AssistantGroup(
        val runId: String,
        val messages: List<ChatMessageUi>,
        val isLive: Boolean,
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
 *    failure with a retry affordance, or the stopped marker (WORK-09, CHAT-12).
 *
 * Pure and cheap: a single pass building lists, safe to re-run on every streamed delta.
 */
fun buildTranscript(
    messages: List<ChatMessageUi>,
    outcome: RunOutcome?,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): List<TranscriptItem> {
    val items = mutableListOf<TranscriptItem>()
    var open: MutableList<ChatMessageUi>? = null
    var lastDay: Long? = null
    val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)

    fun closeGroup() {
        val group = open
        open = null
        if (group.isNullOrEmpty()) return
        items += TranscriptItem.AssistantGroup(
            runId = group.first().runId,
            messages = group.toList(),
            isLive = group.any { it.pending },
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
