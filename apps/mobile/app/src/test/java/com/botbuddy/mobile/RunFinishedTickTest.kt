package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-19 stuck-chat fix: the chat screen reloads /messages on `runFinishedTick` in
 * ADDITION to the `running` true→false flip. A run whose `run.started` was missed (SSE
 * gap, process opened mid-run) never flipped `running`, so the flip was the only reload
 * trigger and the transcript kept its pending assistant rows — Buddy looked "running
 * without end" until the chat was reopened. The tick makes the finished event itself the
 * trigger, whatever `running` believed.
 */
class RunFinishedTickTest {

    @Test
    fun `run finished bumps the tick even when run started was never received`() {
        val chat = ChatStore()
        chat.selectSession("s1")
        chat.loadMessages(
            "s1",
            """[{"id":"u1","role":"user","content":"hi","pending":false},
                {"id":"a1","role":"assistant","content":"Working on it…","pending":true,"runId":"r1","placeholder":true}]""",
        )
        val before = chat.runFinishedTick.value
        assertEquals(0L, before)

        // No onRunStarted call — exactly the missed-event state.
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("runId", "r1").put("status", "completed"))
        assertNotEquals(before, chat.runFinishedTick.value)
        assertTrue(chat.runFinishedTick.value > 0L)
        // The outcome row is written too, so the screen has the full finish signal.
        assertEquals("s1", chat.outcome.value?.sessionId)
    }

    @Test
    fun `a finished run in another chat does not bump the open chat's tick`() {
        val chat = ChatStore()
        chat.selectSession("s1")
        val before = chat.runFinishedTick.value
        chat.onRunFinished(JSONObject().put("sessionId", "s2").put("runId", "r2").put("status", "completed"))
        assertEquals(before, chat.runFinishedTick.value)
        // And it does not write this chat's outcome row.
        assertEquals(null, chat.outcome.value)
    }

    @Test
    fun `a session-less finished event (host shutdown path) bumps the tick`() {
        val chat = ChatStore()
        chat.selectSession("s1")
        val before = chat.runFinishedTick.value
        chat.onRunFinished(JSONObject().put("status", "failed"))
        assertNotEquals(before, chat.runFinishedTick.value)
    }
}
