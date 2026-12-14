package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure list logic for Tasks v2 (sprint 9, R3-02; TASK-02): the Active · Waiting on you ·
 * Done segments with counts, the source filter chips, and the per-segment sort. No Android
 * classes — the JVM tests pin every bucket, exactly like [groupSessionsByDate] for chats.
 *
 * The host's task rows carry no "kind" column; a task's source is derivable from what the
 * host itself writes: routine tasks are created with `origin: "routine"`, coding tasks
 * title themselves "Coding: {folder}" (their runs are mode "yolo"), everything else is a
 * chat task — including phone-origin runs (`origin: "phone"`), which are still chats.
 */

/** Which surface a task came from — the filter chips All · Chats · Routines · Coding. */
enum class TaskKind { CHAT, ROUTINE, CODING }

/** The three segments a task lives in (plan §4.7). */
enum class TaskSegment { ACTIVE, WAITING, DONE }

/** One `/tasks` row, parsed once with the JSON-null fixes applied (ENG-02). */
data class TasksTask(
    val id: String,
    val title: String,
    val goal: String,
    /** created | running | waiting | done | failed — exactly what the host writes. */
    val status: String,
    /** chat | phone | routine — the host's origin stamp. */
    val origin: String,
    val sessionId: String,
    val error: String,
    /** created_at in epoch ms; 0 when missing/unparsable (sorts oldest, never crashes). */
    val startedAtMs: Long,
    /** updated_at in epoch ms — the host stamps it on every status change. */
    val finishedAtMs: Long,
    /** Multi-bot attribution (HW-27 / D-MB-11). */
    val botId: String = "",
    val botName: String = "",
    val botAvatarUpdatedAt: String = "",
)

/** Segment counts over the whole list (the chips show them even when filtered). */
data class TaskSegmentCounts(val active: Int, val waiting: Int, val done: Int) {
    val total: Int get() = active + waiting + done
}

/** Parse a `/tasks` array body, tolerating garbage rows instead of losing the list. */
fun parseTasks(body: String): List<TasksTask> {
    val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optText("id")
        // An id-less row has no card key and no `task.updated` target — drop it.
        if (id.isEmpty()) return@mapNotNull null
        TasksTask(
            id = id,
            title = row.optText("title"),
            goal = row.optText("goal"),
            status = row.optText("status"),
            origin = row.optText("origin"),
            sessionId = row.optText("session_id"),
            error = row.optText("error"),
            startedAtMs = parseIsoMs(row.optText("created_at")),
            finishedAtMs = parseIsoMs(row.optText("updated_at")),
            botId = row.optText("bot_id").ifBlank { row.optText("botId") },
            botName = row.optText("botName"),
            botAvatarUpdatedAt = row.optText("botAvatarUpdatedAt"),
        )
    }
}

/** A task's source (see the file comment): routine by origin, coding by its own title. */
fun taskKind(task: TasksTask): TaskKind = when {
    task.origin == "routine" -> TaskKind.ROUTINE
    task.title.trim().startsWith("Coding:", ignoreCase = true) -> TaskKind.CODING
    else -> TaskKind.CHAT
}

/** A task with a pending owner wait is Waiting; done/failed/interrupted is Done; the rest is Active. */
fun taskSegment(task: TasksTask): TaskSegment = when (task.status) {
    "waiting" -> TaskSegment.WAITING
    "done", "failed", "interrupted" -> TaskSegment.DONE
    else -> TaskSegment.ACTIVE // created and running are both live work
}

/** Counts over the WHOLE list, both sources of status (REST rows and `task.updated`). */
fun segmentCounts(tasks: List<TasksTask>): TaskSegmentCounts {
    var active = 0
    var waiting = 0
    var done = 0
    for (task in tasks) {
        when (taskSegment(task)) {
            TaskSegment.ACTIVE -> active++
            TaskSegment.WAITING -> waiting++
            TaskSegment.DONE -> done++
        }
    }
    return TaskSegmentCounts(active, waiting, done)
}

/**
 * One segment's slice, sorted for reading: Active by started desc (newest work first),
 * Done by finished desc (the record reads backwards from now), Waiting by the host's
 * last update. The host already returns updated_at desc, so this only re-orders within
 * segments — a stable sort keeps ties (same millisecond) in host order.
 */
fun tasksInSegment(tasks: List<TasksTask>, segment: TaskSegment): List<TasksTask> =
    tasks.filter { taskSegment(it) == segment }
        .let { slice ->
            when (segment) {
                TaskSegment.ACTIVE -> slice.sortedByDescending { it.startedAtMs }
                else -> slice.sortedByDescending { it.finishedAtMs }
            }
        }

/** null kind = the All chip: everything, unfiltered. */
fun filterByKind(tasks: List<TasksTask>, kind: TaskKind?): List<TasksTask> =
    if (kind == null) tasks else tasks.filter { taskKind(it) == kind }

/** Blank botId = All bots; otherwise keeps tasks belonging to that bot (D-MB-11). */
fun filterTasksByBot(tasks: List<TasksTask>, botId: String): List<TasksTask> =
    if (botId.isBlank()) tasks else tasks.filter { it.botId == botId }

// ---------- F-41: statuses speak, and a stuck task says so ----------

/** After this long a task with no recorded step is not "working" — it is stalled. */
const val TASK_STALLED_AFTER_MS = 10 * 60_000L

/**
 * The chip's word for every host status (F-41: the raw token never reaches the card):
 * created → Starting, running → Working, waiting → Waiting on you, done → Done,
 * failed → Failed, anything else → Stopped.
 */
fun taskStatusWord(status: String): String = when (status) {
    "created" -> "Starting"
    "running" -> "Working"
    "waiting" -> "Waiting on you"
    "done" -> "Done"
    "failed" -> "Failed"
    else -> "Stopped"
}

/**
 * F-41: a task that never produced a step and has sat past [TASK_STALLED_AFTER_MS] is
 * STALLED — no timer, no Stop, no Take control (the host lost it or never started it).
 * Only live statuses can stall; a waiting task is legitimately parked on the owner.
 */
fun taskIsStalled(task: TasksTask, hasSteps: Boolean, nowMs: Long): Boolean {
    if (hasSteps) return false
    if (task.status != "created" && task.status != "running") return false
    if (task.startedAtMs <= 0L) return false
    return nowMs - task.startedAtMs > TASK_STALLED_AFTER_MS
}
