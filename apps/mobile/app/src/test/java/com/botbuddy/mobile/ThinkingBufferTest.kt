package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.THINKING_CAP_CHARS
import com.botbuddy.mobile.data.appendThinkingTail
import com.botbuddy.mobile.data.latestSentencePreview
import com.botbuddy.mobile.data.parseThinkingHistory
import com.botbuddy.mobile.data.reasoningDeltaText
import com.botbuddy.mobile.data.thinkingChipVisible
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CU-04's pure thinking logic (docs/CHAT_UX_PLAN.md §5, D-CU-9…D-CU-12): the 64 000-char
 * tail buffer, the live latest-sentence preview, the lazy `GET /runs/:id` history parse,
 * the finished-chip probe rule with its ≤ 32-runId LRU, and the store's event consumption
 * + lifecycle clears. Every value below is fake; no token or secret appears in this suite.
 */
class ThinkingBufferTest {

    // ---- appendThinkingTail (D-CU-9) ----

    @Test
    fun `append grows the buffer and folds across calls`() {
        var buffer = appendThinkingTail("", "First thought. ")
        buffer = appendThinkingTail(buffer, "Second thought.")
        assertEquals("First thought. Second thought.", buffer)
    }

    @Test
    fun `cap keeps exactly the tail`() {
        val grown = appendThinkingTail("abcde", "fghij", cap = 8)
        assertEquals("cdefghij", grown)
        assertEquals(8, grown.length)
    }

    @Test
    fun `exact cap is kept whole - the trim boundary is inclusive`() {
        val buffer = appendThinkingTail("a", "b".repeat(9), cap = 10)
        assertEquals(10, buffer.length)
        assertEquals("a" + "b".repeat(9), buffer)
    }

    @Test
    fun `production cap is 64 000 chars`() {
        assertEquals(64_000, THINKING_CAP_CHARS)
    }

    // ---- latestSentencePreview (D-CU-10) ----

    @Test
    fun `preview is the text after the last sentence terminator`() {
        assertEquals("The plan is ready", latestSentencePreview("I checked the file. The plan is ready"))
        assertEquals("second line", latestSentencePreview("first line\nsecond line"))
        assertEquals("really", latestSentencePreview("Wait! Are you sure? really"))
    }

    @Test
    fun `blank fragment falls back to the buffer tail`() {
        // The stream's last character WAS the terminator — nothing after it yet.
        assertEquals("All done.", latestSentencePreview("All done. "))
        assertEquals("All done.", latestSentencePreview("All done."))
    }

    @Test
    fun `long fragments are cropped to their tail behind an ellipsis`() {
        // The fragment (170 chars) exceeds the 160 budget: leading "…" + the LAST 160 chars.
        val tail = "x".repeat(170)
        val expected = "…" + tail.takeLast(160)
        assertEquals(expected, latestSentencePreview("prefix. $tail", maxChars = 160))
        assertEquals(161, latestSentencePreview("prefix. $tail", maxChars = 160).length)
        // Exactly AT the budget is not a crop.
        assertEquals("x".repeat(160), latestSentencePreview("prefix. ${"x".repeat(160)}", maxChars = 160))
    }

    @Test
    fun `blank buffer previews to blank`() {
        assertEquals("", latestSentencePreview(""))
        assertEquals("", latestSentencePreview("   "))
    }

    // ---- reasoningDeltaText + parseThinkingHistory (D-CU-12) ----

    private fun eventRow(type: String, payloadJson: String) =
        JSONObject().put("type", type).put("payload_json", payloadJson)

    @Test
    fun `only reasoning delta rows with parseable payloads yield text`() {
        assertEquals(
            "hello",
            reasoningDeltaText(eventRow("reasoning.delta", JSONObject().put("text", "hello").toString())),
        )
        assertNull(reasoningDeltaText(eventRow("tool.use", "{}")))
        assertNull(reasoningDeltaText(eventRow("reasoning.delta", "not json")))
    }

