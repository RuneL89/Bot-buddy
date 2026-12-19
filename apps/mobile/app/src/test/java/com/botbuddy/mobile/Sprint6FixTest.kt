package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatMessageUi
import com.botbuddy.mobile.data.OutcomeStatus
import com.botbuddy.mobile.data.RunCardStatus
import com.botbuddy.mobile.data.RunOutcome
import com.botbuddy.mobile.data.RunState
import com.botbuddy.mobile.data.TranscriptItem
import com.botbuddy.mobile.data.buildTranscript
import com.botbuddy.mobile.data.stripLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint-6 fix round (verifier round 1): the connection-lost sentence and the outcome-based
 * summary duration.
 */
class Sprint6FixTest {

    private fun state(status: RunCardStatus, startedAt: Long = 1_000L) = RunState(
        sessionId = "s1",
        status = status,
        startedAtMs = startedAt,
        runId = "r1",
        lastEventAtMs = startedAt + 500,
        currentAction = "Searching Boozt",
    )

    @Test
    fun stripLine_says_connection_lost_in_words() {
        val line = stripLine(state(RunCardStatus.RUNNING), nowMs = 2_000L, status = RunCardStatus.CONNECTION_LOST)
        assertTrue(line, line.startsWith("Connection lost"))
        assertTrue(line, line.contains("still working"))
    }

    @Test
    fun stripLine_defaults_to_the_state_status() {
        assertEquals("Searching Boozt · <1 s", stripLine(state(RunCardStatus.RUNNING), nowMs = 1_200L))
    }

    @Test
    fun stripLine_still_reassurance_after_ten_seconds() {
        val line = stripLine(state(RunCardStatus.RUNNING), nowMs = 1_000L + 11_000L, status = RunCardStatus.RUNNING)
        assertTrue(line, line.startsWith("Still searching Boozt — 11 s"))
    }

    private fun msg(id: String, role: String, runId: String, at: Long) =
        ChatMessageUi(id = id, role = role, content = "body $id", pending = false, queued = false, runId = runId, createdAtMs = at)

    private fun transcript(outcome: RunOutcome?, messages: List<ChatMessageUi>): List<TranscriptItem> =
        buildTranscript(messages, outcome)

    @Test
    fun summary_row_uses_outcome_duration_over_message_spread() {
        // Host writes the reply rows in one batch: their spread (1 s) is not the run time (62 s).
        val outcome = RunOutcome(
            sessionId = "s1",
            status = OutcomeStatus.COMPLETED,
            finishedAtMs = 62_000L,
            startedAtMs = 0L + 1_000L,
        )
        val messages = listOf(
            msg("u1", "user", "r1", 1_000L),
            msg("a1", "assistant", "r1", 61_500L),
            msg("a2", "assistant", "r1", 62_000L),
        )
        val rows = transcript(outcome, messages)
        val summary = rows.filterIsInstance<TranscriptItem.RunSummaryRow>().single()
        assertEquals(61_000L, summary.durationMs)
    }

    @Test
    fun summary_row_falls_back_to_message_spread_without_a_start_time() {
        val outcome = RunOutcome(
            sessionId = "s1",
            status = OutcomeStatus.COMPLETED,
            finishedAtMs = 0L,
            startedAtMs = 0L,
        )
        val messages = listOf(
            msg("u1", "user", "r1", 1_000L),
            msg("a1", "assistant", "r1", 3_000L),
            msg("a2", "assistant", "r1", 7_000L),
        )
        val rows = transcript(outcome, messages)
        // The fallback spread counts the last assistant GROUP only (the user message breaks it).
        val summary = rows.filterIsInstance<TranscriptItem.RunSummaryRow>().single()
        assertEquals(4_000L, summary.durationMs)
    }
}
