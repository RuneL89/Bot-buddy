package com.botbuddy.mobile.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class SessionUi(val id: String, val title: String, val lastActiveAt: String, val botId: String = "")

data class ChatMessageUi(
    val id: String,
    val role: String,
    val content: String,
    val pending: Boolean,
    val queued: Boolean = false,
    /**
     * HW-7/HOST-05: the host flags its pending sentinel rows so the phone no longer has
     * to string-match "Working on it…". The literal text stays as the fallback for old
     * cached transcripts (see [isPlaceholder]).
     */
    val placeholder: Boolean = false,
    /** The run this message belongs to (host /messages rows carry it); blank when unknown. */
    val runId: String = "",
    /** Epoch ms from the host's createdAt ISO stamp; 0 when unknown (live deltas). */
    val createdAtMs: Long = 0L,
)

data class ToolActivity(val name: String, val since: Long)

/** F-24: one attachment chip's lifecycle — picked → uploading → ready (or failed). */
enum class AttachmentState { UPLOADING, READY, FAILED }

/** F-24: one attachment with its identity, size and per-chip state (never "emoji + name"). */
data class AttachmentUi(
    /** Local pick key (removed by × before the send); replaced by the uploadId when ready. */
    val key: String,
    val name: String,
    val sizeBytes: Long,
    val state: AttachmentState,
    /** Host upload id once READY — what POST /chat receives. */
    val uploadId: String = "",
    /** Local content Uri for image thumbnails; blank for documents. */
    val localUri: String = "",
) {
    val isImage: Boolean
        get() = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp").any { name.lowercase().endsWith(it) }
}

/** F-24: the plan's attachment limits — 8 files, 25 MB each. */
const val ATTACHMENT_MAX_FILES = 8
const val ATTACHMENT_MAX_BYTES = 25_000_000L

/**
 * F-24: the pre-upload gate — null to proceed, else the reason as a toast line. Pure so
 * the JVM suite pins the boundary; the caller checks BEFORE any bytes move.
 */
fun attachmentLimitReason(currentCount: Int, nextSizeBytes: Long): String? = when {
    currentCount >= ATTACHMENT_MAX_FILES -> "Up to $ATTACHMENT_MAX_FILES files per message"
    nextSizeBytes > ATTACHMENT_MAX_BYTES -> "Files up to 25 MB — this one is too big"
    else -> null
}

/**
 * One "Buddy says: …" line (CHAT-13, R1-07) from an SSE `notify` event. In-memory only
 * — the laptop owns the transcript; a reload or chat switch drops them, like deltas.
 */
data class ChatNotice(val id: String, val text: String, val atMs: Long)

/**
 * CU-04 (docs/CHAT_UX_PLAN.md §5.1): how much of one run's reasoning stream the chat may
 * hold — a TAIL, because the owner reads the whole thought in the sheet, not just the
 * latest line.
 */
const val THINKING_CAP_CHARS = 64_000

/**
 * Append to a run's thinking buffer keeping only the last [cap] characters (D-CU-9); pure
 * so append, cap and fold are pinned without store state or wall clock.
 */
fun appendThinkingTail(existing: String, delta: String, cap: Int = THINKING_CAP_CHARS): String {
    val grown = existing + delta
    return if (grown.length <= cap) grown else grown.substring(grown.length - cap)
}

/**
 * One persisted `run_events` row (the host's `GET /runs/:id` event list) reduced to its
 * reasoning text: null for every other event type and for rows whose `payload_json` does
 * not parse. The payload's `text` field carries the delta (runner.ts emits it per token).
 */
fun reasoningDeltaText(row: JSONObject): String? {
    if (row.optText("type") != "reasoning.delta") return null
    val payload = runCatching { JSONObject(row.optText("payload_json")) }.getOrNull() ?: return null
    return payload.optText("text")
}

/**
 * CU-04 lazy history (D-CU-12): concatenate the `reasoning.delta` rows of a `GET /runs/:id`
 * body (`{run, events}`, events in seq order) through the same 64 000 tail cap. Null means
 * the body is not a run record (offline, 404, garbage) — the honest "history unavailable"
 * case; "" means the run genuinely streamed no reasoning. Pure, JVM-tested.
 */
fun parseThinkingHistory(body: String): String? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    if (!root.has("run") || !root.has("events")) return null
    val events = root.optJSONArray("events") ?: return null
    var text = ""
    for (index in 0 until events.length()) {
        val row = events.optJSONObject(index) ?: continue
        val delta = reasoningDeltaText(row) ?: continue
        text = appendThinkingTail(text, delta)
    }
    return text
}

/**
 * The finished-group chip's visibility rule (docs/CHAT_UX_PLAN.md §5.3, probe resolution):
 * thinking "exists" is knowable only for the just-finished run (buffer non-empty); for a
 * historical run the state is unknown until the lazy probe runs, so the chip shows while
 * the runId is not yet probed. A probe that found no reasoning — or failed — turns the chip
 * off thereafter ([probed]). A blank runId has nothing attributable to fetch, so no chip.
 */
