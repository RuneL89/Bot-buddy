package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatMessageUi
import com.botbuddy.mobile.data.OutcomeStatus
import com.botbuddy.mobile.data.RunOutcome
import com.botbuddy.mobile.data.TranscriptItem
import com.botbuddy.mobile.data.buildTranscript
import com.botbuddy.mobile.data.parseIsoMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

/**
 * The transcript fold (R1-01): run grouping with the blank-runId fallback, date separators,
 * the outcome rows (done / failure with retry text / stopped), and ISO timestamp parsing.
 */
class TranscriptTest {

    private val zone = ZoneId.of("UTC")
    private val locale = Locale.ENGLISH
    // Fixed "now": 2026-12-04 12:00 UTC — a Friday, so "d MMM" labels are deterministic.
    private val nowMs = parseIsoMs("2026-12-04T12:00:00.000Z")

    private fun transcript(messages: List<ChatMessageUi>, outcome: RunOutcome? = null) =
        buildTranscript(messages, outcome, nowMs = nowMs, zone = zone, locale = locale)

    @Test
    fun `iso stamps parse to epoch millis and garbage parses to zero`() {
        assertEquals(1796299200000L, parseIsoMs("2026-12-03T12:00:00.000Z"))
        // No fractional seconds is still a valid ISO instant.
        assertTrue(parseIsoMs("2026-12-03T12:00:00Z") > 0)
        assertEquals(0L, parseIsoMs(""))
        assertEquals(0L, parseIsoMs("not a date"))
    }

    @Test
    fun `consecutive assistant messages with one runId form a single group`() {
        val items = transcript(
            listOf(
                BuildChatMessage.user("find me a sweater", at = "2026-12-04T10:00:00.000Z"),
                BuildChatMessage.assistant("Looking…", runId = "run1", at = "2026-12-04T10:00:05.000Z"),
                BuildChatMessage.assistant("Found some.", runId = "run1", at = "2026-12-04T10:00:10.000Z"),
            ),
        )
        val groups = items.filterIsInstance<TranscriptItem.AssistantGroup>()
        assertEquals(1, groups.size)
        assertEquals(2, groups.first().messages.size)
        assertEquals("run1", groups.first().runId)
    }

    @Test
    fun `a different runId starts a new group`() {
        val items = transcript(
            listOf(
                BuildChatMessage.assistant("part one", runId = "run1", at = "2026-12-04T10:00:05.000Z"),
                BuildChatMessage.assistant("part two", runId = "run2", at = "2026-12-04T10:01:05.000Z"),
            ),
        )
        assertEquals(2, items.filterIsInstance<TranscriptItem.AssistantGroup>().size)
    }

    @Test
    fun `a user message breaks the group`() {
        val items = transcript(
            listOf(
                BuildChatMessage.assistant("a", runId = "run1", at = "2026-12-04T10:00:05.000Z"),
                BuildChatMessage.user("stop", at = "2026-12-04T10:00:30.000Z"),
                BuildChatMessage.assistant("b", runId = "run1", at = "2026-12-04T10:01:00.000Z"),
            ),
        )
        assertEquals(2, items.filterIsInstance<TranscriptItem.AssistantGroup>().size)
        assertEquals(1, items.filterIsInstance<TranscriptItem.UserMessage>().size)
    }

    @Test
    fun `blank runId joins the open group - the live streaming tail`() {
        val items = transcript(
            listOf(
                BuildChatMessage.assistant("settled", runId = "run1", at = "2026-12-04T10:00:05.000Z"),
                // Delta rows carry no runId until the next /messages refetch.
                ChatMessageUi(id = "m3", role = "assistant", content = "still streaming", pending = true, runId = "", createdAtMs = nowMs),
            ),
        )
        val groups = items.filterIsInstance<TranscriptItem.AssistantGroup>()
        assertEquals(1, groups.size)
        assertTrue(groups.first().isLive)
        assertEquals(2, groups.first().messages.size)
    }

    @Test
    fun `date separators mark Today Yesterday and the date`() {
        val items = transcript(
            listOf(
                BuildChatMessage.user("two days ago", at = "2026-12-02T09:00:00.000Z"),
                BuildChatMessage.assistant("yesterday's reply", runId = "r", at = "2026-12-03T09:00:00.000Z"),
                BuildChatMessage.user("today", at = "2026-12-04T09:00:00.000Z"),
            ),
        )
        val separators = items.filterIsInstance<TranscriptItem.DateSeparator>().map { it.label }
        assertEquals(listOf("2 Dec", "Yesterday", "Today"), separators)
    }

