package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.ToolCallUi
import com.botbuddy.mobile.data.isOpen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 4 store behavior: the delta throttle publishes at most once per threshold window
 * (CHAT-06/ENG-03) with a lossless final flush, and tool `use`/`result` events accumulate
 * into the per-run call list behind the R1-09 chip line. The threshold var (instead of
 * sleeps) keeps both deterministic.
 */
class ChatStoreSprint4Test {

    private fun storeWithSession(): ChatStore =
        ChatStore().apply {
            onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "r1"))
        }

    private fun delta(id: String, text: String): JSONObject =
        JSONObject().put("messageId", id).put("sessionId", "s1").put("text", text)

    @Test
    fun `rapid deltas publish only the first window`() {
        val store = storeWithSession().apply { deltaEmitThresholdMs = Long.MAX_VALUE }
        store.onDelta(delta("m1", "Hel"))
        store.onDelta(delta("m1", "lo w"))
        store.onDelta(delta("m1", "orld"))
        // The buffer holds everything, but only the first emit reached the transcript.
        val row = store.messages.value.single { it.id == "m1" }
        assertEquals("Hel", row.content)
        assertTrue(row.pending)
    }

    @Test
    fun `zero threshold publishes every delta`() {
        val store = storeWithSession().apply { deltaEmitThresholdMs = 0L }
        store.onDelta(delta("m1", "a"))
        store.onDelta(delta("m1", "b"))
        assertEquals("ab", store.messages.value.single { it.id == "m1" }.content)
    }

    @Test
    fun `run finished flushes the held tail`() {
        val store = storeWithSession().apply { deltaEmitThresholdMs = Long.MAX_VALUE }
        store.onDelta(delta("m1", "Hel"))
        store.onDelta(delta("m1", "lo"))
        assertEquals("Hel", store.messages.value.single { it.id == "m1" }.content)
        store.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        // Final flush: the suppressed "lo" lands before the refetch replaces the truth.
        assertEquals("Hello", store.messages.value.single { it.id == "m1" }.content)
    }

    @Test
    fun `loadMessages clears pending buffers`() {
        val store = storeWithSession().apply { deltaEmitThresholdMs = Long.MAX_VALUE }
        store.onDelta(delta("m1", "stale"))
        store.loadMessages("s1", """[{"id":"m1","role":"assistant","content":"server truth","pending":false}]""")
        assertEquals("server truth", store.messages.value.single().content)
        // A late suppressed delta from the old buffer must not resurrect stale text.
        store.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        assertEquals("server truth", store.messages.value.single().content)
    }

    // --- R1-09: tool call accumulation.

    private fun use(id: String, name: String): JSONObject =
        JSONObject().put("type", "tool.use").put("toolCallId", id).put("name", name)

    private fun result(id: String, ok: Boolean = true): JSONObject =
        JSONObject().put("type", "tool.result").put("toolCallId", id).put("ok", ok)

    @Test
    fun `tool use opens a call and result closes it`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "mcp__botbuddy-browser__read_page"))
        val open = store.toolCalls.value.single()
        assertEquals("t1", open.toolCallId)
        assertTrue(open.isOpen)

        store.onToolEvent(result("t1", ok = false))
        val closed = store.toolCalls.value.single()
        assertFalse(closed.isOpen)
        assertFalse(closed.ok)
        assertTrue(closed.endedAtMs >= closed.startedAtMs)
    }

    @Test
    fun `calls accumulate in order for one run`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "read_page"))
        store.onToolEvent(result("t1"))
        store.onToolEvent(use("t2", "write_file"))
        assertEquals(listOf("t1", "t2"), store.toolCalls.value.map { it.toolCallId })
        assertTrue(store.toolCalls.value[1].isOpen)
    }

    @Test
    fun `a new run clears the previous run's calls`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "read_page"))
        store.onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "r2"))
        assertEquals(emptyList<ToolCallUi>(), store.toolCalls.value)
    }

    @Test
    fun `switching chats clears foreign calls`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "read_page"))
        store.selectSession("s2")
        assertEquals(emptyList<ToolCallUi>(), store.toolCalls.value)
    }

    @Test
    fun `stop closes open calls so chips never spin forever`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "read_page"))
        store.onToolEvent(use("t2", "search_files"))
        store.onToolEvent(result("t1"))
        store.stopLocalRun()
        val calls = store.toolCalls.value
        assertTrue(calls.none { it.isOpen })
    }

    @Test
    fun `run finished closes open calls`() {
        // F-32: a run that ends with a call the host never answered must not leave the chip
        // line spinning under the finished reply group — run end closes whatever is open.
        val store = storeWithSession()
        store.onToolEvent(use("t1", "mcp__botbuddy-browser__open"))
        store.onToolEvent(use("t2", "mcp__botbuddy-browser__read_page"))
        store.onToolEvent(result("t1"))
        store.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        val calls = store.toolCalls.value
        assertTrue(calls.none { it.isOpen })
        assertEquals("the line itself survives run end (R1-09)", 2, calls.size)
    }

    @Test
    fun `message reload closes open calls`() {
        // F-32: the laptop's transcript is the word — a chip left open by a missed
        // tool.result closes when the reload lands.
        val store = storeWithSession()
        store.onToolEvent(use("t1", "read_page"))
        store.loadMessages("s1", """[{"id":"m1","role":"assistant","content":"done","pending":false}]""")
        assertTrue(store.toolCalls.value.none { it.isOpen })
    }

    @Test
    fun `unmatched result leaves calls untouched`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "read_page"))
        store.onToolEvent(result("no-such-id"))
        val call = store.toolCalls.value.single()
        assertTrue(call.isOpen)
    }

    @Test
    fun `thinking line still mirrors the latest tool`() {
        val store = storeWithSession()
        store.onToolEvent(use("t1", "mcp__botbuddy-browser__read_page"))
        assertEquals("mcp__botbuddy-browser__read_page", store.thinking.value?.name)
        store.onToolEvent(result("t1"))
        assertEquals(null, store.thinking.value)
    }
}
