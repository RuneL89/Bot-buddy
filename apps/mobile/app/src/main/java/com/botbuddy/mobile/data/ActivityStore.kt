package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class ActivityUi(
    val ts: String,
    val kind: String,
    val title: String,
    val detail: String,
    val ok: Boolean,
    val file: String,
    /** The run this row belongs to (R3-03 grouping); blank for non-run rows. */
    val runId: String = "",
    /** The raw tool name (R3-03 humanised phrases); blank for non-tool rows. */
    val tool: String = "",
    /** The full args JSON behind the details toggle (TASK-05); blank when none. */
    val args: String = "",
    /**
     * F-18: the host's one-line human summary for the row ("Read the page · www2.hm.com").
     * Blank for live SSE rows and older hosts — [activityPhrase] then derives words from
     * the tool and its arguments, never raw JSON.
     */
    val summary: String = "",
    /** Multi-bot attribution (HW-27 / D-MB-11). */
    val botId: String = "",
    val botName: String = "",
    val botAvatarUpdatedAt: String = "",
)

/**
 * Activity feed: GET /activity on entry (merged, persisted on the laptop) plus live
 * run events from SSE on top. Screenshots render inline from /screenshots/<file>.
 * Rendering groups by run through [groupActivityByRun] (ActivityGroups.kt).
 */
class ActivityStore {

    val items = MutableStateFlow<List<ActivityUi>>(emptyList())

    fun load(body: String) {
        val array = JSONArray(body)
        items.value = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ActivityUi(
                ts = row.optText("ts"),
                kind = row.optText("kind"),
                title = row.optText("title"),
                detail = row.optText("detail"),
                ok = row.optBoolean("ok", true),
                file = row.optText("file"),
                runId = row.optText("runId"),
                tool = row.optText("tool"),
                args = row.optText("args"),
                // F-18: the laptop speaks first — a one-line summary per stored row.
                summary = row.optText("summary"),
                botId = row.optText("botId"),
                botName = row.optText("botName"),
                botAvatarUpdatedAt = row.optText("botAvatarUpdatedAt"),
            )
        }
    }

    fun onRunEvent(payload: JSONObject) {
        val type = payload.optText("type")
        val now = java.time.Instant.now().toString()
        val tool = payload.optText("name")
        val botId = payload.optText("botId")
        val botName = payload.optText("botName")
        val item = when (type) {
            "tool.use" -> ActivityUi(
                ts = now,
                kind = "tool",
                title = "Tool: $tool",
                detail = payload.optJSONObject("input")?.toString()?.take(160) ?: "",
                ok = true,
                file = "",
                runId = payload.optText("runId"),
                tool = tool,
                args = payload.optJSONObject("input")?.toString() ?: "",
                botId = botId,
                botName = botName,
            )
            "tool.result" -> {
                val rawSummary = payload.optText("summary").take(240)
                ActivityUi(
                    now,
                    if (payload.optBoolean("ok", true)) "result" else "error",
                    "Result: $tool",
                    rawSummary,
                    payload.optBoolean("ok", true),
                    "",
                    runId = payload.optText("runId"),
                    tool = tool,
                    // Live rows carry the same guard as REST rows: a JSON blob is not words.
                    summary = if (isJsonLooking(rawSummary)) "" else rawSummary,
                    botId = botId,
                    botName = botName,
                )
            }
            "error" -> ActivityUi(
                now,
                "error",
                "Run error",
                payload.optText("message").take(240),
                false,
                "",
                runId = payload.optText("runId"),
                botId = botId,
                botName = botName,
            )
            else -> return
        }
        items.value = (listOf(item) + items.value).take(150)
    }
}
