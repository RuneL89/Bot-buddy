package com.botbuddy.mobile

import com.botbuddy.mobile.data.TaskKind
import com.botbuddy.mobile.data.TaskSegment
import com.botbuddy.mobile.data.TasksStore
import com.botbuddy.mobile.data.filterByKind
import com.botbuddy.mobile.data.parseTasks
import com.botbuddy.mobile.data.segmentCounts
import com.botbuddy.mobile.data.taskKind
import com.botbuddy.mobile.data.taskSegment
import com.botbuddy.mobile.data.tasksInSegment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 9 pure list logic (R3-02, TASK-02/TASK-08): the Active · Waiting on you · Done
 * segments with counts, the source filters, the per-segment sort, and the SSE in-place
 * update. Timestamps are real ISO instants so [parseTasks]' parsing is pinned too.
 */
class TaskListsTest {

    private fun task(
        id: String,
        title: String,
        status: String,
        origin: String = "chat",
        createdAt: String = "2026-12-05T10:00:00Z",
        updatedAt: String = "2026-12-05T11:00:00Z",
    ) = com.botbuddy.mobile.data.TasksTask(
        id = id,
        title = title,
        goal = "do the thing",
        status = status,
        origin = origin,
        sessionId = "s-$id",
        error = "",
        startedAtMs = com.botbuddy.mobile.data.parseIsoMs(createdAt),
        finishedAtMs = com.botbuddy.mobile.data.parseIsoMs(updatedAt),
    )

    @Test
    fun `segments bucket by status and count`() {
        val tasks = listOf(
            task("a", "running thing", "running"),
            task("b", "just created", "created"),
            task("c", "asks you", "waiting"),
            task("d", "finished", "done"),
            task("e", "exploded", "failed"),
        )
        assertEquals(TaskSegment.ACTIVE, taskSegment(tasks[0]))
        assertEquals(TaskSegment.ACTIVE, taskSegment(tasks[1]))
        assertEquals(TaskSegment.WAITING, taskSegment(tasks[2]))
        assertEquals(TaskSegment.DONE, taskSegment(tasks[3]))
        assertEquals(TaskSegment.DONE, taskSegment(tasks[4]))
        val counts = segmentCounts(tasks)
        assertEquals(2, counts.active)
        assertEquals(1, counts.waiting)
        assertEquals(2, counts.done)
        assertEquals(5, counts.total)
    }

    @Test
    fun `unknown status reads as active so new host states stay visible`() {
        // A future host status must not silently file itself as Done — the safe default
        // is Active, where a stuck task is SEEN.
        assertEquals(TaskSegment.ACTIVE, taskSegment(task("x", "odd", "paused")))
    }

    @Test
    fun `a created task with no step is stalled after ten minutes`() {
        // F-41: the stale "created" card must not tick forever with Stop and Take control —
        // past the stall window it reads as Stalled and loses those actions entirely.
        val created = task("c", "never got going", "created")
        val justPastStall = created.startedAtMs + com.botbuddy.mobile.data.TASK_STALLED_AFTER_MS + 1
        val anHourLater = created.startedAtMs + 3_600_000L
        assertTrue(com.botbuddy.mobile.data.taskIsStalled(created, hasSteps = false, nowMs = justPastStall))
        assertTrue(com.botbuddy.mobile.data.taskIsStalled(created, hasSteps = false, nowMs = anHourLater))
        // Fresh, or with steps, or already parked on the owner: not stalled.
        assertTrue(!com.botbuddy.mobile.data.taskIsStalled(created, hasSteps = false, nowMs = created.startedAtMs + 60_000))
        assertTrue(!com.botbuddy.mobile.data.taskIsStalled(created, hasSteps = true, nowMs = anHourLater))
        assertTrue(!com.botbuddy.mobile.data.taskIsStalled(task("w", "asks you", "waiting"), hasSteps = false, nowMs = anHourLater))
    }

    @Test
    fun `every host status has a word`() {
        // F-41: the chip never shows the raw token.
        assertEquals("Starting", com.botbuddy.mobile.data.taskStatusWord("created"))
        assertEquals("Working", com.botbuddy.mobile.data.taskStatusWord("running"))
        assertEquals("Waiting on you", com.botbuddy.mobile.data.taskStatusWord("waiting"))
        assertEquals("Done", com.botbuddy.mobile.data.taskStatusWord("done"))
        assertEquals("Failed", com.botbuddy.mobile.data.taskStatusWord("failed"))
        assertEquals("Stopped", com.botbuddy.mobile.data.taskStatusWord("cancelled"))
        assertEquals("Stopped", com.botbuddy.mobile.data.taskStatusWord("something-new"))
    }

    @Test
    fun `kind maps from origin and title stamps`() {
        // The host writes origin "routine" for scheduled tasks.
        assertEquals(TaskKind.ROUTINE, taskKind(task("a", "Morning briefing", "done", origin = "routine")))
        // Coding tasks title themselves "Coding: {folder}" — including phone-origin ones.
        assertEquals(TaskKind.CODING, taskKind(task("b", "Coding: bot-buddy", "done", origin = "chat")))
        assertEquals(TaskKind.CODING, taskKind(task("c", "Coding: notes", "done", origin = "phone")))
        // Everything else is a chat task.
        assertEquals(TaskKind.CHAT, taskKind(task("d", "Find a sweater", "done", origin = "chat")))
        assertEquals(TaskKind.CHAT, taskKind(task("e", "Find a sweater", "done", origin = "phone")))
    }

