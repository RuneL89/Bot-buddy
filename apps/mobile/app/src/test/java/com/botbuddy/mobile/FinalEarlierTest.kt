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

    // ---- ask-ending heuristic (§4.2 as amended by the owner-UAT fix round 2) ----

    @Test
    fun `choice fence in the final row makes the group ask-ending`() {
        val content = "Two options found.\n\n```bb-widget\n{\"type\":\"choice\",\"prompt\":\"Which one?\",\"options\":[\"A\",\"B\"]}\n```"
        assertTrue(isAskEnding(content, runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `chips fence is answer content - never ask-ending on its own`() {
        // THE owner-UAT repro: the verkkokauppa answer ends in follow-up suggestion chips —
        // the whole final answer used to collapse behind the expander, leaving orphaned chips.
        val content = "Here is the comparison table.\n\nWorth knowing: prices include shipping.\n\n" +
            "```bb-widget\n{\"type\":\"chips\",\"chips\":[\"Compare the 24-pack prices\",\"Show only colas\"]}\n```"
        assertFalse(isAskEnding(content, runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `no other widget type is an ask on its own`() {
        for (type in listOf("products", "places", "image", "link", "order-status", "chips")) {
            val content = "answer text\n\n```bb-widget\n{\"type\":\"$type\"}\n```"
            assertFalse("type $type must not be ask-ending", isAskEnding(content, runId = "run1", askRunIds = emptySet()))
        }
    }

    @Test
    fun `typeless unparseable or unknown fences are not asks`() {
        // A fence that is not a JSON object renders as text (splitContent) — never an ask.
        assertFalse(isAskEnding("```bb-widget\nnot json\n```", runId = "run1", askRunIds = emptySet()))
        // A JSON object with no known type AND no recognizable shape is not a choice ask.
        assertFalse(isAskEnding("```bb-widget\n{}\n```", runId = "run1", askRunIds = emptySet()))
        assertFalse(isAskEnding("```bb-widget\n{\"type\":\"decision\"}\n```", runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `type-less choice-shaped widget fires ask-ending - shape decides`() {
        // Fix round 3 (D-CU-6 via the kit's inferWidgetType): models often omit "type" —
        // an options array IS a choice widget, so the group ends on an ask.
        val content = "Two candidates stand out.\n\n```bb-widget\n{\"options\":[\"Compare prices\",\"Show only colas\"]}\n```"
        assertTrue(isAskEnding(content, runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `unknown declared type with a choice shape still fires ask-ending`() {
        // Declared "decision" is not in the kit, so inference falls through to the shape —
        // the options array resolves it to choice.
        val content = "```bb-widget\n{\"type\":\"decision\",\"options\":[\"Approve\",\"Reject\"]}\n```"
        assertTrue(isAskEnding(content, runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `declared type wins over shape - chips widget with options is not an ask`() {
        // inferWidgetType's first rule: a KNOWN declared type beats the shape sniffing.
        val content = "```bb-widget\n{\"type\":\"chips\",\"options\":[\"More\"]}\n```"
        assertFalse(isAskEnding(content, runId = "run1", askRunIds = emptySet()))
    }

    @Test
    fun `chips answer still ask-ending when a pending ask matches the run`() {
        // The answer-content fence does not suppress the PENDING-ASK half — a run that
        // parked on a decision still ends on it even if its prose carries a chips row.
        val content = "Progress so far.\n\n```bb-widget\n{\"type\":\"chips\",\"chips\":[\"More\"]}\n```"
        assertTrue(isAskEnding(content, runId = "run1", askRunIds = setOf("run1")))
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
        // …but the ask-widget half needs no run attribution.
        assertTrue(isAskEnding("```bb-widget\n{\"type\":\"choice\",\"prompt\":\"Go?\"}\n```", runId = "", askRunIds = emptySet()))
    }

    @Test
    fun `blank runId without a widget is not ask-ending`() {
        // The live streaming tail's group has no runId yet — nothing attributable, no ask.
        assertFalse(isAskEnding("plain prose", runId = "", askRunIds = emptySet()))
    }
}
