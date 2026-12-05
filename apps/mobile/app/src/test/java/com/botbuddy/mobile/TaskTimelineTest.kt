package com.botbuddy.mobile

import com.botbuddy.mobile.data.TimelineRowKind
import com.botbuddy.mobile.data.parseIsoMs
import com.botbuddy.mobile.data.timelineMark
import com.botbuddy.mobile.data.timelineRows
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 9's per-task timeline mapper (R3-02, TASK-03/TASK-05): runs, waits and approvals
 * come from `/tasks/:id/timeline`; step rows come from `/activity` filtered to the task's
 * run ids. The window and ordering rules are pinned here.
 */
class TaskTimelineTest {

    // The host's timeline body shape: {task, runs, waits, approvals, runIds}.
    private val timeline = """
        {"task":{"id":"t1","title":"Buy socks"},
         "runs":[
           {"id":"r1","mode":"guarded","status":"completed",
            "started_at":"2026-12-05T10:00:00Z","ended_at":"2026-12-05T10:02:00Z"},
           {"id":"r2","mode":"yolo","status":"failed",
            "started_at":"2026-12-05T10:05:00Z","ended_at":"2026-12-05T10:06:00Z",
            "error_text":"cd not found"}],
         "waits":[
           {"id":"w1","kind":"clarify","status":"pending","created_at":"2026-12-05T10:01:00Z","fired_at":null},
           {"id":"w2","kind":"timer","status":"fired","created_at":"2026-12-05T10:00:30Z","fired_at":"2026-12-05T10:00:35Z"}],
         "approvals":[
           {"id":"ap1","tool_name":"browser_pay_with_saved_card","status":"allow",
            "created_at":"2026-12-05T10:01:30Z","decided_at":"2026-12-05T10:01:40Z","decided_by":"owner"}]}
    """.trimIndent()

    private fun activity(vararg rows: String): JSONArray = JSONArray("[${rows.joinToString(",")}]")

    @Test
    fun `run rows carry status mode and duration`() {
        val rows = timelineRows(org.json.JSONObject(timeline), null)
        val runRows = rows.filter { it.kind == TimelineRowKind.RUN }
        assertEquals(2, runRows.size)
        assertEquals("Run · guarded", runRows[0].title)
        assertEquals("completed", runRows[0].status)
        assertEquals(120_000L, runRows[0].endedAtMs - runRows[0].startedAtMs) // 10:00 → 10:02
        assertTrue(runRows[0].ok)
        assertEquals("Run · yolo", runRows[1].title)
        assertEquals("cd not found", runRows[1].detail)
        assertTrue(!runRows[1].ok)
    }

    @Test
    fun `wait and approval rows read as sentences with decided-by`() {
        val rows = timelineRows(org.json.JSONObject(timeline), null)
        val wait = rows.first { it.id == "wait-w1" }
        assertEquals("Waiting on you · clarify", wait.title)
        assertTrue(wait.isOpen) // still pending: no fired_at
        val timer = rows.first { it.id == "wait-w2" }
        assertEquals("Resumed · timer", timer.title)
        assertTrue(!timer.isOpen)
        val approval = rows.first { it.kind == TimelineRowKind.APPROVAL }
        // Same humanised name the desktop shows (host approvalTitle == humaniseToolName).
        assertEquals("Approval allow: Browser pay with saved card", approval.title)
        assertEquals("owner", approval.detail)
    }

    @Test
    fun `steps come from activity rows of this task's runs only`() {
        // Feed rows: two for r1 (the task's), one for rX (another task's run — excluded).
        val feed = activity(
            // HOST SHAPE (server.ts:640): detail is the bare input object; the tool name
            // lives in the title. Fixtures must pin the shape the host actually emits.
            """{"ts":"2026-12-05T10:00:10Z","kind":"tool","title":"Tool: browser.open",
                "detail":"{\"url\":\"https://example.com\"}","runId":"r1"}""",
            """{"ts":"2026-12-05T10:00:20Z","kind":"result","title":"Result: browser.open","ok":true,"runId":"r1"}""",
            """{"ts":"2026-12-05T10:00:15Z","kind":"tool","title":"Tool: bash","detail":"{\"x\":1}","runId":"rX"}""",
        )
        val rows = timelineRows(org.json.JSONObject(timeline), feed)
        val steps = rows.filter { it.kind == TimelineRowKind.STEP }
        assertEquals(1, steps.size)
        // The same phrase list as the run card (WORK-04): "Opening example.com".
        assertEquals("Opening example.com", steps[0].title)
        assertEquals("Browser open", steps[0].detail) // humaniseToolName: first letter only
        assertEquals(10_000L, steps[0].endedAtMs - steps[0].startedAtMs)
        assertTrue(steps[0].ok)
        assertEquals("✓", timelineMark(steps[0]))
    }