    @Test
    fun `undated rows produce no separator and never a duplicate label`() {
        val items = transcript(
            listOf(
                ChatMessageUi(id = "m1", role = "user", content = "live send", pending = false, createdAtMs = 0L),
                ChatMessageUi(id = "m2", role = "assistant", content = "live reply", pending = true, createdAtMs = 0L),
            ),
        )
        assertEquals(0, items.filterIsInstance<TranscriptItem.DateSeparator>().size)
        assertEquals(2, items.size)
    }

    @Test
    fun `a completed run shows a summary row with the group's first-to-last duration`() {
        val outcome = RunOutcome("s", OutcomeStatus.COMPLETED, finishedAtMs = nowMs)
        val items = transcript(
            listOf(
                BuildChatMessage.user("go", at = "2026-12-04T10:00:00.000Z"),
                BuildChatMessage.assistant("step", runId = "run1", at = "2026-12-04T10:00:10.000Z"),
                BuildChatMessage.assistant("done", runId = "run1", at = "2026-12-04T10:02:51.000Z"),
            ),
            outcome,
        )
        val last = items.last()
        assertTrue(last is TranscriptItem.RunSummaryRow)
        assertEquals(161_000L, (last as TranscriptItem.RunSummaryRow).durationMs)
    }

    @Test
    fun `a failed run shows the error and the last user text for retry`() {
        val outcome = RunOutcome("s", OutcomeStatus.FAILED, finishedAtMs = nowMs, error = "laptop said no")
        val items = transcript(
            listOf(
                BuildChatMessage.user("first ask", at = "2026-12-04T10:00:00.000Z"),
                BuildChatMessage.user("retry ask", at = "2026-12-04T10:01:00.000Z"),
                BuildChatMessage.assistant("nope", runId = "run1", at = "2026-12-04T10:01:05.000Z"),
            ),
            outcome,
        )
        val failure = items.filterIsInstance<TranscriptItem.FailureRow>().single()
        assertEquals("laptop said no", failure.error)
        assertEquals("retry ask", failure.retryText)
    }

    @Test
    fun `a cancelled run shows the stopped row`() {
        val outcome = RunOutcome("s", OutcomeStatus.STOPPED, finishedAtMs = nowMs)
        val items = transcript(
            listOf(BuildChatMessage.user("hi", at = "2026-12-04T10:00:00.000Z")),
            outcome,
        )
        assertTrue(items.last() is TranscriptItem.StoppedRow)
    }

    @Test
    fun `no outcome means no row after the last group`() {
        val items = transcript(
            listOf(BuildChatMessage.assistant("a", runId = "run1", at = "2026-12-04T10:00:05.000Z")),
        )
        assertTrue(items.last() is TranscriptItem.AssistantGroup)
    }

    @Test
    fun `keys stay unique and stable across a streaming delta`() {
        val before = transcript(
            listOf(BuildChatMessage.assistant("a", runId = "run1", at = "2026-12-04T10:00:05.000Z")),
        ).map { it.key }
        val after = transcript(
            listOf(
                BuildChatMessage.assistant("a", runId = "run1", at = "2026-12-04T10:00:05.000Z"),
                ChatMessageUi(id = "m2", role = "assistant", content = "b", pending = true, runId = "", createdAtMs = nowMs),
            ),
        ).map { it.key }
        // The group keeps its key (first message id) when the tail streams in, so the
        // LazyColumn never rebuilds the row mid-stream.
        assertEquals(before, after)
    }
}

/** Tiny builder so the tests read like the transcript they describe. */
private object BuildChatMessage {
    fun user(content: String, at: String) = ChatMessageUi(
        id = "u-$content",
        role = "user",
        content = content,
        pending = false,
        runId = "",
        createdAtMs = parseIsoMs(at),
    )

    fun assistant(content: String, runId: String, at: String) = ChatMessageUi(
        id = "a-$content",
        role = "assistant",
        content = content,
        pending = false,
        runId = runId,
        createdAtMs = parseIsoMs(at),
    )
}
