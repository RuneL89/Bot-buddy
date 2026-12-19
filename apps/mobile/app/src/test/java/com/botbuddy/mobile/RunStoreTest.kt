package com.botbuddy.mobile

import com.botbuddy.mobile.data.ACTION_GETTING_STARTED
import com.botbuddy.mobile.data.RunCardStatus
import com.botbuddy.mobile.data.RunStore
import com.botbuddy.mobile.data.RunState
import com.botbuddy.mobile.data.StepUi
import com.botbuddy.mobile.data.actionPhrase
import com.botbuddy.mobile.data.displayStatus
import com.botbuddy.mobile.data.isFinished
import com.botbuddy.mobile.data.stripLine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 6 (R2-01/R2-03/R2-07): the run card's pure logic — the state machine's
 * transitions, the human action phrases, the reassurance timing, and the REST
 * reconcile parse. The store's clock is pinned, so no test sleeps.
 */
class RunStoreTest {

    /** A store whose clock advances by the given step on every read. */
    private fun steppedStore(stepMs: Long, start: Long = 1_000_000L): RunStore {
        var tick = start
        return RunStore().apply { now = { val value = tick; tick += stepMs; value } }
    }

    private fun runStarted(session: String = "s1", runId: String = "r1"): JSONObject =
        JSONObject().put("sessionId", session).put("runId", runId)

    private fun toolUse(name: String, args: String, callId: String = "c1"): JSONObject =
        JSONObject()
            .put("type", "tool.use")
            .put("toolCallId", callId)
            .put("name", name)
            .put("input", JSONObject(args))

    private fun toolResult(callId: String = "c1", ok: Boolean = true): JSONObject =
        JSONObject().put("type", "tool.result").put("toolCallId", callId).put("ok", ok)

    // ---------- transitions: acknowledged → running → steps → outcome ----------

    @Test
    fun `send acknowledges the card before any network answer`() {
        val store = steppedStore(1)
        store.onSendRequested("s1")
        val card = store.cardFor("s1")
        assertNotNull("the card must be up within 1 s of sending — before run.started", card)
        assertEquals(RunCardStatus.ACKNOWLEDGED, card!!.status)
        assertEquals(ACTION_GETTING_STARTED, card.currentAction)
    }

    @Test
    fun `run started moves acknowledged to running`() {
        val store = steppedStore(1)
        store.onSendRequested("s1")
        store.currentSessionId.value = "s1"
        store.onRunStarted(runStarted())
        val card = store.cardFor("s1")!!
        assertEquals(RunCardStatus.RUNNING, card.status)
        assertEquals("r1", card.runId)
    }

    @Test
    fun `a send while a run is active never resets the live card`() {
        val store = steppedStore(1)
        store.currentSessionId.value = "s1"
        store.onRunStarted(runStarted())
        store.onSendRequested("s1") // a queued send — must not un-acknowledge the run
        assertEquals(RunCardStatus.RUNNING, store.cardFor("s1")!!.status)
    }

    @Test
    fun `queued or failed send drops only the acknowledged card`() {
        val store = steppedStore(1)
        store.onSendRequested("s1")
        store.onSendAbandoned("s1")
        assertNull(store.cardFor("s1"))
        store.onRunStarted(runStarted())
        store.onSendAbandoned("s1") // a live run is not abandoned by a queued message
        assertNotNull(store.cardFor("s1"))
    }

    @Test
    fun `tool use and result build the step list`() {
        val store = steppedStore(10)
        store.currentSessionId.value = "s1"
        store.onRunStarted(runStarted())
        store.onRunEvent(toolUse("mcp__botbuddy-browser__read_page", "{}"))
        val open = store.cardFor("s1")!!
        assertEquals(1, open.steps.size)
        assertTrue(open.steps.single().isOpen)

        store.onRunEvent(toolResult())
        val closed = store.cardFor("s1")!!
        assertFalse(closed.steps.single().isOpen)
        assertTrue(closed.steps.single().ok)
    }

    @Test
    fun `run finished maps the host status and collapses the card`() {
        for (case in listOf("completed" to RunCardStatus.COMPLETED, "failed" to RunCardStatus.FAILED, "cancelled" to RunCardStatus.STOPPED)) {
            val store = steppedStore(1)
            store.currentSessionId.value = "s1"
            store.onRunStarted(runStarted())
            store.onRunFinished(JSONObject().put("sessionId", "s1").put("status", case.first))
            // Finished cards collapse into the transcript's summary/failure/stopped row.
            assertNull(store.cardFor("s1"))
            assertEquals(case.second, store.states.value["s1"]!!.status)
        }
    }