    @Test
    fun `history concatenates reasoning rows in seq order and filters types`() {
        val body = JSONObject().put(
            "run",
            JSONObject().put("id", "run1").put("status", "completed"),
        ).put(
            "events",
            JSONArray()
                .put(eventRow("tool.use", "{}"))
                .put(eventRow("reasoning.delta", JSONObject().put("text", "Need to ").toString()))
                .put(eventRow("message.delta", "{}"))
                .put(eventRow("reasoning.delta", JSONObject().put("text", "open the page").toString())),
        )
        assertEquals("Need to open the page", parseThinkingHistory(body.toString()))
    }

    @Test
    fun `history with no reasoning rows is an empty string - not a failure`() {
        val body = JSONObject().put("run", JSONObject()).put("events", JSONArray())
        assertEquals("", parseThinkingHistory(body.toString()))
    }

    @Test
    fun `history applies the same 64k tail cap`() {
        val delta = "y".repeat(70_000)
        val body = JSONObject().put("run", JSONObject()).put(
            "events",
            JSONArray().put(eventRow("reasoning.delta", JSONObject().put("text", delta).toString())),
        )
        val parsed = parseThinkingHistory(body.toString())!!
        assertEquals(THINKING_CAP_CHARS, parsed.length)
        assertEquals(delta.takeLast(THINKING_CAP_CHARS), parsed)
    }

    @Test
    fun `a body that is not a run record is the failure signal`() {
        assertNull(parseThinkingHistory("gateway timeout"))
        assertNull(parseThinkingHistory(JSONObject().put("error", "not found").toString()))
        assertNull(parseThinkingHistory(JSONObject().put("run", JSONObject()).toString()))
    }

    // ---- the probe LRU + chip rule (§5.3) ----

    private fun runRecord(vararg texts: String): String {
        val events = JSONArray()
        for (text in texts) {
            events.put(eventRow("reasoning.delta", JSONObject().put("text", text).toString()))
        }
        return JSONObject().put("run", JSONObject()).put("events", events).toString()
    }

    @Test
    fun `probe with reasoning fills the buffer and marks the run probed`() {
        val store = ChatStore()
        store.onThinkingProbed("run-old", runRecord("thought one. ", "thought two."))
        assertEquals("thought one. thought two.", store.thinkingFor("run-old"))
        assertTrue(store.isThinkingProbed("run-old"))
        assertTrue(store.thinkingProbed.value.contains("run-old"))
    }

    @Test
    fun `probe failure records the run so a dead runId never retries`() {
        val store = ChatStore()
        store.onThinkingProbed("run-dead", null)                       // fetch failed
        store.onThinkingProbed("run-empty", runRecord())               // run had no reasoning
        assertEquals("", store.thinkingFor("run-dead"))
        assertEquals("", store.thinkingFor("run-empty"))
        assertTrue(store.isThinkingProbed("run-dead"))
        assertTrue(store.isThinkingProbed("run-empty"))
    }

    @Test
    fun `probed set stays bounded at 32 with the eldest evicted`() {
        val store = ChatStore()
        for (index in 1..33) store.onThinkingProbed("run-$index", null)
        assertEquals(32, store.thinkingProbed.value.size)
        assertFalse(store.isThinkingProbed("run-1")) // eldest evicted
        assertTrue(store.isThinkingProbed("run-33"))
    }

    @Test
    fun `blank runIds are never recorded`() {
        val store = ChatStore()
        store.onThinkingProbed("", runRecord("x"))
        assertFalse(store.isThinkingProbed(""))
        assertTrue(store.thinkingProbed.value.isEmpty())
    }