fun thinkingChipVisible(buffer: String, runId: String, probed: Set<String>): Boolean =
    buffer.isNotEmpty() || (runId.isNotBlank() && runId !in probed)

/**
 * CU-10 (docs/ANSWER_CLASSIFIER_PLAN.md §5.1): one run's answer/progress classification,
 * keyed by runId in [ChatStore.classifications]. Absent key = never requested. Both
 * non-ready states render identically — every row visible, no expander (D-AC-1: the fold
 * exists only when a ready label set says so).
 */
sealed interface ClassificationState {
    /** A fetch is in flight (claim published it; the fetch publishes the outcome next). */
    data object Loading : ClassificationState

    /**
     * The host's ready label set: messageId → `"answer"` | `"progress"`. Rows absent from
     * the map (or with any other label value) render visible — the D-AC-3 visibility bias
     * mirrored client-side; labels are data, never rendered text.
     */
    data class Ready(val labels: Map<String, String>) : ClassificationState

    /** The host could not classify (offline, 404, run still moving, provider failure). */
    data object Unavailable : ClassificationState
}

/**
 * CU-10 pure parser (§5.1, JVM-tested): a `ready` body becomes [ClassificationState.Ready]
 * keyed by messageId — the [optText] discipline everywhere (the `expiresAt:null` lesson:
 * JSON null never reads as the text "null"), blank `messageId` rows skipped, and an
 * unknown/blank `label` normalizes to `"answer"` (visibility bias). `"unavailable"`, any
 * malformed payload, or a null body (offline / non-2xx / garbage) becomes
 * [ClassificationState.Unavailable] — never a crash, never a hidden row. Unknown JSON
 * fields (`model`, `cached`) are ignored: they are for humans and logs.
 */
fun parseClassification(body: String?): ClassificationState {
    if (body == null) return ClassificationState.Unavailable
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return ClassificationState.Unavailable
    if (root.optText("status") != "ready") return ClassificationState.Unavailable
    val labels = root.optJSONArray("labels") ?: return ClassificationState.Ready(emptyMap())
    val map = HashMap<String, String>()
    for (index in 0 until labels.length()) {
        val row = labels.optJSONObject(index) ?: continue
        val messageId = row.optText("messageId")
        if (messageId.isBlank()) continue
        map[messageId] = if (row.optText("label") == "progress") "progress" else "answer"
    }
    return ClassificationState.Ready(map)
}

/** One live run per session (WORK-06: running is per chat, not global). */
data class RunInfo(val runId: String, val startedAt: Long)

/**
 * In-memory chat state fed by GET /messages + live SSE deltas. Mirrors the desktop
 * renderer: deltas accumulate per messageId and replace whatever placeholder text the
 * server had written; a reload from the laptop is the source of truth after a run ends.
 * Composer draft, attachments, model choice and the send pipeline live here too so a tab
 * switch (which disposes the chat screen) loses nothing. Only the draft persists — as the
 * owner's own typing it goes to plain prefs, so process death keeps it as well.
 */
class ChatStore(private val uiPrefs: SharedPreferences? = null) {

    val sessions = MutableStateFlow<List<SessionUi>>(emptyList())
    val sessionId = MutableStateFlow("")
    val messages = MutableStateFlow<List<ChatMessageUi>>(emptyList())
    val running = MutableStateFlow(false)

    /**
     * Bumped every time a run finishes in the OPEN chat (2026-12-19 stuck-chat fix). The
     * chat screen keys its /messages reload on this in ADDITION to [running]: a run whose
     * `run.started` was missed never flipped running true→false, so the flip was the only
     * reload trigger and the transcript kept its pending rows until the chat was reopened.
     * A wall-clock stamp (not a counter) keeps the value meaningful across process lives.
     */
    val runFinishedTick = MutableStateFlow(0L)

    /**
     * How the last run in a chat ended (WORK-09): the transcript renders a done/failure/
     * stopped row from it and the mascot reads its mood. Only for the open session; cleared
     * when a new send or run starts, and when the owner switches chats.
     */
    val outcome = MutableStateFlow<RunOutcome?>(null)

    /** F-47: the per-session drafts, loaded once (legacy single draft migrates to ""). */
    private val draftsMap: HashMap<String, String> = HashMap<String, String>().also { map ->
        val legacy = uiPrefs?.getString(KEY_DRAFT, null)
        val stored = uiPrefs?.getString(KEY_DRAFTS, null)
        if (stored != null) {
            runCatching {
                val json = JSONObject(stored)
                json.keys().forEach { key -> map[key] = json.optText(key) }
            }
        } else if (!legacy.isNullOrEmpty()) {
            map[""] = legacy
        }
    }

    /**
     * Composer text of the OPEN chat, persisted per session (F-47 — one global draft used
     * to leak chat A's typing into chat B and vanish on New chat). The whole map lives as
     * JSON in plain prefs; [draft] is the open session's slice.
     */
    val draft = MutableStateFlow(draftsMap[sessionId.value].orEmpty())