    @Test
    fun `a failing result marks the step and unmatched results stay honest`() {
        val feed = activity(
            """{"ts":"2026-12-05T10:00:10Z","kind":"tool","title":"Tool: bash",
                "detail":"{\"command\":\"ls\"}","runId":"r1"}""",
            """{"ts":"2026-12-05T10:00:12Z","kind":"error","title":"Result: bash","ok":false,"runId":"r1"}""",
            // No tool.use seen (window cut it off): the lone failure is still recorded.
            """{"ts":"2026-12-05T10:01:00Z","kind":"error","title":"Result: browser.click","ok":false,"runId":"r1"}""",
        )
        val rows = timelineRows(org.json.JSONObject(timeline), feed)
        val failed = rows.filter { it.kind == TimelineRowKind.STEP }
        assertEquals(2, failed.size)
        assertEquals("✗", timelineMark(failed[0]))
        assertEquals("Running a command", failed[0].title)
        assertTrue(!failed[0].ok)
        assertTrue(failed[1].title.contains("click", ignoreCase = true))
        assertTrue(!failed[1].ok)
    }

    @Test
    fun `open steps and rows sort chronologically with the hand back last`() {
        val feed = activity(
            """{"ts":"2026-12-05T10:00:10Z","kind":"tool","title":"Tool: browser.search",
                "detail":"{\"query\":\"socks\"}","runId":"r1"}""",
        )
        val takenAt = parseIsoMs("2026-12-05T10:07:00Z")
        val rows = timelineRows(org.json.JSONObject(timeline), feed, handbackAtMs = takenAt)
        // Chronological: everything the laptop recorded first (10:00–10:05), the owner's
        // hand-back (10:07) last — it is the newest event of the round trip.
        assertTrue(rows.first().kind == TimelineRowKind.RUN)
        val handback = rows.last()
        assertEquals(TimelineRowKind.HAND_BACK, handback.kind)
        assertEquals("You took control", handback.title)
        assertEquals(takenAt, handback.startedAtMs)
        // The step is still open (⟳): its result never arrived in the feed window.
        val step = rows.first { it.kind == TimelineRowKind.STEP }
        assertTrue(step.isOpen)
        assertEquals("⟳", timelineMark(step))
        assertEquals("Searching socks", step.title)
    }

    @Test
    fun `no sources at all still yields a safe empty list`() {
        assertTrue(timelineRows(null, null).isEmpty())
        // Feed without a timeline: no run ids are known, so no steps can attach.
        val feed = activity("""{"ts":"2026-12-05T10:00:10Z","kind":"tool","title":"Tool: bash","detail":"{}","runId":"r1"}""")
        assertTrue(timelineRows(null, feed).isEmpty())
    }

    @Test
    fun `generic results close the newest open step`() {
        // ISSUE-1 round 2: the host writes "Result: tool" when it lacks the tool name —
        // those must close the NEWEST open step, not the oldest, or recent calls stay
        // open forever with made-up durations.
        val feed = activity(
            """{"ts":"2026-12-05T10:00:10Z","kind":"tool","title":"Tool: WaitForMcpServers","detail":"{}","runId":"r1"}""",
            """{"ts":"2026-12-05T10:00:20Z","kind":"tool","title":"Tool: browser.open","detail":"{\"url\":\"https://x\"}","runId":"r1"}""",
            """{"ts":"2026-12-05T10:00:30Z","kind":"result","title":"Result: tool","ok":true,"runId":"r1"}""",
        )
        val rows = timelineRows(org.json.JSONObject(timeline), feed)
        val steps = rows.filter { it.kind == TimelineRowKind.STEP }
        assertEquals(2, steps.size)
        // The newest open step (browser.open) is the one the generic result closed…
        val closed = steps.last { it.endedAtMs > 0 }
        assertTrue("the generic result closes the newest open step", closed.title.contains("Opening x"))
        // …and the older step stays open (⟳) — its own result never arrived.
        assertTrue(steps.first { it.title.contains("Wait") }.isOpen)
    }
}