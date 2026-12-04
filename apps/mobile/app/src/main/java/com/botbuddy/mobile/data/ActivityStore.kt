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
)

/**
 * Activity feed: GET /activity on entry (merged, persisted on the laptop) plus live
 * run events from SSE on top. Screenshots render inline from /screenshots/<file>.
 */
class ActivityStore {

    val items = MutableStateFlow<List<ActivityUi>>(emptyList())

    fun load(body: String) {
        val array = JSONArray(body)
        items.value = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ActivityUi(
                ts = row.optString("ts"),
                kind = row.optString("kind"),
                title = row.optString("title"),
                detail = row.optString("detail"),
                ok = row.optBoolean("ok", true),
                file = row.optString("file"),
            )
        }
    }

    fun onRunEvent(payload: JSONObject) {
        val type = payload.optString("type")
        val now = java.time.Instant.now().toString()
        val item = when (type) {
            "tool.use" -> ActivityUi(now, "tool", "Tool: ${payload.optString("name")}", payload.optJSONObject("input")?.toString()?.take(160) ?: "", true, "")
            "tool.result" -> ActivityUi(
                now,
                if (payload.optBoolean("ok", true)) "result" else "error",
                "Result: ${payload.optString("name")}",
                payload.optString("summary").take(240),
                payload.optBoolean("ok", true),
                "",
            )
            "error" -> ActivityUi(now, "error", "Run error", payload.optString("message").take(240), false, "")
            else -> return
        }
        items.value = (listOf(item) + items.value).take(150)
    }
}
