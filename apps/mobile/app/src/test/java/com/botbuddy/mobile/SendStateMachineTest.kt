package com.botbuddy.mobile

import com.botbuddy.mobile.data.ComposerButtonMode
import com.botbuddy.mobile.data.SendState
import com.botbuddy.mobile.data.composerButtonMode
import com.botbuddy.mobile.data.confirmed
import com.botbuddy.mobile.data.failed
import com.botbuddy.mobile.data.posted
import com.botbuddy.mobile.data.retry
import com.botbuddy.mobile.data.send
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The send pipeline's every transition (R0-05): instant acknowledgment, queued vs delivered,
 * dedupe confirmation, manual-only retry, and the reconnect resolutions.
 */
class SendStateMachineTest {

    @Test
    fun `send from idle acknowledges instantly in flight`() {
        val state = SendState.Idle.send("find a sweater")
        assertEquals(SendState.InFlight("find a sweater"), state)
    }

    @Test
    fun `send from failed re-enters flight with the new text`() {
        val state = SendState.Failed("old text", "HTTP 500").send("new text")
        assertEquals(SendState.InFlight("new text"), state)
    }

    @Test
    fun `send while a wire is active is ignored`() {
        // One wire at a time: double-taps and retry-during-flight must not stack POSTs.
        assertEquals(SendState.InFlight("a"), SendState.InFlight("a").send("b"))
        assertEquals(SendState.Delivered("a"), SendState.Delivered("a").send("b"))
        assertEquals(SendState.Queued("a"), SendState.Queued("a").send("b"))
    }

    @Test
    fun `posted without queued flag is delivered`() {
        val state = SendState.InFlight("hi").posted(queued = false)
        assertEquals(SendState.Delivered("hi"), state)
    }

    @Test
    fun `posted with queued flag is queued`() {
        val state = SendState.InFlight("hi").posted(queued = true)
        assertEquals(SendState.Queued("hi"), state)
    }

    @Test
    fun `posted from a non-inflight state is a no-op`() {
        // A lost-response send already settled by the reconnect must not be overwritten by
        // the stale POST completing later.
        val failed = SendState.InFlight("hi").failed("connection lost")
        assertEquals(failed, failed.posted(queued = false))
    }

    @Test
    fun `confirmation clears delivered when the server copy exists`() {
        val state = SendState.InFlight("hi").posted(queued = false).confirmed(serverHasText = true)
        assertEquals(SendState.Idle, state)
    }

    @Test
    fun `confirmation clears queued when the server copy exists`() {
        val state = SendState.InFlight("hi").posted(queued = true).confirmed(serverHasText = true)
        assertEquals(SendState.Idle, state)
    }

    @Test
    fun `stays waiting when the server copy is not there yet`() {
        // Dedupe guard: no identical user row, no confirmation (and no duplicate bubble).
        assertEquals(SendState.Delivered("hi"), SendState.Delivered("hi").confirmed(serverHasText = false))
        assertEquals(SendState.Queued("hi"), SendState.Queued("hi").confirmed(serverHasText = false))
    }

    @Test
    fun `confirmation only applies to delivered and queued`() {
        assertEquals(SendState.InFlight("hi"), SendState.InFlight("hi").confirmed(serverHasText = true))
        assertEquals(SendState.Idle, SendState.Idle.confirmed(serverHasText = true))
        assertEquals(SendState.Failed("hi", "x"), SendState.Failed("hi", "x").confirmed(serverHasText = true))
    }

    @Test
    fun `failed keeps the text for retry`() {
        val state = SendState.InFlight("hi").failed("HTTP 503")
        assertEquals(SendState.Failed("hi", "HTTP 503"), state)
    }

    @Test
    fun `failed from a non-inflight state is a no-op`() {
        // A delivered send can't be un-delivered by a later error.
        assertEquals(SendState.Delivered("hi"), SendState.Delivered("hi").failed("boom"))
        assertEquals(SendState.Idle, SendState.Idle.failed("boom"))
    }

    @Test
    fun `retry re-enters flight with the same text`() {
        val state = SendState.InFlight("hi").failed("connection lost — tap to retry").retry()
        assertEquals(SendState.InFlight("hi"), state)
    }

    @Test
    fun `retry from a non-failed state is a no-op`() {
        assertEquals(SendState.Idle, SendState.Idle.retry())
        assertEquals(SendState.InFlight("a"), SendState.InFlight("a").retry())
    }

    @Test
    fun `reconnect resolve - delivered then confirmed`() {
        // WORK-08 path 1: the link came back and /messages shows the user row. The machine
        // lands on Idle through posted(false)+confirmed(true) exactly as the app drives it.
        val inFlight = SendState.InFlight("hi")
        val settled = inFlight.posted(queued = false).confirmed(serverHasText = true)
        assertEquals(SendState.Idle, settled)
    }

    @Test
    fun `reconnect resolve - no server copy means failed with retry`() {
        // WORK-08 path 2: no user row after refresh — the send becomes a manual retry and
        // never resends blindly.
        val inFlight = SendState.InFlight("hi")
        val settled = inFlight.failed("connection lost — tap to retry")
        assertTrue(settled is SendState.Failed)
        assertEquals("hi", (settled as SendState.Failed).text)
        assertEquals("connection lost — tap to retry", settled.reason)
        // And the owner's tap re-sends the same text.
        assertEquals(SendState.InFlight("hi"), settled.retry())
    }

    @Test
    fun `full happy path stays consistent end to end`() {
        var state: SendState = SendState.Idle
        state = state.send("order the sweater")
        state = state.posted(queued = false)
        // A reload without the row (refresh raced the insert) must not lose the send...
        state = state.confirmed(serverHasText = false)
        assertTrue(state is SendState.Delivered)
        // ...the next reload with it confirms.
        state = state.confirmed(serverHasText = true)
        assertEquals(SendState.Idle, state)
    }

    // ---------- composer button morph (run-strip) ----------

    @Test
    fun `running with a blank draft shows Stop`() {
        assertEquals(ComposerButtonMode.Stop, composerButtonMode(running = true, draftBlank = true))
    }

    @Test
    fun `running with text in the draft shows Send`() {
        // Typing morphs the button back to Send — queue semantics while the run works.
        assertEquals(ComposerButtonMode.Send, composerButtonMode(running = true, draftBlank = false))
    }

    @Test
    fun `idle with a blank draft shows Send`() {
        assertEquals(ComposerButtonMode.Send, composerButtonMode(running = false, draftBlank = true))
    }

    @Test
    fun `idle with text in the draft shows Send`() {
        assertEquals(ComposerButtonMode.Send, composerButtonMode(running = false, draftBlank = false))
    }
}