    /** Attachments picked but not yet sent (F-24: per-chip state, size, thumbnail). */
    val attachments = MutableStateFlow<List<AttachmentUi>>(emptyList())

    /** Model inventory (R1-04) and the owner's last explicit pick (incl. effort), persisted. */
    val models = MutableStateFlow<List<ModelOption>>(emptyList())
    val modelRef = MutableStateFlow(uiPrefs?.getString(KEY_MODEL, "").orEmpty())

    /** Chat-scoped permission: every chat opens Full Access; the choice sticks until changed. */
    val elevated = MutableStateFlow(true)

    /**
     * Buddy's own update lines (CHAT-13): SSE `notify` events appended to the current
     * transcript. Memory-only — [loadMessages] and chat switches clear them.
     */
    val notices = MutableStateFlow<List<ChatNotice>>(emptyList())

    /**
     * The laptop's autonomy pause (HOST-01), stored so the pause banner (plan §4.4)
     * has a single source of truth once R3 wires the UI; nothing reads it yet.
     */
    val autonomyPaused = MutableStateFlow(false)

    /** Send pipeline (R0-05): optimistic bubble + retry, driven by [SendStateMachine]. */
    private val _sendState = MutableStateFlow<SendState>(SendState.Idle)
    val sendState: StateFlow<SendState> = _sendState

    private val _thinking = MutableStateFlow<ToolActivity?>(null)
    val thinking: StateFlow<ToolActivity?> = _thinking

    /** Sees every session change; the app graph uses it to remember the last open chat. */
    var onSessionChanged: ((String) -> Unit)? = null

    /**
     * NTF-06: fired ONCE per install, the first time a run finishes with status
     * `completed` — the "first value delivered" moment the notification-permission
     * prompt waits for. The app graph sets the persisted flag and raises the prompt
     * gate there; kept as a callback so this store stays free of Android classes and
     * the timing stays JVM-testable.
     */
    var onFirstSuccessfulReply: (() -> Unit)? = null

    private val runsBySession = HashMap<String, RunInfo>()
    private val buffers = HashMap<String, StringBuilder>()

    /**
     * F-21: decisions answered while the current run works — the run summary row's
     * "· 1 ask". Counted per active run: [onApprovalDecided] bumps it, [onRunStarted]
     * resets it, [onRunFinished] carries it into the outcome (with the step count).
     */
    private var runAsks = 0

    /** Last publish time per message id — drives the delta throttle (CHAT-06, [shouldEmit]). */
    private val lastEmitAt = HashMap<String, Long>()

    /**
     * Publish threshold for [onDelta]; a var so JVM tests can pin the throttle without
     * wall-clock sleeps (production stays at [DELTA_EMIT_THRESHOLD_MS]).
     */
    internal var deltaEmitThresholdMs: Long = DELTA_EMIT_THRESHOLD_MS

    /**
     * Tool calls of this chat's most recent run (R1-09 chip line), accumulated from SSE
     * `run.event` payloads. Tool events carry no session id, so this mirrors the existing
     * [thinking] exposure: single-owner device, one run at a time. The list survives the
     * run's end (the "· n steps ✓" line stays under the reply group) and is cleared when
     * the next run starts or the owner switches chats.
     */
    val toolCalls = MutableStateFlow<List<ToolCallUi>>(emptyList())

    /**
     * CU-04 (D-CU-9): per-runId thinking buffers fed by SSE `run.event` `reasoning.delta`
     * payloads, each a 64 000-character tail ([appendThinkingTail]). Kept after the run
     * finishes (the finished chip needs it); cleared when a new run starts in this chat,
     * on chat switch, and on transcript reloads like the delta buffers — memory-only
     * (the host's own run_events is the durable copy; the sheet recovers from there).
     */
    private val _thinkingBuffers = MutableStateFlow<Map<String, String>>(emptyMap())
    val thinkingBuffers: StateFlow<Map<String, String>> = _thinkingBuffers

    /** The runId currently receiving reasoning deltas; null when none is streaming. */
    val thinkingLive = MutableStateFlow<String?>(null)

    /**
     * CU-04 (D-CU-12): runIds whose lazy `GET /runs/:id` probe RESOLVED (found reasoning,
     * found none, or failed) — a bounded in-memory LRU (≤ 32, [THINKING_PROBED_MAX]), never
     * persisted. Guards the chip's on/off rule and stops dead runIds from retrying forever.
     */
    private val _thinkingProbed = MutableStateFlow<Set<String>>(emptySet())
    val thinkingProbed: StateFlow<Set<String>> = _thinkingProbed
    private val probedOrder = LinkedHashMap<String, Boolean>()

    fun thinkingFor(runId: String): String = _thinkingBuffers.value[runId].orEmpty()

    fun isThinkingProbed(runId: String): Boolean = runId in _thinkingProbed.value