    @Test
    fun `chip visibility follows the probe rule`() {
        // Buffer non-empty → on (the just-finished run)…
        assertTrue(thinkingChipVisible("some thought", "run1", probed = setOf()))
        // …unknown historical run (empty buffer, not probed) → on…
        assertTrue(thinkingChipVisible("", "run1", probed = setOf("other")))
        // …probe found none / failed → off…
        assertFalse(thinkingChipVisible("", "run1", probed = setOf("run1")))
        // …and a blank runId has nothing attributable to show.
        assertFalse(thinkingChipVisible("", "", probed = setOf()))
    }

    // ---- store consumption + lifecycle (D-CU-9 §5.1) ----

    private fun reasoningPayload(runId: String, text: String) =
        JSONObject().put("type", "reasoning.delta").put("runId", runId).put("text", text)

    @Test
    fun `reasoning deltas append per runId and set the live flag`() {
        val store = ChatStore()
        store.onToolEvent(reasoningPayload("runA", "one "))
        store.onToolEvent(reasoningPayload("runA", "two"))
        store.onToolEvent(reasoningPayload("runB", "other run"))
        assertEquals("one two", store.thinkingFor("runA"))
        assertEquals("other run", store.thinkingFor("runB"))
        assertEquals("runB", store.thinkingLive.value)
    }

    @Test
    fun `blank text and blank runId deltas are ignored`() {
        val store = ChatStore()
        store.onToolEvent(reasoningPayload("runA", ""))
        store.onToolEvent(reasoningPayload("", "orphan"))
        assertEquals("", store.thinkingFor("runA"))
        assertTrue(store.thinkingBuffers.value.isEmpty())
        assertNull(store.thinkingLive.value)
    }

    @Test
    fun `buffer survives the run finishing - the finished chip needs it`() {
        val store = ChatStore()
        store.onToolEvent(reasoningPayload("runA", "thought"))
        store.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        assertEquals("thought", store.thinkingFor("runA"))
    }

    @Test
    fun `a new run starting in the chat clears the buffers`() {
        val store = ChatStore()
        store.selectSession("s1")
        store.onToolEvent(reasoningPayload("runA", "old thought"))
        store.onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "runB"))
        assertEquals("", store.thinkingFor("runA"))
        assertNull(store.thinkingLive.value)
    }

    @Test
    fun `a run starting in ANOTHER chat does not clear this chat's buffers`() {
        val store = ChatStore()
        store.selectSession("s1")
        store.onToolEvent(reasoningPayload("runA", "kept"))
        store.onRunStarted(JSONObject().put("sessionId", "s2").put("runId", "runX"))
        assertEquals("kept", store.thinkingFor("runA"))
    }

    @Test
    fun `chat switch clears buffers and the probe memory`() {
        val store = ChatStore()
        store.selectSession("s1")
        store.onToolEvent(reasoningPayload("runA", "thought"))
        store.onThinkingProbed("runA", runRecord("recovered"))
        store.loadMessages("s2", "[]") // a real switch (loadMessages -> selectSession)
        assertEquals("", store.thinkingFor("runA"))
        assertNull(store.thinkingLive.value)
        assertFalse(store.isThinkingProbed("runA")) // the next visit probes afresh (D-CU-12)
    }

    @Test
    fun `reload of the SAME chat clears the buffers but keeps the probe memory`() {
        val store = ChatStore()
        store.selectSession("s1")
        store.onToolEvent(reasoningPayload("runA", "streamed"))
        store.onThinkingProbed("run-old", null)
        store.loadMessages("s1", "[]")
        assertEquals("", store.thinkingFor("runA"))
        assertNull(store.thinkingLive.value)
        assertTrue(store.isThinkingProbed("run-old")) // no refetch spam per reload
    }

    @Test
    fun `new chat clears buffers and probes`() {
        val store = ChatStore()
        store.selectSession("s1")
        store.onToolEvent(reasoningPayload("runA", "thought"))
        store.onThinkingProbed("runA", runRecord("recovered"))
        store.newChat()
        assertEquals("", store.thinkingFor("runA"))
        assertFalse(store.isThinkingProbed("runA"))
        assertNull(store.thinkingLive.value)
    }
}