    @Test
    fun `filter chips keep All and slice by kind`() {
        val tasks = listOf(
            task("a", "chat task", "done"),
            task("b", "Morning briefing", "done", origin = "routine"),
            task("c", "Coding: app", "done"),
        )
        assertEquals(3, filterByKind(tasks, null).size)
        assertEquals(listOf("a"), filterByKind(tasks, TaskKind.CHAT).map { it.id })
        assertEquals(listOf("b"), filterByKind(tasks, TaskKind.ROUTINE).map { it.id })
        assertEquals(listOf("c"), filterByKind(tasks, TaskKind.CODING).map { it.id })
    }

    @Test
    fun `active sorts by started desc done by finished desc`() {
        val tasks = listOf(
            task("old-active", "first", "created", createdAt = "2026-12-05T08:00:00Z"),
            task("new-active", "second", "running", createdAt = "2026-12-05T09:00:00Z"),
            task("old-done", "finished early", "done", createdAt = "2026-12-05T07:00:00Z", updatedAt = "2026-12-05T08:30:00Z"),
            task("new-done", "finished late", "failed", createdAt = "2026-12-05T07:30:00Z", updatedAt = "2026-12-05T10:30:00Z"),
        )
        assertEquals(listOf("new-active", "old-active"), tasksInSegment(tasks, TaskSegment.ACTIVE).map { it.id })
        assertEquals(listOf("new-done", "old-done"), tasksInSegment(tasks, TaskSegment.DONE).map { it.id })
    }

    @Test
    fun `parse tolerates garbage bodies and null fields`() {
        assertEquals(0, parseTasks("not json at all").size)
        val parsed = parseTasks("""[{"id":"t1","title":"with nulls","goal":null,"status":"running","origin":"chat","session_id":null,"created_at":"2026-12-05T10:00:00Z","updated_at":"2026-12-05T11:00:00Z"},{"noId":true}]""")
        // The id-less row is dropped (no card key, no `task.updated` target).
        assertEquals(1, parsed.size)
        assertEquals("t1", parsed[0].id)
        // ENG-02: JSON null must never read as the literal text "null".
        assertEquals("", parsed[0].goal)
        assertEquals("", parsed[0].sessionId)
        assertEquals(com.botbuddy.mobile.data.parseIsoMs("2026-12-05T10:00:00Z"), parsed[0].startedAtMs)
    }

    // ---------- TasksStore: SSE in place + hand-off round trip ----------

    @Test
    fun `task updated moves a known task in place and ignores strangers`() {
        val store = TasksStore()
        store.load(
            """[{"id":"a","title":"one","goal":"","status":"running","origin":"chat",
                "created_at":"2026-12-05T10:00:00Z","updated_at":"2026-12-05T10:00:00Z"},
               {"id":"b","title":"two","goal":"","status":"done","origin":"routine",
                "created_at":"2026-12-05T09:00:00Z","updated_at":"2026-12-05T09:30:00Z"}]""",
        )
        store.now = { 1_000L }
        store.onTaskUpdated(JSONObject().put("taskId", "a").put("status", "waiting").put("waitId", "w1"))
        val moved = store.tasks.value.first { it.id == "a" }
        assertEquals("waiting", moved.status)
        assertEquals(1_000L, moved.finishedAtMs) // the SSE moment, not a refetch
        assertEquals("done", store.tasks.value.first { it.id == "b" }.status) // untouched
        // Unknown task: no crash, no phantom row — the screen's refresh owns list shape.
        store.onTaskUpdated(JSONObject().put("taskId", "ghost").put("status", "done"))
        assertEquals(2, store.tasks.value.size)
        // Empty payload fields are ignored, never a blanket status change.
        store.onTaskUpdated(JSONObject().put("taskId", "a"))
        assertEquals("waiting", store.tasks.value.first { it.id == "a" }.status)
    }

    @Test
    fun `handoff round trip records the hand back and clears the banner`() {
        val store = TasksStore()
        store.now = { 5_000L }
        assertNull(store.handoff.value)
        assertNull(store.handbackFromRemote()) // Remote opened from the Hub: no round trip
        store.beginHandoff("t1", "Buy socks")
        assertEquals("t1", store.handoff.value?.taskId)
        assertEquals("Buy socks", store.handoff.value?.title)
        val returned = store.handbackFromRemote()
        assertEquals("t1", returned?.taskId)
        assertNull(store.handoff.value) // banner gone
        assertEquals(5_000L, store.handbacks.value["t1"]) // the timeline row's moment
        // A second leave with no pending hand-off records nothing new.
        assertNull(store.handbackFromRemote())
        assertEquals(1, store.handbacks.value.size)
    }

    @Test
    fun `timeline and activity caches store what the fetches returned`() {
        val store = TasksStore()
        store.putTimeline("t1", "not json") // garbage never poisons the cache
        assertTrue(store.timelines.value.isEmpty())
        store.putTimeline("t1", """{"runs":[],"waits":[],"approvals":[]}""")
        assertEquals(1, store.timelines.value.size)
        store.putActivity("""[{"ts":"2026-12-05T10:00:00Z","kind":"tool","runId":"r1"}]""")
        assertEquals("tool", store.activity.value?.optJSONObject(0)?.optString("kind"))
    }
}