    @Test
    fun `stop is optimistic and collapses the card at once`() {
        val store = steppedStore(1)
        store.currentSessionId.value = "s1"
        store.onRunStarted(runStarted())
        store.onStoppedLocally("s1")
        assertEquals(RunCardStatus.STOPPED, store.states.value["s1"]!!.status)
        assertNull(store.cardFor("s1"))
    }

    @Test
    fun `a fresh chat's card adopts the session the host answers with`() {
        val store = steppedStore(1)
        store.onSendRequested("") // new chat: no session id yet
        store.adoptSession("", "s9")
        val card = store.cardFor("s9")
        assertNotNull(card)
        assertEquals("s9", card!!.sessionId)
        assertNull(store.cardFor(""))
    }

    // ---------- orphan acknowledged state (F-01): run state must be honest ----------

    @Test
    fun `run started before the POST answer leaves nothing under the empty session`() {
        val store = steppedStore(1)
        store.onSendRequested("") // the send went out; the host has not answered yet
        store.onRunStarted(runStarted(session = "s9")) // SSE run.started BEAT the POST result
        // The run's own card lives under s9; the empty-id entry must be GONE — a phantom
        // acknowledged card there kept the New-chat screen showing a run that was never
        // its own and the notification line reporting work forever.
        assertFalse(store.states.value.containsKey(""))
        assertNotNull("the real run card stays", store.cardFor("s9"))
        assertNull(store.cardFor(""))
    }

    @Test
    fun `adoption never replaces a running card`() {
        val store = steppedStore(1)
        store.currentSessionId.value = "s9"
        store.onRunStarted(runStarted(session = "s9")) // run.started first (store not switched)
        store.onSendRequested("") // then the send's acknowledged card, keyed by the empty id
        store.adoptSession("", "s9") // the POST answer arrives last
        assertEquals("the live run card survives adoption", RunCardStatus.RUNNING, store.cardFor("s9")!!.status)
        assertNull("the stale acknowledged copy is dropped, not moved over the run", store.states.value[""])
    }

    @Test
    fun `an acknowledged card without a run id times out`() {
        val store = RunStore()
        var clock = 1_000_000L
        store.now = { clock }
        store.onSendRequested("s1")
        assertNotNull(store.cardFor("s1"))
        clock += com.botbuddy.mobile.data.ACKNOWLEDGED_TIMEOUT_MS + 1
        // Past the window nothing can still be legitimately waiting for run.started — the
        // card finishes with a neutral status so no state can spin (or report work) forever.
        assertNull(store.cardFor("s1"))
        assertEquals(RunCardStatus.COMPLETED, store.states.value["s1"]!!.status)
    }

    // ---------- waiting / connection states (display-time derivation) ----------

    @Test
    fun `pending decisions display waiting_decision while running`() {
        val state = RunState("s1", RunCardStatus.RUNNING, startedAtMs = 0L)
        assertEquals(RunCardStatus.WAITING_DECISION, displayStatus(state, pendingDecisions = 1, linkLive = true))
        assertEquals(RunCardStatus.RUNNING, displayStatus(state, pendingDecisions = 0, linkLive = true))
    }

    @Test
    fun `a dead link displays connection_lost until the link returns`() {
        val state = RunState("s1", RunCardStatus.RUNNING, startedAtMs = 0L)
        assertEquals(RunCardStatus.CONNECTION_LOST, displayStatus(state, pendingDecisions = 0, linkLive = false))
        // And it resolves by itself — nothing stored, so a restored link resumes the run.
        assertEquals(RunCardStatus.RUNNING, displayStatus(state, pendingDecisions = 0, linkLive = true))
    }

    @Test
    fun `finished statuses survive link and decisions`() {
        val state = RunState("s1", RunCardStatus.COMPLETED, startedAtMs = 0L)
        assertEquals(RunCardStatus.COMPLETED, displayStatus(state, pendingDecisions = 3, linkLive = false))
    }

    // ---------- reasoning deltas (run-strip: action only, no buffer) ----------

