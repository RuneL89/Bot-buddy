package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatMessageUi
import com.botbuddy.mobile.data.ClassificationState
import com.botbuddy.mobile.data.OutcomeStatus
import com.botbuddy.mobile.data.RunOutcome
import com.botbuddy.mobile.data.TranscriptItem
import com.botbuddy.mobile.data.buildTranscript
import com.botbuddy.mobile.data.foldByLabels
import com.botbuddy.mobile.data.isAskEndingGroup
import com.botbuddy.mobile.data.isAskWidget
import com.botbuddy.mobile.data.isPlaceholderRow
import com.botbuddy.mobile.data.parseClassification
import com.botbuddy.mobile.data.parseIsoMs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CU-11/CU-12's pure label-driven fold and ask-focus classifier
 * (docs/ANSWER_CLASSIFIER_PLAN.md §5.2/§5.4/§5.5, superseding CU-02's final/earlier split):
 * visibility-first everywhere — a fold exists only when a ready label set says
 * `progress`; missing/unknown labels bias to visible; live groups keep their data shape;
 * placeholders are in neither list; the ask focus reads ANSWER rows only.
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

    /** messageId → label for run1 — the Ready slice ChatScreen feeds buildTranscript. */
    private fun labels(vararg pairs: Pair<String, String>) = mapOf("run1" to mapOf(*pairs))

    private fun groups(
        messages: List<ChatMessageUi>,
        labels: Map<String, Map<String, String>> = emptyMap(),
    ) = buildTranscript(messages, outcome = null, labels = labels)
        .filterIsInstance<TranscriptItem.AssistantGroup>()

    private fun group(
        vararg messages: ChatMessageUi,
        labels: Map<String, Map<String, String>> = emptyMap(),
    ) = groups(messages.toList(), labels).single()

    // ---- §5.5 case 1: the label-driven fold ----

    @Test
    fun `ready labels fold progress rows and keep answer rows visible in original order`() {
        // A multi-row run as `/messages` returns it: interim narration, then the answer.
        val group = group(
            assistant("m1", "Looking that up…"),
            assistant("m2", "Found two options —"),
            assistant("m3", "Here is the summary you asked for."),
            labels = labels("m1" to "progress", "m2" to "progress", "m3" to "answer"),
        )
        assertFalse(group.isLive)
        assertEquals(listOf("m3"), group.answerRows.map { it.id })
        assertEquals(listOf("m1", "m2"), group.progressRows.map { it.id })
    }

    @Test
    fun `interleaved labels keep relative order on both sides`() {
        val group = group(
            assistant("m1", "step 1"),
            assistant("m2", "finding A"),
            assistant("m3", "step 2"),
            assistant("m4", "finding B"),
            labels = labels("m1" to "progress", "m2" to "answer", "m3" to "progress", "m4" to "answer"),
        )
        assertEquals(listOf("m2", "m4"), group.answerRows.map { it.id })
        assertEquals(listOf("m1", "m3"), group.progressRows.map { it.id })
    }

    // ---- §5.5 case 2: the visibility bias ----

    @Test
    fun `missing label entries render visible - answer bias`() {
        // Only m2 was labeled; m1/m3 have no entry and stay visible (D-AC-3 mirrored).
        val group = group(
            assistant("m1", "note"),
            assistant("m2", "interim"),
            assistant("m3", "the answer"),
            labels = labels("m2" to "progress"),
        )
        assertEquals(listOf("m1", "m3"), group.answerRows.map { it.id })
        assertEquals(listOf("m2"), group.progressRows.map { it.id })
    }

    @Test
    fun `unknown label values render visible - the closed set wins`() {
        // The host validates labels, so this never arrives — but a stale/corrupt entry
        // must never hide a row (D-AC-3): anything not exactly "progress" is visible.
        val group = group(
            assistant("m1", "a"),
            assistant("m2", "b"),
            labels = labels("m1" to "intermediate", "m2" to ""),
        )
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    @Test
    fun `an empty label set means all visible`() {
        val group = group(
            assistant("m1", "a"),
            assistant("m2", "b"),
            labels = mapOf("run1" to emptyMap()),
        )
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    @Test
    fun `a label set without any progress folds nothing`() {
        val group = group(
            assistant("m1", "a"),
            assistant("m2", "b"),
            labels = labels("m1" to "answer", "m2" to "answer"),
        )
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    // ---- §5.5 case 3: no ready set at all — absent, Loading, Unavailable ----

    @Test
    fun `no label entry at all means everything visible with no fold`() {
        // Absent (never requested), Loading and Unavailable never reach the transcript as
        // labels — ChatScreen maps only Ready states — so this is every non-ready path:
        // all visible, progressRows empty, no expander (D-AC-1).
        val group = group(
            assistant("m1", "Looking that up…"),
            assistant("m2", "Here is the summary."),
        )
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    @Test
    fun `another run's labels never fold this group`() {
        val group = group(
            assistant("m1", "a"),
            assistant("m2", "b"),
            labels = mapOf("runX" to mapOf("m1" to "progress")),
        )
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    // ---- §5.5 case 4: placeholders ----

    @Test
    fun `placeholder rows are excluded from both lists and from N in every case`() {
        // Labeled variant (stale entries for sentinels the host never sends — still
        // excluded): N (= progressRows.size) counts no placeholder.
        val labeled = group(
            assistant("m1", "Working on it…", placeholder = true),
            assistant("m2", "the answer"),
            assistant("m3", "Working on it…", placeholder = true),
            labels = labels("m1" to "progress", "m2" to "progress", "m3" to "progress"),
        )
        assertTrue(isPlaceholderRow(labeled.messages.first()))
        assertEquals(listOf("m2"), labeled.progressRows.map { it.id }) // the answer folded
        assertTrue(labeled.answerRows.isEmpty())
        // Unlabeled variant: everything visible, sentinels in neither list.
        val unlabeled = group(
            assistant("m1", "Working on it…", placeholder = true),
            assistant("m2", "the answer"),
            assistant("m3", "Working on it…", placeholder = true),
        )
        assertEquals(listOf("m2"), unlabeled.answerRows.map { it.id })
        assertTrue(unlabeled.progressRows.isEmpty())
    }

    @Test
    fun `all placeholder group folds to nothing renderable`() {
        val group = group(assistant("m1", "Working on it…", placeholder = true))
        assertTrue(group.answerRows.isEmpty())
        assertTrue(group.progressRows.isEmpty())
        assertEquals(1, group.messages.size) // the row stays in the group's data
    }

    // ---- §5.5 case 5: live groups ----

    @Test
    fun `live group keeps its data shape - answerRows all progressRows empty`() {
        // Even with labels present for the run, a live group never folds: it renders
        // exactly as it streams (§5.2); the fold applies when the group closes.
        val group = group(
            assistant("m1", "settled line"),
            assistant("m2", "streaming…", pending = true),
            labels = labels("m1" to "progress", "m2" to "progress"),
        )
        assertTrue(group.isLive)
        assertEquals(2, group.messages.size)
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    // ---- §5.5 case 6: trailing non-assistant rows ----

    @Test
    fun `trailing unlabeled system row stays visible with the answer rows`() {
        // The host writes system rows like "Owner follow-ups delivered" AFTER the answer
        // (resume notices, server.ts) — unlabeled ⇒ visible, riding with answerRows (§5.2).
        val group = group(
            assistant("m1", "working note"),
            assistant("m2", "the answer"),
            assistant("s1", "Owner follow-ups delivered", role = "system"),
            labels = labels("m1" to "progress", "m2" to "answer"),
        )
        assertEquals(listOf("m2", "s1"), group.answerRows.map { it.id })
        assertEquals(listOf("m1"), group.progressRows.map { it.id })
    }

    // ---- failure rows and single rows (visibility-first regressions) ----

    @Test
    fun `failure row stays visible before labels - never hidden on failure`() {
        // "Run failed: …" is an ordinary settled row: with no labels it is visible like
        // everything else (D-AC-1's failure mode is "too much shown", never hidden).
        val group = group(
            assistant("m1", "interim step"),
            assistant("m2", "Run failed: the browser closed"),
        )
        assertEquals(listOf("m1", "m2"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    @Test
    fun `single row run shows everything with nothing to fold`() {
        val group = group(assistant("m1", "just the answer"))
        assertEquals(listOf("m1"), group.answerRows.map { it.id })
        assertTrue(group.progressRows.isEmpty())
    }

    @Test
    fun `empty rows fold to two empty lists`() {
        val (answer, progress) = foldByLabels(emptyList(), mapOf("x" to "progress"))
        assertTrue(answer.isEmpty())
        assertTrue(progress.isEmpty())
    }

    @Test
    fun `foldByLabels folds only exact progress labels`() {
        val rows = listOf(assistant("a", "1"), assistant("b", "2"))
        val (answer, progress) = foldByLabels(rows, mapOf("a" to "progress", "b" to "progress"))
        assertTrue(answer.isEmpty())
        assertEquals(listOf("a", "b"), progress.map { it.id })
    }

    // ---- §5.5 case 7: the ask-focus rule over the group's ANSWER rows ----

    private val choiceContent =
        "Two options found.\n\n```bb-widget\n{\"type\":\"choice\",\"prompt\":\"Which one?\",\"options\":[\"A\",\"B\"]}\n```"
    private val chipsContent =
        "Here is the comparison table.\n\n```bb-widget\n{\"type\":\"chips\",\"chips\":[\"Compare prices\",\"Show colas\"]}\n```"

    @Test
    fun `choice fence in the final answer row makes the group ask-ending`() {
        val group = group(
            assistant("m1", "Looking that up…"),
            assistant("m2", choiceContent),
            labels = labels("m1" to "progress", "m2" to "answer"),
        )
        assertTrue(isAskEndingGroup(group, askRunIds = emptySet()))
    }

    @Test
    fun `choice fence in a NON-last answer row still fires - the generalization`() {
        // D-AC-5 generalizes "the final row" to ANY answer row: a choice the model asked
        // mid-answer is still the thing the eye should land on.
        val group = group(
            assistant("m1", choiceContent),
            assistant("m2", "Also worth knowing: shipping is free."),
            assistant("m3", "…and that is the full comparison."),
            labels = labels("m3" to "answer"),
        )
        assertTrue(isAskEndingGroup(group, askRunIds = emptySet()))
    }

    @Test
    fun `a choice fence only inside folded progress rows does not fire`() {
        // The lift rule reads ANSWER rows only (§5.4): a folded widget renders dimmed in
        // the expander, never as the focus.
        val group = group(
            assistant("m1", choiceContent),
            assistant("m2", "plain answer, no widget"),
            labels = labels("m1" to "progress", "m2" to "answer"),
        )
        assertFalse(isAskEndingGroup(group, askRunIds = emptySet()))
    }

    @Test
    fun `chips fence is answer content - never ask-ending on its own`() {
        // THE owner-UAT repro: the verkkokauppa answer ends in follow-up suggestion chips —
        // answer rows carry the fence but it never fires the ask layout on its own.
        val group = group(assistant("m1", chipsContent))
        assertFalse(isAskEndingGroup(group, askRunIds = emptySet()))
    }

    @Test
    fun `no other widget type is an ask on its own`() {
        for (type in listOf("products", "places", "image", "link", "order-status", "chips")) {
            val content = "answer text\n\n```bb-widget\n{\"type\":\"$type\"}\n```"
            val group = group(assistant("m1", content))
            assertFalse("type $type must not be ask-ending", isAskEndingGroup(group, askRunIds = emptySet()))
        }
    }

    @Test
    fun `typeless unparseable or unknown fences are not asks`() {
        // A fence that is not a JSON object renders as text (splitContent) — never an ask.
        fun ending(content: String) = isAskEndingGroup(group(assistant("m1", content)), emptySet())
        assertFalse(ending("```bb-widget\nnot json\n```"))
        // A JSON object with no known type AND no recognizable shape is not a choice ask.
        assertFalse(ending("```bb-widget\n{}\n```"))
        assertFalse(ending("```bb-widget\n{\"type\":\"decision\"}\n```"))
    }

    @Test
    fun `type-less choice-shaped widget fires ask-ending - shape decides`() {
        // Fix round 3 (D-CU-6 via the kit's inferWidgetType): models often omit "type" —
        // an options array IS a choice widget, so the group ends on an ask.
        val content = "Two candidates stand out.\n\n```bb-widget\n{\"options\":[\"Compare prices\",\"Show only colas\"]}\n```"
        assertTrue(isAskEndingGroup(group(assistant("m1", content)), emptySet()))
    }

    @Test
    fun `unknown declared type with a choice shape still fires ask-ending`() {
        // Declared "decision" is not in the kit, so inference falls through to the shape —
        // the options array resolves it to choice.
        val content = "```bb-widget\n{\"type\":\"decision\",\"options\":[\"Approve\",\"Reject\"]}\n```"
        assertTrue(isAskEndingGroup(group(assistant("m1", content)), emptySet()))
    }

    @Test
    fun `declared type wins over shape - chips widget with options is not an ask`() {
        // inferWidgetType's first rule: a KNOWN declared type beats the shape sniffing.
        val content = "```bb-widget\n{\"type\":\"chips\",\"options\":[\"More\"]}\n```"
        assertFalse(isAskEndingGroup(group(assistant("m1", content)), emptySet()))
    }

    @Test
    fun `isAskWidget matches the segment lift rule exactly`() {
        // The renderer lifts parsed widget SEGMENTS through this helper — the same
        // resolver askWidgetFence uses, so a fence that fires ask-ending is exactly the
        // segment that lifts.
        assertTrue(isAskWidget(JSONObject("{\"type\":\"choice\",\"options\":[\"A\"]}")))
        assertTrue(isAskWidget(JSONObject("{\"options\":[\"A\"]}"))) // shape decides
        assertFalse(isAskWidget(JSONObject("{\"type\":\"chips\",\"options\":[\"A\"]}"))) // declared wins
        assertFalse(isAskWidget(JSONObject("{}")))
    }

    @Test
    fun `chips answer still ask-ending when a pending ask matches the run`() {
        // The answer-content fence does not suppress the PENDING-ASK half — a run that
        // parked on a decision still ends on it even if its prose carries a chips row.
        val group = group(assistant("m1", chipsContent))
        assertTrue(isAskEndingGroup(group, askRunIds = setOf("run1")))
    }

    @Test
    fun `pending ask for this run makes the group ask-ending`() {
        val group = group(assistant("m1", "plain prose, no widget"))
        assertTrue(isAskEndingGroup(group, askRunIds = setOf("run1", "other")))
    }

    @Test
    fun `plain ending with no matching ask is not ask-ending`() {
        val group = group(assistant("m1", "plain prose"))
        assertFalse(isAskEndingGroup(group, askRunIds = setOf("runX")))
        assertFalse(isAskEndingGroup(group, askRunIds = emptySet()))
    }

    @Test
    fun `blank runId cards never match the ask half`() {
        // An unattributable card (blank runId) must not flip any group into ask-ending…
        val group = group(assistant("m1", "plain prose", runId = ""))
        assertFalse(isAskEndingGroup(group, askRunIds = setOf("")))
        // …but the ask-widget half needs no run attribution.
        val fenced = group(assistant("m1", choiceContent, runId = ""))
        assertTrue(isAskEndingGroup(fenced, askRunIds = emptySet()))
    }

    @Test
    fun `blank runId without a widget is not ask-ending`() {
        // The live streaming tail's group has no runId yet — nothing attributable, no ask.
        val group = group(assistant("m1", "plain prose", runId = ""))
        assertFalse(isAskEndingGroup(group, askRunIds = emptySet()))
    }

    // ---- §5.5 case 8: the classification parser ----

    @Test
    fun `parser - ready labels keyed by message id with the answer bias`() {
        val body = """{"status":"ready","model":"prov-a/m1","cached":true,"labels":[""" +
            """{"messageId":"m1","label":"progress"},""" +
            """{"messageId":"m2","label":"weird"},""" +
            """{"messageId":"","label":"progress"},""" +
            """{"messageId":"m3"}]}"""
        val state = parseClassification(body)
        assertTrue(state is ClassificationState.Ready)
        // Unknown label → "answer" (bias); blank messageId rows skipped; missing label →
        // "answer"; the model/cached fields are ignored.
        assertEquals(
            mapOf("m1" to "progress", "m2" to "answer", "m3" to "answer"),
            (state as ClassificationState.Ready).labels,
        )
    }

    @Test
    fun `parser - json null values never read as the literal null text`() {
        // The expiresAt:null lesson (ENG-02): optText must not hand back the string "null".
        val body = """{"status":"ready","labels":[{"messageId":null,"label":"progress"},{"messageId":"m1","label":null}]}"""
        val state = parseClassification(body) as ClassificationState.Ready
        assertEquals(mapOf("m1" to "answer"), state.labels)
    }

    @Test
    fun `parser - unavailable malformed and null body all unavailable`() {
        assertTrue(parseClassification("""{"status":"unavailable"}""") is ClassificationState.Unavailable)
        assertTrue(parseClassification("""{"error":"run not found"}""") is ClassificationState.Unavailable)
        assertTrue(parseClassification("not json at all") is ClassificationState.Unavailable)
        assertTrue(parseClassification("[1,2,3]") is ClassificationState.Unavailable)
        assertTrue(parseClassification(null) is ClassificationState.Unavailable)
    }

    @Test
    fun `parser - a ready body with no labels array biases to all visible`() {
        val state = parseClassification("""{"status":"ready"}""")
        assertTrue(state is ClassificationState.Ready)
        assertTrue((state as ClassificationState.Ready).labels.isEmpty())
    }

    // ---- §5.5 case 9: the RunOutcome.runId capture pin ----

    @Test
    fun `runOutcome runId defaults to blank - existing call sites compile`() {
        assertEquals("", RunOutcome("s", OutcomeStatus.COMPLETED, finishedAtMs = 1L).runId)
        assertEquals("run9", RunOutcome("s", OutcomeStatus.COMPLETED, finishedAtMs = 1L, runId = "run9").runId)
    }
}
