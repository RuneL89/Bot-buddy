package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatMessageUi
import com.botbuddy.mobile.data.TranscriptItem
import com.botbuddy.mobile.data.buildTranscript
import com.botbuddy.mobile.data.isAskEnding
import com.botbuddy.mobile.data.isPlaceholderRow
import com.botbuddy.mobile.data.parseIsoMs
import com.botbuddy.mobile.data.splitFinalEarlier
import com.botbuddy.mobile.data.visibleRowCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CU-02's pure final/earlier split and ask-ending classifier (docs/CHAT_UX_PLAN.md §4.1-4.2,
 * D-CU-5…D-CU-8): retroactive over `/messages` rows, live groups untouched as data, failure
 * rows final, placeholders excluded, single-row runs trivially final.
 */
class FinalEarlierTest {

    private fun assistant(
        id: String,
        content: String,
        runId: String = "run1",
        pending: Boolean = false,
        placeholder: Boolean = false,
        role: String = "assistant",
    ) = ChatMessageUi(
        id = id,
        role = role,
        content = content,
        pending = pending,
        placeholder = placeholder,
        runId = runId,
        createdAtMs = parseIsoMs("2026-12-13T10:00:00.000Z"),
    )

    private fun groups(messages: List<ChatMessageUi>) =
        buildTranscript(messages, outcome = null).filterIsInstance<TranscriptItem.AssistantGroup>()

    @Test
    fun `retroactive old chat - last settled assistant row is final the rest is earlier`() {
        // A multi-row run as `/messages` returns it: interim narration, then the answer.
        val group = groups(
            listOf(
                assistant("m1", "Looking that up…"),
                assistant("m2", "Found two options —"),
                assistant("m3", "Here is the summary you asked for."),
            ),
        ).single()
        assertFalse(group.isLive)
        assertEquals("m3", group.final.id)
        assertEquals(listOf("m1", "m2"), group.earlier.map { it.id })
    }

    @Test
    fun `trailing non assistant rows are earlier in original order`() {
        // The host writes system rows like "Owner follow-ups delivered" AFTER the answer.
        val group = groups(
            listOf(
                assistant("m1", "working note"),
                assistant("m2", "the answer"),
                assistant("s1", "Owner follow-ups delivered", role = "system"),
            ),
        ).single()
        assertEquals("m2", group.final.id)
        assertEquals(listOf("m1", "s1"), group.earlier.map { it.id })
    }

    @Test
    fun `live group keeps its data shape - the pending tail is never final`() {
        val group = groups(
            listOf(
                assistant("m1", "settled line"),
                assistant("m2", "streaming…", pending = true),
            ),
        ).single()
        assertTrue(group.isLive)
        assertEquals(2, group.messages.size) // the whole group still renders live
        assertEquals("m1", group.final.id)   // pending rows can never be the final row
        assertEquals(listOf("m2"), group.earlier.map { it.id })
    }

    @Test
    fun `failure row is final - it is a settled assistant row`() {
        val group = groups(
            listOf(
                assistant("m1", "interim step"),
                assistant("m2", "Run failed: the browser closed"),
            ),
        ).single()
        assertFalse(group.isLive)
        assertEquals("m2", group.final.id) // never hidden in the expander (D-CU-8)
        assertEquals(listOf("m1"), group.earlier.map { it.id })
    }

    @Test
    fun `single row run is trivially final with nothing earlier`() {
        val group = groups(listOf(assistant("m1", "just the answer"))).single()
        assertEquals("m1", group.final.id)
        assertTrue(group.earlier.isEmpty())
        assertEquals(0, visibleRowCount(group.earlier))
    }

    @Test
    fun `placeholder rows are never final and never counted`() {
        val group = groups(
            listOf(
                assistant("m1", "Working on it…", placeholder = true, pending = false),
                assistant("m2", "the answer"),
                assistant("m3", "Working on it…", placeholder = true, pending = false),
            ),
        ).single()
        assertEquals("m2", group.final.id)
        assertEquals(2, group.earlier.size)            // kept in the group's rows…
        assertEquals(0, visibleRowCount(group.earlier)) // …but counted as zero visible
        assertTrue(isPlaceholderRow(group.earlier[0]))
    }

    @Test
    fun `all placeholder group falls back to today's shape`() {
        val group = groups(
            listOf(assistant("m1", "Working on it…", placeholder = true)),
        ).single()
        assertEquals("m1", group.final.id)
        assertTrue(group.earlier.isEmpty())
    }

    @Test
    fun `empty input maps to null`() {
        assertNull(splitFinalEarlier(emptyList()))
    }

    // ---- ask-ending heuristic (§4.2, D-CU-6) ----

    @Test
    fun `widget fence in the final row makes the group ask-ending`() {
        val content = "Here is what I found.\n\n```bb-widget\n{\"type\":\"decision\",\"prompt\":\"Buy?\"}\n```"
        assertTrue(isAskEnding(content, runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `pending ask for this run makes the group ask-ending`() {
        assertTrue(isAskEnding("plain prose, no widget", runId = "run1", askRunIds = setOf("run1", "other")))
    }

    @Test
    fun `plain ending with no matching ask is not ask-ending`() {
        assertFalse(isAskEnding("plain prose", runId = "run1", askRunIds = setOf("runX")))
        assertFalse(isAskEnding("plain prose", runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `blank runId cards never match the ask half`() {
        // An unattributable card (blank runId) must not flip any group into ask-ending…
        assertFalse(isAskEnding("plain prose", runId = "run1", askRunIds = setOf("")))
        // …but the widget half needs no run attribution.
        assertTrue(isAskEnding("```bb-widget\n{}\n```", runId = "", askRunIds = emptySet()))
    }

    @Test
    fun `blank runId without a widget is not ask-ending`() {
        // The live streaming tail's group has no runId yet — nothing attributable, no ask.
        assertFalse(isAskEnding("plain prose", runId = "", askRunIds = emptySet()))
    }
}