    @Test
    fun `reasoning deltas keep the thinking action and refresh the activity clock`() {
        val store = steppedStore(10)
        store.currentSessionId.value = "s1"
        store.onRunStarted(runStarted())
        store.onRunEvent(JSONObject().put("type", "reasoning.delta").put("text", "Check the shops "))
        val card = store.cardFor("s1")!!
        assertEquals("Thinking", card.currentAction)
        assertEquals(1_000_000L, card.startedAtMs)
        assertEquals(1_000_010L, card.lastEventAtMs)
    }

    // ---------- action phrases (WORK-04) ----------

    @Test
    fun `browser actions speak in human words`() {
        assertEquals(
            "Opening example.com",
            actionPhrase("mcp__botbuddy-browser__open", """{"url":"https://www.example.com/shop"}"""),
        )
        assertEquals("Reading the page", actionPhrase("mcp__botbuddy-browser__read_page", "{}"))
        assertEquals("Clicking the page", actionPhrase("mcp__botbuddy-browser__click", "{}"))
        assertEquals("Preparing payment", actionPhrase("mcp__botbuddy-browser__pay_with_saved_card", "{}"))
    }

    @Test
    fun `search phrases carry the query`() {
        assertEquals(
            "Searching christmas sweater",
            actionPhrase("browser.search", """{"query":"christmas sweater"}"""),
        )
        assertEquals("Searching", actionPhrase("browser.search", "{}"))
    }

    @Test
    fun `bash phrases never leak raw commands`() {
        assertEquals("Running a command", actionPhrase("Bash", """{"command":"rm -rf /"}"""))
    }

    @Test
    fun `email phrases carry the subject and no null leaks`() {
        assertEquals("Preparing “Hello”", actionPhrase("mcp__botbuddy-gmail__create_draft", """{"subject":"Hello"}"""))
        assertEquals("Preparing an email", actionPhrase("mcp__botbuddy-gmail__send", "{}"))
        // JSON null in the subject must read as blank ([optText] rule), never the word "null".
        assertEquals("Preparing an email", actionPhrase("mcp__botbuddy-gmail__send", """{"subject":null}"""))
    }

    @Test
    fun `unknown tools fall back to the humanised name`() {
        assertEquals(
            "Working on Grid sheet",
            actionPhrase("mcp__gridcraft__grid_sheet", "{}"),
        )
    }

    @Test
    fun `broken argument json still phrases the tool`() {
        assertEquals("Opening a page", actionPhrase("navigate", "not-json"))
        assertEquals("Running a command", actionPhrase("Bash", ""))
    }

    // ---------- strip line timing (WORK-10) ----------

    private fun runningCard(startedAt: Long, eventAt: Long): RunState =
        RunState(
            sessionId = "s1",
            status = RunCardStatus.RUNNING,
            startedAtMs = startedAt,
            lastEventAtMs = eventAt,
            currentAction = "Searching Boozt",
        )

    @Test
    fun `the strip shows the action and elapsed while the run talks to us`() {
        assertEquals("Searching Boozt · 1 m 35 s", stripLine(runningCard(0, 90_000), nowMs = 95_000))
    }

    @Test
    fun `the strip counts steps once tool calls exist`() {
        val empty = RunState(
            sessionId = "s1",
            status = RunCardStatus.RUNNING,
            startedAtMs = 0L,
            lastEventAtMs = 45_000L,
            currentAction = "Thinking",
        )
        assertEquals("Thinking · 45 s", stripLine(empty, nowMs = 45_000))
        val stepped = empty.copy(
            steps = listOf(StepUi("c1", "read_page", "Reading the page", 0), StepUi("c2", "click", "Clicking the page", 10)),
            lastEventAtMs = 65_000L,
        )
        assertEquals("Step 2 · 1 m 5 s", stripLine(stepped, nowMs = 65_000))
    }

    @Test
    fun `after ten seconds of silence the still line appears`() {
        // One second before the boundary: still the plain action line.
        assertEquals("Searching Boozt · 9 s", stripLine(runningCard(0, 0), nowMs = 9_999))
        val line = stripLine(runningCard(0, 0), nowMs = 10_000)
        assertEquals("Still searching Boozt — 10 s", line)
    }

