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
    /** R2-04 (APPR-03): the redacted arguments JSON — the card's key facts come from here. */
    val argsJson: String = "",
    /** Host run that asked for this (in-chat cards above the composer match on it). */
    val runId: String = "",
    /** Multi-bot attribution (HW-27 / D-MB-11). */
    val botId: String = "",
    val botName: String = "",
    val botAvatarUpdatedAt: String = "",
) {
    /** What the card shows as the headline — the host title when present, else local. */
    val displayTitle: String
        get() = title.ifBlank { humaniseToolName(toolName) }
}

/**
 * One decided card, kept for the in-session trail (APPR-06): "✓ You approved · 14:32".
 * Fed from the SSE `approval.decided` payloads and backfilled from `GET /approvals`
 * (rows carry status + decided_at), newest first, capped — memory only.
 */
data class DecisionUi(
    val id: String,
    val toolName: String,
    val actionClass: String,
    /** Host status: allowed / denied / expired / cancelled. */
    val status: String,
    val decidedAt: String,
    val decidedBy: String = "",
    val botName: String = "",
) {
    /** The collapse line's verb; expired/cancelled read as themselves, never "approved". */
    val verb: String
        get() = when (status) {
            "allowed" -> "You approved"
            "denied" -> "You denied"
            "expired" -> "Expired"
            else -> "Cancelled"
        }

    /**
     * F-19: the row's headline — action class + verb phrase ("Sent an email"), never the
     * raw tool identifier. Same vocabulary the notification title uses (HW-7).
     */
    val displayTitle: String
        get() = decisionTitle(toolName, actionClass)
}

/** Pending approval cards. SSE keeps it live; GET /approvals fills it on entry. */
class ApprovalsStore {

    val pending = MutableStateFlow<List<ApprovalUi>>(emptyList())

    /** Decided cards, newest first (APPR-06 trail + past decisions). */
    val history = MutableStateFlow<List<DecisionUi>>(emptyList())

    /**
     * F-10: the last load's outcome for the screen's honest states — a failure message
     * while the last /approvals fetch failed, and [loaded] only true after one succeeded
     * (the "nothing is waiting on you" empty text may only ever show then).
     */
    val loadError = MutableStateFlow<String?>(null)
    val loaded = MutableStateFlow(false)

    /** Pending + decided in one snapshot for the decision sheet's context line. */
    fun load(body: String) {
        val array = JSONArray(body)
        val rows = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        pending.value = rows.filter { it.optString("status") == "pending" }.map { it.toUi() }
        // The host's list is the decision history's source of truth: backfill decided rows
        // (the SSE trail only remembers what happened while this process was alive).
        val past = rows.filter { it.optString("status") != "pending" }.map { it.toDecision() }
        history.value = mergeHistory(past)
        loaded.value = true
        loadError.value = null
    }

    /** F-10: a failed /approvals fetch is a state — the screen renders it, never the empty text. */
    fun onLoadFailed(message: String) {
        loadError.value = message
    }

    fun onCreated(payload: JSONObject) {
        val row = payload.toUi()
        pending.value = listOf(row) + pending.value.filter { it.id != row.id }
    }

    fun onDecided(payload: JSONObject) {
        val id = payload.optString("id")
        pending.value = pending.value.filter { it.id != id }
        recordDecision(payload)
    }

    /** A decision POSTed from this device: mirror the SSE path without waiting for it. */
    fun onDecidedLocally(id: String, decision: String, decidedBy: String = "you") {
        // Capture before the removal: the trail row keeps the card's tool/class for rendering.
        val known = pending.value.firstOrNull { it.id == id }
        pending.value = pending.value.filter { it.id != id }
        recordDecision(
            JSONObject()
                .put("id", id)
                .put("status", if (decision == "allow") "allowed" else "denied")
                .put("decided_at", java.time.Instant.now().toString())
                .put("decided_by", decidedBy)
                .put("tool_name", known?.toolName ?: "")
                .put("botName", known?.botName ?: ""),
            known?.actionClass ?: "",
        )
    }

    fun onExpiredOrGone(id: String) {
        pending.value = pending.value.filter { it.id != id }
    }

    /**
     * Merge freshly learned decided rows into the trail: newest first, one row per id,
     * SSE rows (which carry tool/class) win over REST rows for the same id, capped at
     * [HISTORY_MAX] so a long-lived process cannot grow this without bound.
     */
    private fun mergeHistory(incoming: List<DecisionUi>): List<DecisionUi> {
        val merged = LinkedHashMap<String, DecisionUi>()
        for (row in incoming) merged[row.id] = row
        for (row in history.value) merged.putIfAbsent(row.id, row)
        return merged.values
            .sortedByDescending { it.decidedAt.ifBlank { "" } }
            .take(HISTORY_MAX)
    }

    private fun recordDecision(payload: JSONObject, classFallback: String = "") {
        val id = payload.optString("id")
        if (id.isEmpty()) return
        val row = payload.toDecision(classFallback)
        history.value = mergeHistory(listOf(row))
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
        // R2-04: the card's key facts + "show exactly what runs" render from this.
        argsJson = optText("args_redacted_json"),
        runId = optText("run_id"),
        botId = optText("botId").ifBlank { optText("bot_id") },
        botName = optText("botName"),
        botAvatarUpdatedAt = optText("botAvatarUpdatedAt"),
    )

    private fun JSONObject.toDecision(classFallback: String = ""): DecisionUi = DecisionUi(
        id = optText("id"),
        toolName = optText("tool_name"),
        actionClass = optText("action_class").ifBlank { classFallback },
        status = optText("status").ifBlank { optText("decision") },
        decidedAt = optText("decided_at"),
        decidedBy = optText("decided_by"),
        botName = optText("botName"),
    )

    private companion object {
        /** Trail cap (ENG-05 doctrine): the newest decisions are the ones that matter. */
        const val HISTORY_MAX = 50
    }
}
