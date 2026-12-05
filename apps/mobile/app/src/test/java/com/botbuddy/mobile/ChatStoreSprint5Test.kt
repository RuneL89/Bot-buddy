package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.OutcomeStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 5 live-event handling (R1-07/CHAT-11/12/13/HOST-01): the queued badge flags
 * the matching transcript row, `notify` appends a memory-only Buddy line, a run-error
 * event flips the outcome to FAILED, and `autonomy.changed` stores the pause flag.
 */
class ChatStoreSprint5Test {

    private fun loadedStore(): ChatStore =
        ChatStore().apply {
            loadMessages(
                "s1",
                """
                [
                  {"id":"m1","role":"user","content":"buy the blue one","pending":false},
                  {"id":"m2","role":"assistant","content":"On it.","pending":false}
                ]
                """.trimIndent(),
            )
        }

    // ---------- CHAT-11: message.queued ----------

    @Test
    fun `queued event flags the row by message id`() {
        val store = loadedStore()
        store.onQueuedMessage(
            JSONObject().put("messageId", "m1").put("sessionId", "s1").put("text", "buy the blue one"),
        )
        assertTrue(store.messages.value.first { it.id == "m1" }.queued)
        assertFalse(store.messages.value.first { it.id == "m2" }.queued)
    }

    @Test
    fun `queued event falls back to matching user content`() {
        val store = loadedStore()
        // A host that only sends the text (older payloads): same dedupe rule as the send confirm.
        store.onQueuedMessage(JSONObject().put("sessionId", "s1").put("text", "buy the blue one"))
        assertTrue(store.messages.value.first { it.id == "m1" }.queued)
    }

    @Test
    fun `queued events for other sessions are ignored`() {
        val store = loadedStore()
        store.onQueuedMessage(
            JSONObject().put("messageId", "m1").put("sessionId", "other").put("text", "buy the blue one"),
        )
        assertFalse(store.messages.value.first { it.id == "m1" }.queued)
    }

    @Test
    fun `drafts are keyed by session and New chat clears only its own`() {
        // F-47: chat A's typing must not leak into chat B, and New chat must not erase it.
        val store = ChatStore()
        store.selectSession("s1")
        store.setDraft("buy the blue one")
        store.selectSession("s2")
        assertEquals("", store.draft.value) // B starts empty
        store.setDraft("hello from B")
        store.newChat()
        assertEquals("", store.draft.value) // New chat is empty
        store.selectSession("s1")
        assertEquals("buy the blue one", store.draft.value) // A kept its draft
        store.selectSession("s2")
        assertEquals("hello from B", store.draft.value)
    }

    // ---------- CHAT-13: notify ----------

    @Test
    fun `notify appends a Buddy line`() {
        val store = loadedStore()
        store.onNotify(JSONObject().put("message", "Order started"))
        assertEquals(listOf("Order started"), store.notices.value.map { it.text })
    }

    @Test
    fun `blank notify adds nothing`() {
        val store = loadedStore()
        store.onNotify(JSONObject().put("message", ""))
        assertTrue(store.notices.value.isEmpty())
    }

    @Test
    fun `notices are memory-only - cleared on reload and chat switch`() {
        val store = loadedStore()
        store.onNotify(JSONObject().put("message", "Order started"))
        store.loadMessages("s1", """[{"id":"m1","role":"user","content":"hi","pending":false}]""")
        assertTrue(store.notices.value.isEmpty())

        store.onNotify(JSONObject().put("message", "Take control: Chrome is in front"))
        store.selectSession("s2")
        assertTrue(store.notices.value.isEmpty())
    }

    // ---------- CHAT-12: run errors ----------

    @Test
    fun `a run error event flips the outcome to failed with the message`() {
        val store = loadedStore()
        store.onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "r1"))
        store.onToolEvent(
            JSONObject().put("type", "error").put("code", "session_error").put("message", "CLI crashed"),
        )
        val outcome = store.outcome.value
        assertEquals(OutcomeStatus.FAILED, outcome?.status)
        assertEquals("CLI crashed", outcome?.error)
    }

    @Test
    fun `a run error with no message still fails`() {
        val store = loadedStore()
        store.onToolEvent(JSONObject().put("type", "error"))
        assertEquals(OutcomeStatus.FAILED, store.outcome.value?.status)
        assertEquals("", store.outcome.value?.error)
    }

    @Test
    fun `a normal tool event does not touch the outcome`() {
        val store = loadedStore()
        store.onToolEvent(JSONObject().put("type", "tool.use").put("toolCallId", "t1").put("name", "read_page"))
        assertNull(store.outcome.value)
    }

    // ---------- HOST-01: autonomy.changed ----------

    @Test
    fun `autonomy pause flag is stored and cleared`() {
        val store = loadedStore()
        assertFalse(store.autonomyPaused.value)
        store.onAutonomyChanged(JSONObject().put("paused", true))
        assertTrue(store.autonomyPaused.value)
        store.onAutonomyChanged(JSONObject().put("paused", false))
        assertFalse(store.autonomyPaused.value)
    }
}