    @Test
    fun `after sixty seconds of silence the taking-longer line wins`() {
        // One second before the boundary the reassurance line is still the still-line.
        assertEquals("Still searching Boozt — 59 s", stripLine(runningCard(0, 0), nowMs = 59_999))
        assertEquals("This is taking longer than usual", stripLine(runningCard(0, 0), nowMs = 60_000))
    }

    @Test
    fun `acknowledged cards get the same reassurance while the send sits unanswered`() {
        // F-02: the acknowledged gap is a wait like any other — the plain action line early,
        // "Still getting started" after 10 s of silence, "taking longer" after 60 s.
        val state = RunState("s1", RunCardStatus.ACKNOWLEDGED, startedAtMs = 0L, currentAction = ACTION_GETTING_STARTED)
        assertEquals("Getting started · 9 s", stripLine(state, nowMs = 9_999))
        assertEquals("Still getting started — 17 s", stripLine(state, nowMs = 17_000))
        assertEquals("This is taking longer than usual", stripLine(state, nowMs = 120_000))
    }

    @Test
    fun `the strip names a pending decision and a dropped link`() {
        val card = runningCard(0, 0)
        assertEquals(
            "Waiting for your okay…",
            stripLine(card, nowMs = 5_000, status = RunCardStatus.WAITING_DECISION),
        )
        // The status special cases win over the silence timing.
        assertEquals(
            "Waiting for your okay…",
            stripLine(card, nowMs = 120_000, status = RunCardStatus.WAITING_DECISION),
        )
        assertEquals(
            "Connection lost — Buddy is still working on the laptop",
            stripLine(card, nowMs = 5_000, status = RunCardStatus.CONNECTION_LOST),
        )
        // WAITING_OWNER has no special case — it falls through to the ordinary line.
        assertEquals(
            "Searching Boozt · 1 m 35 s",
            stripLine(runningCard(0, 90_000), nowMs = 95_000, status = RunCardStatus.WAITING_OWNER),
        )
    }

    // ---------- reconnect reconcile (R2-07) ----------

    private fun reconcileBody(status: String, startedAtIso: String = "2026-12-05T10:00:00.000Z"): String {
        val events = JSONArray()
            .put(
                JSONObject()
                    .put("type", "tool.use")
                    .put("created_at", "2026-12-05T10:00:01.000Z")
                    .put(
                        "payload_json",
                        JSONObject()
                            .put("type", "tool.use")
                            .put("toolCallId", "c1")
                            .put("name", "mcp__botbuddy-browser__open")
                            .put("input", JSONObject("""{"url":"https://www.booztlet.com"}""")).toString(),
                    ),
            )
            .put(
                JSONObject()
                    .put("type", "tool.result")
                    .put("created_at", "2026-12-05T10:00:05.000Z")
                    .put(
                        "payload_json",
                        JSONObject().put("type", "tool.result").put("toolCallId", "c1").put("ok", true).toString(),
                    ),
            )
        return JSONObject()
            .put("run", JSONObject().put("id", "r1").put("status", status).put("started_at", startedAtIso))
            .put("events", events)
            .toString()
    }

    @Test
    fun `reconcile rebuilds a running run from the host record`() {
        val store = steppedStore(1)
        val status = store.reconcile("s1", reconcileBody("running"))
        assertEquals(RunCardStatus.RUNNING, status)
        val card = store.cardFor("s1")!!
        assertEquals("r1", card.runId)
        assertEquals(1, card.steps.size)
        assertFalse(card.steps.single().isOpen)
        // The step's own phrase names what was done; with every step closed the run is
        // between steps — the action line honestly reads "Thinking".
        assertEquals("Opening booztlet.com", card.steps.single().phrase)
        assertEquals("Thinking", card.currentAction)
    }

    @Test
    fun `reconcile drops the card when the run finished while offline`() {
        val store = steppedStore(1)
        store.onRunStarted(runStarted("s1"))
        assertEquals(RunCardStatus.FAILED, store.reconcile("s1", reconcileBody("failed")))
        assertNull(store.cardFor("s1"))
    }

    @Test
    fun `reconcile ignores bodies that are not run records`() {
        val store = steppedStore(1)
        assertNull(store.reconcile("s1", "not json"))
        assertNull(store.reconcile("s1", JSONObject().put("error", "nope").toString()))
        assertNull(store.cardFor("s1"))
    }
}
