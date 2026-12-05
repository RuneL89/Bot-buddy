package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class ApprovalUi(
    val id: String,
    val toolName: String,
    val actionClass: String,
    val riskSummary: String,
    val origin: String,
    val expiresAt: String,
    val createdAt: String,
    /** HW-7: the host's human title ("Run command"); falls back to the tool humaniser. */
    val title: String = "",
) {
    /** What the card shows as the headline — the host title when present, else local. */
    val displayTitle: String
        get() = title.ifBlank { humaniseToolName(toolName) }
}

/** Pending approval cards. SSE keeps it live; GET /approvals fills it on entry. */
class ApprovalsStore {

    val pending = MutableStateFlow<List<ApprovalUi>>(emptyList())

    fun load(body: String) {
        val array = JSONArray(body)
        val rows = (0 until array.length())
            .map { array.getJSONObject(it) }
            .filter { it.optString("status") == "pending" }
            .map { it.toUi() }
        pending.value = rows
    }

    fun onCreated(payload: JSONObject) {
        val row = payload.toUi()
        pending.value = listOf(row) + pending.value.filter { it.id != row.id }
    }

    fun onDecided(payload: JSONObject) {
        val id = payload.optString("id")
        pending.value = pending.value.filter { it.id != id }
    }

    fun onExpiredOrGone(id: String) {
        pending.value = pending.value.filter { it.id != id }
    }

    private fun JSONObject.toUi(): ApprovalUi = ApprovalUi(
        id = optText("id"),
        toolName = optText("tool_name"),
        actionClass = optText("action_class"),
        riskSummary = optText("risk_summary"),
        origin = optText("origin"),
        expiresAt = optText("expires_at"),
        createdAt = optText("created_at"),
        // HW-7: hosts since sprint 5 send a humanised `title` on rows and SSE events.
        title = optText("title"),
    )
}
