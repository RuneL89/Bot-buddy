package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Routines v2's process-wide state (F-34): the list the Routines screen renders, plus the
 * three SSE events the connection used to drop. `routine.started` marks a row "running
 * now", `routine.finished` clears the mark, `routine.paused` flips the enabled switch the
 * laptop just turned off — every mutation is local and the screen's next REST refresh is
 * still the source of truth. Nothing here is persisted: routines are a view of the laptop.
 */
class RoutinesStore {

    /** The `/routines` rows, newest-first as the host returns them. */
    private val _items = MutableStateFlow<List<JSONObject>>(emptyList())
    val items: StateFlow<List<JSONObject>> = _items

    /** Routine ids with a run in flight right now (the row's "running now" mark). */
    private val _runningIds = MutableStateFlow<Set<String>>(emptySet())
    val runningIds: StateFlow<Set<String>> = _runningIds

    /** Replace the whole list from a `/routines` body (the screen's REST refresh). */
    fun load(body: String) {
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return
        _items.value = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        // A routine that vanished cannot still be running; the refresh outranks the marks.
        val known = _items.value.map { it.optText("id") }.toSet()
        _runningIds.value = _runningIds.value intersect known
    }

    fun onRoutineStarted(payload: JSONObject) {
        val id = payload.optText("routineId")
        if (id.isNotEmpty()) _runningIds.value = _runningIds.value + id
    }

    fun onRoutineFinished(payload: JSONObject) {
        val id = payload.optText("routineId")
        if (id.isNotEmpty()) _runningIds.value = _runningIds.value - id
    }

    /** The laptop paused this routine (3 unopened runs, desktop toggle): flip the switch. */
    fun onRoutinePaused(payload: JSONObject) {
        val id = payload.optText("routineId")
        if (id.isEmpty()) return
        _runningIds.value = _runningIds.value - id
        _items.value = _items.value.map { row ->
            if (row.optText("id") == id && row.optBoolean("enabled")) {
                runCatching { JSONObject(row.toString()).put("enabled", false) }.getOrDefault(row)
            } else {
                row
            }
        }
    }

    /** The screen's per-row "· running now" suffix (pure, JVM-testable). */
    fun rowLineSuffix(id: String): String = if (id in _runningIds.value) " · running now" else ""
}
