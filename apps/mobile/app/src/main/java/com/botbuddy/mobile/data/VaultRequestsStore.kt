package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The origins whose vault waits expire after 30 minutes (docs/VAULT_PLAN.md D-V3) —
 * the same family the approval policy calls BACKGROUND_ORIGINS. Chat- and phone-origin
 * waits carry no expiry: the owner's attention in an active session is unbounded.
 */
val VAULT_BACKGROUND_ORIGINS = setOf("background", "routine", "trigger")

/**
 * One pending vault capture (V-14): a run asked for information the vault does not have
 * and the owner must supply. Metadata only — `fields` are the WANTED FIELD NAMES, there
 * are no values anywhere in this model by construction (AC-1): values exist solely in
 * the capture sheet's local text-field state and never enter any store, list, or log.
 */
data class VaultRequestUi(
    val requestId: String,
    val taskId: String,
    val runId: String,
    val kind: String,
    val site: String,
    val title: String,
    val fields: List<String>,
    val createdAt: String,
    val origin: String = "",
    val expiresAt: String = "",
) {
    /** A run parked in the background (routine/trigger/background origin) asked for this. */
    val backgroundOrigin: Boolean get() = origin in VAULT_BACKGROUND_ORIGINS

    /** D-V3: only background-origin waits carry a 30-minute expiry clock. */
    val hasExpiry: Boolean get() = expiresAt.isNotBlank()
}

/** Parse one `/vault/requests` row or `vault.requested` payload; null when it has no id. */
fun parseVaultRequest(row: JSONObject): VaultRequestUi? {
    val id = row.optText("requestId")
    if (id.isEmpty()) return null
    return VaultRequestUi(
        requestId = id,
        taskId = row.optText("taskId"),
        runId = row.optText("runId"),
        kind = row.optText("kind"),
        site = row.optText("site"),
        title = row.optText("title"),
        fields = row.optJSONArray("fields")?.let { array ->
            (0 until array.length()).mapNotNull { index -> array.textAt(index).ifBlank { null } }
        } ?: emptyList(),
        createdAt = row.optText("createdAt"),
        origin = row.optText("origin"),
        expiresAt = row.optText("expiresAt"),
    )
}

/** The capture sheet's kind word ("Login", "Card", …) — VaultCategory's vocabulary, singular. */
fun vaultKindLabel(kind: String): String = when (kind) {
    "login" -> "Login"
    "card" -> "Card"
    "address" -> "Address"
    "personal" -> "Personal info"
    "note" -> "Note"
    "id" -> "ID"
    else -> kind.replaceFirstChar { it.uppercase() }
}

/**
 * The merged Needs-you pill count (V-14): pending approvals + pending vault captures.
 * The pill's tap opens whichever surface has something (approvals sheet first, capture
 * surface otherwise) — the count is the one contract both sides share.
 */
fun needsYouCount(approvalsPending: Int, vaultRequestsPending: Int): Int =
    approvalsPending + vaultRequestsPending

/**
 * Pending vault captures (the AppGraph store pattern, mirroring [ApprovalsStore]): SSE
 * keeps the list live, `GET /vault/requests` reconciles it on connect, a locally-POSTed
 * fulfill/deny mirrors the resolution without waiting for SSE. Nothing persists — the
 * laptop owns the wait lifecycle.
 */
class VaultRequestsStore {

    private val _pending = MutableStateFlow<List<VaultRequestUi>>(emptyList())
    val pending: StateFlow<List<VaultRequestUi>> = _pending

    /** Replace the whole list from a GET /vault/requests body (reconcile on connect). */
    fun load(body: String) {
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return
        _pending.value = (0 until array.length())
            .mapNotNull { array.optJSONObject(it) }
            .mapNotNull { parseVaultRequest(it) }
    }

    /** SSE `vault.requested`: add (or refresh) one request, newest first. */
    fun onRequested(payload: JSONObject) {
        val row = parseVaultRequest(payload) ?: return
        _pending.value = listOf(row) + _pending.value.filter { it.requestId != row.requestId }
    }

    /** SSE `vault.resolved`: the request leaves the pending set whatever the outcome was. */
    fun onResolved(payload: JSONObject) {
        val id = payload.optText("requestId")
        if (id.isNotEmpty()) remove(id)
    }

    /** A fulfill/deny POSTed from this device: mirror the SSE path without waiting. */
    fun onResolvedLocally(requestId: String) = remove(requestId)

    private fun remove(id: String) {
        _pending.value = _pending.value.filterNot { it.requestId == id }
    }

    fun byId(id: String): VaultRequestUi? = _pending.value.firstOrNull { it.requestId == id }
}
