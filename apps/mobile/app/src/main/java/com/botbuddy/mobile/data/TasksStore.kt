package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** One Take-control hand-off in flight: the task card opened the Remote screen. */
data class TaskHandoff(val taskId: String, val title: String, val takenAtMs: Long)

/**
 * Tasks v2's process-wide state (sprint 9, R3-02): the task list, the per-task timeline
 * bodies, the shared activity feed, and the Take-control round trip. Fed from two sides —
 * REST refreshes (TasksScreen) and the SSE `task.updated` event ([onTaskUpdated], TASK-08:
 * a task's status changes live, without a refetch per event; list order catches up on the
 * screen's next poll). Nothing here is persisted: like the run card, tasks are a view of
 * the laptop, rebuilt on entry.
 */
class TasksStore {

    /** Clock injection for the JVM tests, same pattern as RunStore. */
    internal var now: () -> Long = { System.currentTimeMillis() }

    private val _tasks = MutableStateFlow<List<TasksTask>>(emptyList())
    val tasks: StateFlow<List<TasksTask>> = _tasks

    /** The raw `/tasks/:id/timeline` body per task id, cached from the screen's fetches. */
    private val _timelines = MutableStateFlow<Map<String, JSONObject>>(emptyMap())
    val timelines: StateFlow<Map<String, JSONObject>> = _timelines

    /** The raw `/activity` array (newest first) — one fetch serves every expanded card. */
    private val _activity = MutableStateFlow<JSONArray?>(null)
    val activity: StateFlow<JSONArray?> = _activity

    /** Non-null while the owner is away taking control of a task (the Remote banner). */
    private val _handoff = MutableStateFlow<TaskHandoff?>(null)
    val handoff: StateFlow<TaskHandoff?> = _handoff

    /** Completed round trips: taskId → the moment control was taken (the timeline row). */
    private val _handbacks = MutableStateFlow<Map<String, Long>>(emptyMap())
    val handbacks: StateFlow<Map<String, Long>> = _handbacks

    /** Replace the whole list from a `/tasks` body (the screen's REST refresh). */
    fun load(body: String) {
        _tasks.value = parseTasks(body)
    }

    /**
     * SSE `task.updated` `{taskId, status, waitId}` — update the matching task IN PLACE
     * (TASK-08). A task nobody has seen yet is ignored: the screen's refresh owns list
     * shape; this event only moves a known task between segments and refreshes its stamp.
     */
    fun onTaskUpdated(payload: JSONObject) {
        val id = payload.optText("taskId")
        val status = payload.optText("status")
        if (id.isEmpty() || status.isEmpty()) return
        val current = _tasks.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return
        val updated = current[index].copy(status = status, finishedAtMs = now())
        _tasks.value = current.toMutableList().apply { set(index, updated) }
    }

    /** Cache a timeline body (the screen fetches it for active/waiting/open tasks). */
    fun putTimeline(taskId: String, body: String) {
        val parsed = runCatching { JSONObject(body) }.getOrNull() ?: return
        _timelines.value = _timelines.value + Pair(taskId, parsed)
    }

    /** Cache the shared activity feed body. */
    fun putActivity(body: String) {
        _activity.value = runCatching { JSONArray(body) }.getOrNull()
    }

    /** Take control pressed on a task: remember it so Remote can show the banner. */
    fun beginHandoff(taskId: String, title: String) {
        _handoff.value = TaskHandoff(taskId, title, now())
    }

    /**
     * The owner left Remote: the hand-back moment. Moves the pending hand-off into the
     * completed round trips (the task's timeline gains the "You took control" row) and
     * clears the banner. Returns the task the hand-back closed, or null when Remote was
     * opened from the Hub directly (no round trip to record).
     */
    fun handbackFromRemote(): TaskHandoff? {
        val pending = _handoff.value ?: return null
        _handoff.value = null
        _handbacks.value = _handbacks.value + Pair(pending.taskId, pending.takenAtMs)
        return pending
    }

    /** The timeline rows for one task, derived from the cached sources (may be empty). */
    fun rowsFor(taskId: String): List<TimelineRow> = timelineRows(
        timeline = _timelines.value[taskId],
        activity = _activity.value,
        handbackAtMs = _handbacks.value[taskId],
    )
}