    /**
     * Record a probe's outcome: a parseable run record with reasoning fills the buffer
     * (so the chip/sheet stop re-fetching); a null body (fetch failed) or reasoning-free
     * run still marks the runId probed. Pure parse lives in [parseThinkingHistory].
     */
    fun onThinkingProbed(runId: String, body: String?) {
        if (runId.isBlank()) return
        if (body != null) {
            val text = parseThinkingHistory(body)
            if (!text.isNullOrEmpty()) {
                _thinkingBuffers.value = _thinkingBuffers.value + (runId to text)
            }
        }
        probedOrder[runId] = true
        while (probedOrder.size > THINKING_PROBED_MAX) {
            val eldest = probedOrder.keys.firstOrNull() ?: break
            probedOrder.remove(eldest)
        }
        _thinkingProbed.value = probedOrder.keys.toSet()
    }

    /** CU-04: clear the buffers + live flag (new run in this chat / chat switch / reload). */
    private fun clearThinking() {
        _thinkingBuffers.value = emptyMap()
        thinkingLive.value = null
    }

    /** Chat switch also forgets which runs were probed — the next visit probes afresh. */
    private fun clearThinkingProbes() {
        probedOrder.clear()
        _thinkingProbed.value = emptySet()
    }

    // ---- CU-10: the per-run classification cache (docs/ANSWER_CLASSIFIER_PLAN.md §5.1) ----

    /**
     * Per-runId classification states keyed by RUN id (§5.1) — absent key = never
     * requested. Ready labels are retained in memory for the process lifetime (no
     * persistence: the HOST cache makes a re-fetch cheap after a restart). Nothing here
     * touches RunStore, the thinking buffers, the send pipeline or notices; the
     * transcript just reads the map as an input.
     */
    val classifications = MutableStateFlow<Map<String, ClassificationState>>(emptyMap())

    fun classificationFor(runId: String): ClassificationState? = classifications.value[runId]

    /**
     * Monotonic attempt epoch — the retry clock of §5.1/D-AC-8 ("at most once per chat
     * open and once per reconnect", plus once per run finish). Each pinned retry trigger
     * bumps it: a run finishing in THIS chat ([onRunFinished]) and a chat being opened
     * ([selectSession] landing on it). An Unavailable recorded at epoch E is retryable
     * only while the current epoch is past E — one attempt per trigger, no polling, no
     * timers, no SSE subscription.
     */
    private var classificationEpoch = 0

    /** runId → the epoch the last failed attempt was made at (cleared on success). */
    private val classificationAttempts = HashMap<String, Int>()

    /** Claimed fetches — the in-flight dedupe between claim/release pairs. */
    private val classificationInFlight = HashSet<String>()

    /**
     * True exactly when a fetch is DUE for [runId], claims it against concurrent fetchers
     * and marks it Loading (§5.1). Due = state absent; or Unavailable whose failed
     * attempt predates the current epoch. Loading and Ready never re-fetch. Blank runIds
     * (ungrouped live tails) never claim — nothing attributable to fetch.
     */
    fun claimClassification(runId: String): Boolean {
        if (runId.isBlank() || runId in classificationInFlight) return false
        val due = when (val state = classifications.value[runId]) {
            null -> true
            is ClassificationState.Ready, is ClassificationState.Loading -> false
            is ClassificationState.Unavailable ->
                (classificationAttempts[runId] ?: -1) < classificationEpoch
        }
        if (!due) return false
        classificationInFlight.add(runId)
        classifications.value = classifications.value + (runId to ClassificationState.Loading)
        return true
    }

    /**
     * The claim round-trip is over — called in the fetcher's `finally` (§5.1). A fetch
     * that always publishes leaves a Ready/Unavailable behind; an interrupted one (the
     * chat disposed mid-flight, coroutine cancelled before the publish) leaves Loading,
     * which would never re-fetch — that drops back to absent so the next trigger retries.
     */
    fun releaseClassification(runId: String) {
        classificationInFlight.remove(runId)
        if (classifications.value[runId] is ClassificationState.Loading) {
            classifications.value = classifications.value - runId
        }
    }

    /**
     * Publish one fetch attempt's parse result ([parseClassification]). Unavailable pins
     * its epoch (no retry until the next trigger); Ready clears the pin. Any non-ready
     * answer keeps everything visible (D-AC-1) — the state only feeds the transcript fold.
     */
    fun onClassification(runId: String, body: String?) {
        if (runId.isBlank()) return
        val state = parseClassification(body)
        if (state is ClassificationState.Unavailable) {
            classificationAttempts[runId] = classificationEpoch
        } else {
            classificationAttempts.remove(runId)
        }
        classifications.value = classifications.value + (runId to state)
    }

    /**
     * SSE reconnect (retry trigger 3, §5.1): Unavailable entries reset to absent — one
     * retry per reconnect. Ready/Loading are untouched (Ready is cached host-side forever;
     * a Loading fetch is still in flight). ChatScreen drives this off `conn.live`.
     */
    fun onReconnected() {
        val reset = classifications.value.filterValues { it is ClassificationState.Unavailable }.keys
        if (reset.isNotEmpty()) classifications.value = classifications.value - reset
        classificationAttempts.clear()
    }

