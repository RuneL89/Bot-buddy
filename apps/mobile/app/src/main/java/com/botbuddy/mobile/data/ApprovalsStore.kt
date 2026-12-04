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
)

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
        id = optString("id"),
        toolName = optString("tool_name"),
        actionClass = optString("action_class"),
        riskSummary = optString("risk_summary"),
        origin = optString("origin"),
        // org.json's optString returns the literal "null" for JSON nulls — normalize.
        expiresAt = nullable("expires_at"),
        createdAt = nullable("created_at"),
    )

    private fun JSONObject.nullable(key: String): String =
        if (isNull(key) || !has(key)) "" else optString(key)
}
