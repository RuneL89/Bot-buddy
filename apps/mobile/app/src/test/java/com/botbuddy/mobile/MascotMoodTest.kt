package com.botbuddy.mobile

import com.botbuddy.mobile.data.HAPPY_HOLD_MS
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.OutcomeStatus
import com.botbuddy.mobile.data.RunOutcome
import com.botbuddy.mobile.data.mascotMoodFor
import org.junit.Assert.assertEquals
import org.junit.Test

/** The full mood matrix (plan §5.4, REQ-01): what Buddy's face shows in every chat state. */
class MascotMoodTest {

    private fun outcome(status: OutcomeStatus, shownAt: Long) =
        RunOutcome("s1", status, finishedAtMs = shownAt)

    @Test
    fun `nothing happening is idle`() {
        assertEquals(
            Mood.IDLE,
            mascotMoodFor(running = false, streaming = false, pendingDecisions = 0, linkLive = true, lastOutcome = null, outcomeShownAtMs = null, nowMs = 0L),
        )
    }

    @Test
    fun `a run before the first token is listening`() {
        assertEquals(
            Mood.LISTENING,
            mascotMoodFor(running = true, streaming = false, pendingDecisions = 0, linkLive = true, lastOutcome = null, outcomeShownAtMs = null, nowMs = 0L),
        )
    }

    @Test
    fun `streaming text is speaking`() {
        assertEquals(
            Mood.SPEAKING,
            mascotMoodFor(running = true, streaming = true, pendingDecisions = 0, linkLive = true, lastOutcome = null, outcomeShownAtMs = null, nowMs = 0L),
        )
    }

    @Test
    fun `a waiting decision outranks everything but offline`() {
        val base = { running: Boolean, streaming: Boolean ->
            mascotMoodFor(running, streaming, pendingDecisions = 1, linkLive = true, lastOutcome = null, outcomeShownAtMs = null, nowMs = 0L)
        }
        assertEquals(Mood.ALERT, base(true, true))
        assertEquals(Mood.ALERT, base(true, false))
        assertEquals(Mood.ALERT, base(false, false))
    }

    @Test
    fun `a completion is happy for the hold then idle`() {
        val shownAt = 10_000L
        assertEquals(
            Mood.HAPPY,
            mascotMoodFor(false, false, 0, true, outcome(OutcomeStatus.COMPLETED, shownAt), shownAt, shownAt + 500),
        )
        // The exact hold boundary still reads happy.
        assertEquals(
            Mood.HAPPY,
            mascotMoodFor(false, false, 0, true, outcome(OutcomeStatus.COMPLETED, shownAt), shownAt, shownAt + HAPPY_HOLD_MS),
        )
        assertEquals(
            Mood.IDLE,
            mascotMoodFor(false, false, 0, true, outcome(OutcomeStatus.COMPLETED, shownAt), shownAt, shownAt + HAPPY_HOLD_MS + 1),
        )
    }

    @Test
    fun `a failure is concerned until the next message clears the outcome`() {
        val shownAt = 10_000L
        assertEquals(
            Mood.CONCERNED,
            mascotMoodFor(false, false, 0, true, outcome(OutcomeStatus.FAILED, shownAt), shownAt, shownAt + 60_000),
        )
    }

    @Test
    fun `a cancelled run is concerned the same as a failure`() {
        val shownAt = 10_000L
        assertEquals(
            Mood.CONCERNED,
            mascotMoodFor(false, false, 0, true, outcome(OutcomeStatus.STOPPED, shownAt), shownAt, shownAt + 100),
        )
    }

    @Test
    fun `a down link is offline above every other state`() {
        val shownAt = 10_000L
        assertEquals(Mood.OFFLINE, mascotMoodFor(true, true, 1, false, null, null, 0L))
        assertEquals(Mood.OFFLINE, mascotMoodFor(false, false, 0, false, outcome(OutcomeStatus.COMPLETED, shownAt), shownAt, shownAt + 10))
    }
}