    fun selectSession(id: String) {
        // A different chat must not inherit the old chat's outcome row/mood. `loadMessages`
        // calls this on every refetch of the SAME session, so only a real switch clears.
        if (sessionId.value.isNotEmpty() && sessionId.value != id) {
            outcome.value = null
            toolCalls.value = emptyList()
            notices.value = emptyList()
            // CU-04: thinking buffers and the probe memory are this chat's context — a
            // different chat starts clean; reopening the old one probes afresh (D-CU-12).
            clearThinking()
            clearThinkingProbes()
        }
        if (id.isNotEmpty() && sessionId.value != id) {
            // CU-10 retry trigger (2): landing on a chat opens one classification attempt
            // epoch (a fresh process's first open included).
            classificationEpoch += 1
        }
        sessionId.value = id
        // F-47: the composer swaps to THIS chat's own draft (or empties).
        draft.value = draftsMap[id].orEmpty()
        onSessionChanged?.invoke(id)
        recomputeRunning()
    }

    fun setDraft(value: String) {
        draft.value = value
        setDraftFor(sessionId.value, value)
    }

    /** F-47: write one chat's slice of the drafts map (apply() is async/cheap). */
    private fun setDraftFor(session: String, value: String) {
        if (draftsMap[session] == value) return
        if (value.isEmpty()) draftsMap.remove(session) else draftsMap[session] = value
        uiPrefs?.edit()?.putString(KEY_DRAFTS, JSONObject(draftsMap as Map<String, String>).toString())?.apply()
    }

    fun onSendRequested(text: String) {
        // A new send retires the previous run's outcome row — CONCERNED lasts "until the
        // next message" (plan §5.4), and the done/failure row belongs to the last turn only.
        outcome.value = null
        _sendState.value = _sendState.value.send(text)
    }

    fun onPosted(queued: Boolean) {
        _sendState.value = _sendState.value.posted(queued)
    }

    fun onSendFailed(reason: String) {
        _sendState.value = _sendState.value.failed(reason)
    }

    fun retrySend(): String? {
        val state = _sendState.value.retry()
        _sendState.value = state
        return (state as? SendState.InFlight)?.text
    }

    /**
     * Reconnect resolution (WORK-08) for a send whose POST response was lost: the fresh
     * /messages copy decides — the user row present means delivered-then-confirmed, absent
     * means failed with a manual retry. Never resends by itself.
     */
    fun settleSendAfterReconnect() {
        val state = _sendState.value
        if (state !is SendState.InFlight) return
        val found = sessionId.value.isNotEmpty() &&
            messages.value.any { it.role == "user" && it.content == state.text }
        _sendState.value = if (found) state.posted(queued = false).confirmed(true)
        else state.failed("connection lost — tap to retry")
        if (found) attachments.value = emptyList()
    }

    /**
     * Replace the transcript from the laptop. This is also where a pending send is
     * confirmed: a user row with identical content proves the server holds it (the dedupe
     * that keeps a retry or a reconnect from producing duplicates).
     */
    fun loadMessages(session: String, body: String) {
        selectSession(session)
        buffers.clear()
        lastEmitAt.clear()
        notices.value = emptyList() // the laptop owns the transcript; Buddy lines are memory-only
        // CU-04: the reload is the laptop's word on the transcript — streamed thinking goes
        // with the deltas. The probe memory stays, so finished groups don't re-fetch; the
        // host's run_events recovers the text lazily when a chip/sheet asks (D-CU-12).
        clearThinking()
        // F-32: the reload is the laptop's word that the run's calls are settled — a chip
        // left open by a missed `tool.result` must not keep spinning under the reply group.
        closeAllOpenToolCalls()
        val array = JSONArray(body)
        val rows = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ChatMessageUi(
                id = row.optText("id"),
                role = row.optText("role"),
                content = row.optText("content"),
                pending = row.optBoolean("pending"),
                queued = row.optBoolean("queued"),
                placeholder = row.optBoolean("placeholder"),
                // The transcript groups by these (audit CHAT-01/CHAT-04): the host already
                // returns them on every /messages row.
                runId = row.optText("runId"),
                createdAtMs = parseIsoMs(row.optText("createdAt")),
            )
        }
        messages.value = rows
        val pending = _sendState.value
        val text = (pending as? SendState.Delivered)?.text
            ?: (pending as? SendState.Queued)?.text
        val confirmed = text != null && rows.any { it.role == "user" && it.content == text }
        _sendState.value = pending.confirmed(confirmed)
        if (confirmed) attachments.value = emptyList() // the laptop holds them now
    }

    // ---- F-24: the attachment chips' state machine ----

    /** The owner picked a file: the chip appears UPLOADING immediately. */
    fun addUploadingAttachment(name: String, sizeBytes: Long, localUri: String): String {
        val key = "att-${System.nanoTime()}"
        attachments.value = attachments.value + AttachmentUi(
            key = key,
            name = name,
            sizeBytes = sizeBytes,
            state = AttachmentState.UPLOADING,
            localUri = localUri,
        )
        return key
    }

    fun markAttachmentReady(key: String, uploadId: String) {
        attachments.value = attachments.value.map {
            if (it.key == key) it.copy(state = AttachmentState.READY, uploadId = uploadId) else it
        }
    }

    fun markAttachmentFailed(key: String) {
        attachments.value = attachments.value.map {
            if (it.key == key) it.copy(state = AttachmentState.FAILED) else it
        }
    }

    fun removeAttachment(key: String) {
        attachments.value = attachments.value.filterNot { it.key == key }
    }

    fun loadSessions(body: String) {
        val array = JSONArray(body)
        sessions.value = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            SessionUi(
                id = row.optText("id"),
                title = row.optText("title"),
                lastActiveAt = row.optText("last_active_at"),
                botId = row.optText("bot_id"),
            )
        }
    }

    /** Remember the last explicitly picked model ref (base + effort) across restarts. */
    fun selectModel(ref: String) {
        val next = ref.trim()
        if (next.isEmpty() || next == modelRef.value) return
        modelRef.value = next
        uiPrefs?.edit()?.putString(KEY_MODEL, next)?.apply()
    }

    /**
     * Adopt a fresh /models catalog and keep the picker concrete. A resolved fallback is
     * shown/sent but not written as "last explicit" — only a user pick enters prefs.
     */
    fun applyModelCatalog(catalog: ModelCatalog) {
        models.value = catalog.models
        val resolved = resolveInitialModelRef(catalog, modelRef.value)
        if (resolved.isNotEmpty() && resolved != modelRef.value) modelRef.value = resolved
    }

    /** Permission chip: Full Access on every opened chat; the user's change sticks until changed. */
    fun setElevated(on: Boolean) {
        elevated.value = on
    }

    fun resetPermissionForChat() {
        elevated.value = true
    }

    fun newChat() {
        // F-47: New chat clears only ITS OWN (the empty session's) draft — chat A's
        // typing stays in chat A and comes back when the owner reopens it.
        setDraftFor("", "")
        selectSession("")
        messages.value = emptyList()
        buffers.clear()
        lastEmitAt.clear()
        notices.value = emptyList()
        // CU-04: nothing carries into the fresh chat (selectSession cleared on a real
        // switch; this covers the empty-session edge) — including the probe memory.
        clearThinking()
        clearThinkingProbes()
        draft.value = ""
        elevated.value = true
    }

    /** Live tool activity for the "Buddy is working" line (mirrors the desktop activity peek). */
    fun onToolEvent(payload: JSONObject) {
        when (payload.optText("type")) {
            "tool.use" -> {
                val name = payload.optJSONObject("input")?.let { it.optText("name") }
                    ?: payload.optText("name")
                _thinking.value = ToolActivity(name.ifBlank { "tool" }, System.currentTimeMillis())
                // R1-09: record the call for the chip line under the reply group. Results are
                // paired back by toolCallId; a blank id falls back to a unique synthetic one
                // so two unnamed calls can never collapse into one record.
                val id = payload.optText("toolCallId").ifBlank { "call-${System.nanoTime()}" }
                toolCalls.value = toolCalls.value + ToolCallUi(
                    toolCallId = id,
                    name = name.ifBlank { "tool" },
                    startedAtMs = System.currentTimeMillis(),
                )
            }
            "tool.result" -> {
                _thinking.value = null
                closeToolCall(payload.optText("toolCallId"), payload.optBoolean("ok", true))
            }
            "reasoning.delta" -> {
                // CU-04 (D-CU-9): the model's reasoning stream gets its own per-run surface
                // (live bubble + finished chip + sheet) — the only buffer now that the run
                // card's peek is gone. Every run.event payload carries the runId (the
                // host's emit wrapper stamps it); blank text is ignored, mirroring
                // RunStore. Unknown types still fall through silently (HOST-01 doctrine —
                // no else branch).
                val runId = payload.optText("runId")
                val text = payload.optText("text")
                if (runId.isNotEmpty() && text.isNotEmpty()) {
                    _thinkingBuffers.value = _thinkingBuffers.value +
                        (runId to appendThinkingTail(_thinkingBuffers.value[runId].orEmpty(), text))
                    thinkingLive.value = runId
                }
            }
            "error" -> {
                // CHAT-12: a run-fatal CLI error must not look like silence — mark the
                // outcome failed so the transcript renders the failure row. The host also
                // broadcasts run.finished failed shortly after; setting it here only makes
                // the row appear one event earlier.
                _thinking.value = null
                val session = sessionId.value
                if (session.isNotEmpty()) {
                    outcome.value = RunOutcome(
                        sessionId = session,
                        status = OutcomeStatus.FAILED,
                        finishedAtMs = System.currentTimeMillis(),
                        error = payload.optText("message"),
                    )
                }
            }
        }
    }

    /** Pair a `tool.result` to its open call by toolCallId (timestamp source for the chips). */
    private fun closeToolCall(toolCallId: String, ok: Boolean) {
        val now = System.currentTimeMillis()
        var closed = false
        toolCalls.value = toolCalls.value.map { call ->
            when {
                // Result without an id (never seen from this host): fall back to the oldest
                // open call so no chip spins forever.
                !closed && call.isOpen && (call.toolCallId == toolCallId || toolCallId.isEmpty()) -> {
                    closed = true
                    call.copy(endedAtMs = now, ok = ok)
                }
                else -> call
            }
        }
    }

    /**
     * F-32: close every open call with a neutral timestamp — used when a run ends and when
     * a transcript reload lands. A chip that keeps ⟳ after its run is over is a lie; the
     * laptop's own reload is the proof the run's calls are done.
     */
    private fun closeAllOpenToolCalls() {
        val now = System.currentTimeMillis()
        toolCalls.value = toolCalls.value.map { call ->
            if (call.isOpen) call.copy(endedAtMs = now) else call
        }
    }

    fun onRunStarted(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { sessionId.value }
        if (session.isNotEmpty()) {
            runsBySession[session] = RunInfo(payload.optText("runId"), System.currentTimeMillis())
        }
        if (session.isEmpty() || session == sessionId.value) {
            // A fresh run in this chat retires the previous outcome row (and its mood) and
            // resets the chip line — the new run's calls replace the old run's. CU-04: the
            // previous run's thinking buffer retires with it (the finished chip lives until
            // the next run, mirroring the chip line).
            outcome.value = null
            toolCalls.value = emptyList()
            runAsks = 0
            clearThinking()
        }
        if (sessionId.value.isEmpty() && session.isNotEmpty()) selectSession(session)
        recomputeRunning()
    }

    fun onDelta(payload: JSONObject) {
        val messageId = payload.optText("messageId")
        val session = payload.optText("sessionId")
        val text = payload.optText("text")
        if (messageId.isEmpty() || text.isEmpty()) return
        if (sessionId.value.isEmpty()) selectSession(session)
        if (sessionId.value != session) return
        // Buffer immediately (no text is ever dropped); publishing is throttled (CHAT-06) so
        // the transcript recomposes ~20×/s at most instead of per token, and each publish is
        // one index-replacing list copy (ENG-03) instead of unbounded per-token churn.
        buffers.getOrPut(messageId) { StringBuilder() }.append(text)
        val now = System.currentTimeMillis()
        if (!shouldEmit(lastEmitAt[messageId] ?: 0L, now, deltaEmitThresholdMs)) return
        lastEmitAt[messageId] = now
        messages.value = applyBuffers(messages.value, onlyFor = messageId)
    }

    /**
     * Push buffered delta text into the transcript list, replacing only the touched rows.
     * Shared by the throttled publish and the final flush; [onlyFor] limits it to one
     * message (publish) or flushes everything (run end).
     */
    private fun applyBuffers(current: List<ChatMessageUi>, onlyFor: String?): List<ChatMessageUi> {
        val updated = current.toMutableList()
        for ((id, buffer) in buffers) {
            if (onlyFor != null && id != onlyFor) continue
            val rendered = buffer.toString()
            val index = updated.indexOfFirst { it.id == id }
            if (index >= 0) {
                // Real streamed text replaces the sentinel — the placeholder flag must go
                // with it or the blinking cursor would be suppressed on the live tail.
                updated[index] = updated[index].copy(content = rendered, pending = true, placeholder = false)
            } else {
                // Delta payloads carry no timestamp or runId — the next /messages refetch fills
                // both in; blank runId keeps the streaming tail in the group it belongs to.
                updated.add(ChatMessageUi(id, role = "assistant", content = rendered, pending = true, createdAtMs = System.currentTimeMillis()))
            }
        }
        return updated
    }

    /**
     * F-21: an `approval.decided` event while this chat's run is active — the owner was
     * ASKED and answered once. Only decisions with a matching run count (unattributed
     * decisions — desktop-origin, blank run id — count too while a run is live here,
     * because the compact card the owner just answered belongs to it).
     */
    fun onApprovalDecided(payload: JSONObject) {
        if (runsBySession.isEmpty()) return
        val decisionRun = payload.optText("run_id").ifBlank { payload.optText("runId") }
        val activeRunId = runsBySession[sessionId.value]?.runId.orEmpty()
        if (decisionRun.isNotBlank() && activeRunId.isNotBlank() && decisionRun != activeRunId) return
        runAsks += 1
    }

    fun onRunFinished(payload: JSONObject) {
        val session = payload.optText("sessionId")
        // NTF-06: the first completed run is the moment notifications have proven their
        // worth. Fires on every completed run — the app graph makes it once-per-install
        // by checking the persisted flag before acting.
        if (payload.optText("status") == "completed") onFirstSuccessfulReply?.invoke()
        // Capture the run's true start before removing it — the outcome row's duration is
        // started→finished, not the message-timestamp spread (sprint-6 ISSUE-1).
        val startedAtMs = runsBySession[session.ifEmpty { sessionId.value }]?.startedAt ?: 0L
        if (session.isNotEmpty()) runsBySession.remove(session) else runsBySession.clear()
        if (session.isEmpty() || session == sessionId.value) {
            // Transcript-reload trigger (2026-12-19 stuck-chat fix): the screen reloads
            // /messages on this tick, not only on a `running` true→false flip. When
            // run.started was missed (SSE gap, process opened mid-run) `running` never
            // went true, so a flip-keyed effect never fired and the transcript sat with
            // pending rows ("running without end") until the chat was reopened.
            runFinishedTick.value = System.currentTimeMillis()
            // WORK-09: remember how this chat's run ended — the transcript shows a done/
            // failure/stopped row and the mascot reads its mood from it. `finishedAtMs` is
            // the receipt time; the payload itself carries no timestamp. F-21: the run's
            // step and ask counts ride along — the summary row says "· 9 steps · 1 ask".
            // CU-10: the finished run's id rides along too — the classification retry
            // trigger (1) targets the just-closed group's labels (§5.1).
            outcome.value = RunOutcome(
                sessionId = session.ifEmpty { sessionId.value },
                status = when (payload.optText("status")) {
                    "completed" -> OutcomeStatus.COMPLETED
                    "failed" -> OutcomeStatus.FAILED
                    else -> OutcomeStatus.STOPPED // cancelled / stopped / interrupted / unknown
                },
                finishedAtMs = System.currentTimeMillis(),
                error = payload.optText("error"),
                startedAtMs = startedAtMs,
                steps = toolCalls.value.size,
                asks = runAsks,
                runId = payload.optText("runId"),
            )
            runAsks = 0
            // CU-10 retry trigger (1): a run finished in this chat — one fresh
            // classification attempt epoch for anything still Unavailable (§5.1).
            classificationEpoch += 1
            // The laptop owns the truth (final text, splits, errors) — refetch on next poll.
            // Another session finishing must not touch this chat's buffers or working row.
            // The final flush publishes whatever the throttle still held (regardless of the
            // timer), so the last tokens are on screen even before the refetch lands.
            messages.value = applyBuffers(messages.value, onlyFor = null)
            buffers.clear()
            lastEmitAt.clear()
            _thinking.value = null
            // F-32: the run is over — any call the host never answered closes now, so the
            // chip line shows ✓ instead of spinning forever under the finished reply group.
            closeAllOpenToolCalls()
        }
        recomputeRunning()
    }

    /** Optimistic local stop; the run.finished event (or a new run) confirms or corrects it. */
    fun stopLocalRun() {
        runsBySession.remove(sessionId.value)
        _thinking.value = null
        // Close any still-open calls so the chip line never keeps spinning after a stop.
        val now = System.currentTimeMillis()
        toolCalls.value = toolCalls.value.map { call ->
            if (call.isOpen) call.copy(endedAtMs = now) else call
        }
        recomputeRunning()
    }

    /**
     * SSE `message.queued` (CHAT-11): the host parked the owner's message behind an
     * active run — flag the transcript row so its queued badge can appear before any
     * refetch. The payload carries the row id; a text match (same dedupe rule as the
     * send-confirm) covers hosts that only send the content. The flag self-corrects on
     * the next /messages refetch: the host clears `queued` when it delivers the park.
     */
    fun onQueuedMessage(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { sessionId.value }
        if (sessionId.value.isNotEmpty() && session != sessionId.value) return
        val messageId = payload.optText("messageId")
        val text = payload.optText("text")
        messages.value = messages.value.map { row ->
            val match = (messageId.isNotEmpty() && row.id == messageId) ||
                (text.isNotEmpty() && row.role == "user" && row.content == text)
            if (match && !row.queued) row.copy(queued = true) else row
        }
    }

    /**
     * SSE `notify` (CHAT-13): Buddy's own update ("Order started…") becomes a muted
     * line appended to the current transcript. Memory-only — cleared on reload or chat
     * switch. A blank message (e.g. a bare /internal/notify ping) adds nothing.
     */
    fun onNotify(payload: JSONObject) {
        val text = payload.optText("message").trim()
        if (text.isEmpty()) return
        notices.value = notices.value + ChatNotice(
            id = "notice-${System.nanoTime()}",
            text = text,
            atMs = System.currentTimeMillis(),
        )
    }

    /** SSE `autonomy.changed` (HOST-01): remember the laptop-wide pause for the banner. */
    fun onAutonomyChanged(payload: JSONObject) {
        autonomyPaused.value = payload.optBoolean("paused")
    }

    /** running is derived: only the open session's run toggles this chat's Stop button. */
    private fun recomputeRunning() {
        running.value = sessionId.value.isNotEmpty() && runsBySession.containsKey(sessionId.value)
    }

    private companion object {
        const val KEY_DRAFT = "composer_draft"
        const val KEY_DRAFTS = "composer_drafts_by_session"
        const val KEY_MODEL = "last_explicit_model"

        /** CU-04: probed-runIds LRU bound (docs/CHAT_UX_PLAN.md §5.3). */
        const val THINKING_PROBED_MAX = 32
    }
}
