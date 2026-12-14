package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/**
 * Process-wide in-memory store for the Bot Buddy multi-bot inventory, setup wizard,
 * settings, mascot generation, and per-bot workspace files (docs/MULTI_BOT_PLAN.md §7).
 *
 * Pure Kotlin (no Android classes) so the state reducer and parsers stay JVM-testable.
 * Every network method executes synchronously and must be called from `Dispatchers.IO`.
 */
class BotsStore {

    private val _bots = MutableStateFlow<List<BotSummaryUi>>(emptyList())
    val bots: StateFlow<List<BotSummaryUi>> = _bots

    /** Reactive mirror of ConnectionStore.activeBotId so every Compose screen updates immediately on switch. */
    private val _activeBotId = MutableStateFlow("")
    val activeBotId: StateFlow<String> = _activeBotId

    /** Invoked whenever activeBotId changes so AppGraph can persist it to ConnectionStore. */
    var onActiveBotChanged: ((String) -> Unit)? = null

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded

    /** Single-flight coalescing guard preventing overlapping concurrent `GET /bots` requests. */
    private val refreshLock = Any()
    private var inFlightRefresh: CompletableFuture<List<BotSummaryUi>>? = null

    fun setActiveBotId(botId: String) {
        if (_activeBotId.value != botId) {
            _activeBotId.value = botId
            onActiveBotChanged?.invoke(botId)
        }
    }

    /** Replace the in-memory list from a raw `GET /bots` JSON body. */
    fun load(body: String) {
        val parsed = filterAndSortBots(parseBotSummaries(body))
        _bots.value = parsed
        val ids = parsed.map { it.id }
        val resolved = resolveActiveBotId(ids, _activeBotId.value)
        if (resolved != _activeBotId.value) {
            _activeBotId.value = resolved
            onActiveBotChanged?.invoke(resolved)
        }
        _loaded.value = true
        _loadError.value = null
    }

    fun onLoadFailed(message: String) {
        _loadError.value = message
    }

    fun onBotDeleted(botId: String) {
        if (botId.isBlank()) return
        val remaining = _bots.value.filterNot { it.id == botId }
        _bots.value = remaining
        if (_activeBotId.value == botId) {
            val next = resolveActiveBotId(remaining.map { it.id }, "")
            _activeBotId.value = next
            onActiveBotChanged?.invoke(next)
        }
    }

    fun botById(id: String): BotSummaryUi? =
        if (id.isBlank()) null else _bots.value.firstOrNull { it.id == id }

    fun primaryBot(): BotSummaryUi? =
        _bots.value.firstOrNull { it.isPrimary } ?: _bots.value.firstOrNull()

    /** Fetch `GET /bots` and update the store (coalesces overlapping concurrent calls). Call from Dispatchers.IO. */
    fun refresh(api: ApiClient): List<BotSummaryUi> = refreshWith { api.request("/bots") }

    /** Single-flight refresh helper exposed internally for JVM unit-test verification. */
    internal fun refreshWith(fetch: () -> String): List<BotSummaryUi> {
        var owner = false
        val future: CompletableFuture<List<BotSummaryUi>> = synchronized(refreshLock) {
            val existing = inFlightRefresh
            if (existing != null) {
                existing
            } else {
                owner = true
                CompletableFuture<List<BotSummaryUi>>().also { inFlightRefresh = it }
            }
        }
        if (!owner) {
            return try {
                future.get()
            } catch (error: ExecutionException) {
                throw (error.cause ?: error)
            }
        }
        _loading.value = true
        return try {
            val body = fetch()
            load(body)
            val result = _bots.value
            future.complete(result)
            result
        } catch (error: Throwable) {
            onLoadFailed(error.message ?: "couldn't reach the laptop")
            future.completeExceptionally(error)
            throw error
        } finally {
            synchronized(refreshLock) {
                if (inFlightRefresh === future) inFlightRefresh = null
            }
            _loading.value = false
        }
    }

    /** Fetch `GET /bots/:id` (summary + live disk-backed markdown + disabledTools). */
    fun getDetail(api: ApiClient, botId: String): BotDetailUi? =
        parseBotDetail(api.request("/bots/$botId"))

    /** Wizard Step 2: `POST /bots/wizard/questions`. */
    fun wizardQuestions(
        api: ApiClient,
        pitch: String,
        name: String? = null,
        model: String? = null,
    ): List<String> {
        val body = JSONObject().put("pitch", pitch.trim())
        if (!name.isNullOrBlank()) body.put("name", name.trim())
        if (!model.isNullOrBlank()) body.put("model", model.trim())
        return parseWizardQuestions(api.requestLong("/bots/wizard/questions", "POST", body))
    }

    /** Wizard Step 3: `POST /bots/wizard/draft`. */
    fun wizardDraft(
        api: ApiClient,
        pitch: String,
        name: String? = null,
        model: String? = null,
        answers: List<Pair<String, String>> = emptyList(),
    ): BotWizardProposalUi {
        val body = JSONObject().put("pitch", pitch.trim())
        if (!name.isNullOrBlank()) body.put("name", name.trim())
        if (!model.isNullOrBlank()) body.put("model", model.trim())
        if (answers.isNotEmpty()) {
            val arr = JSONArray()
            answers.forEach { (q, a) ->
                if (a.isNotBlank()) {
                    arr.put(JSONObject().put("question", q).put("answer", a.trim()))
                }
            }
            if (arr.length() > 0) body.put("answers", arr)
        }
        val raw = api.requestLong("/bots/wizard/draft", "POST", body)
        return parseWizardProposal(raw) ?: throw IllegalStateException("Host returned an empty bot draft")
    }

    /** Wizard Step 4: `POST /bots/wizard/mascot` (PhotoCraft MCP pipeline). */
    fun wizardMascot(
        api: ApiClient,
        name: String,
        tagline: String? = null,
        personalityMd: String = "",
        purposeMd: String = "",
        mascotBrief: String? = null,
        model: String? = null,
        tweak: String? = null,
    ): MascotGenResult {
        val body = JSONObject()
            .put("name", name.trim())
            .put("personalityMd", personalityMd)
            .put("purposeMd", purposeMd)
        if (!tagline.isNullOrBlank()) body.put("tagline", tagline.trim())
        if (!mascotBrief.isNullOrBlank()) body.put("mascotBrief", mascotBrief.trim())
        if (!model.isNullOrBlank()) body.put("model", model.trim())
        if (!tweak.isNullOrBlank()) body.put("tweak", tweak.trim())
        val resp = JSONObject(api.requestLong("/bots/wizard/mascot", "POST", body))
        val ok = resp.optBoolean("ok", false)
        return MascotGenResult(
            ok = ok,
            jobId = resp.optText("jobId"),
            previewUrl = resp.optText("previewUrl"),
            error = resp.optText("error"),
        )
    }

    /** Wizard Step 5: `POST /bots` — creates bot, commits mascot, refreshes list. */
    fun createBot(
        api: ApiClient,
        name: String,
        slug: String? = null,
        tagline: String? = null,
        model: String,
        personalityMd: String,
        purposeMd: String,
        disabledTools: List<String> = emptyList(),
        mascotJobId: String? = null,
    ): BotSummaryUi {
        val body = JSONObject()
            .put("name", name.trim())
            .put("model", model.trim())
            .put("personalityMd", personalityMd)
            .put("purposeMd", purposeMd)
        if (!slug.isNullOrBlank()) body.put("slug", slug.trim())
        if (!tagline.isNullOrBlank()) body.put("tagline", tagline.trim())
        val toolsArr = JSONArray()
        disabledTools.filter { it.isNotBlank() && !isPaymentEntry(it) }.distinct().forEach { toolsArr.put(it) }
        body.put("disabledTools", toolsArr)
        if (!mascotJobId.isNullOrBlank()) body.put("mascotJobId", mascotJobId.trim())
        val createdRaw = api.request("/bots", "POST", body)
        val created = parseBotSummary(JSONObject(createdRaw))
            ?: throw IllegalStateException("Host did not return the created bot")
        runCatching { refresh(api) }
        return created
    }

    /** `PUT /bots/:id` — updates metadata and (for specialists) disk-backed markdown docs. */
    fun updateBot(
        api: ApiClient,
        botId: String,
        name: String? = null,
        tagline: String? = null,
        model: String? = null,
        personalityMd: String? = null,
        purposeMd: String? = null,
    ): BotDetailUi? {
        val body = JSONObject()
        if (name != null) body.put("name", name.trim())
        if (tagline != null) body.put("tagline", tagline.trim())
        if (model != null) body.put("model", model.trim().ifEmpty { JSONObject.NULL })
        if (personalityMd != null) body.put("personalityMd", personalityMd)
        if (purposeMd != null) body.put("purposeMd", purposeMd)
        val updatedRaw = api.request("/bots/$botId", "PUT", body)
        val detail = parseBotDetail(updatedRaw)
        runCatching { refresh(api) }
        return detail
    }

    /** `POST /bots/:id/avatar/generate` — regenerate or tweak a specialist bot's custom mascot. */
    fun regenerateAvatar(
        api: ApiClient,
        botId: String,
        tweak: String? = null,
        model: String? = null,
    ): AvatarRegenResult {
        val body = JSONObject()
        if (!tweak.isNullOrBlank()) body.put("tweak", tweak.trim())
        if (!model.isNullOrBlank()) body.put("model", model.trim())
        val resp = JSONObject(api.requestLong("/bots/$botId/avatar/generate", "POST", body))
        val ok = resp.optBoolean("ok", false)
        if (ok) runCatching { refresh(api) }
        return AvatarRegenResult(
            ok = ok,
            avatarUpdatedAt = resp.optText("avatarUpdatedAt"),
            avatarUrl = resp.optText("avatarUrl"),
            error = resp.optText("error"),
        )
    }

    /** `DELETE /bots/:id` — total deletion (cancels runs, deletes DB + PC folder). */
    fun deleteBot(api: ApiClient, botId: String) {
        api.request("/bots/$botId", "DELETE")
        onBotDeleted(botId)
        runCatching { refresh(api) }
    }

    /** `GET /bots/:id/files` — list files in `files/` and `outputs/`. */
    fun listFiles(api: ApiClient, botId: String): List<BotFileUi> =
        parseBotFiles(api.request("/bots/$botId/files"))

    /** `POST /bots/:id/files` — multipart upload directly into `files/`. */
    fun uploadFile(
        api: ApiClient,
        botId: String,
        fileName: String,
        sizeBytes: Long,
        openStream: () -> InputStream?,
    ): JSONObject = api.uploadBotFileStreaming(botId, fileName, sizeBytes, openStream)

    /** `GET /bots/:id/files/download?folder=...&name=...` — fetch file bytes safely. */
    fun downloadFile(api: ApiClient, botId: String, folder: String, name: String): ByteArray =
        api.downloadBotFileBytes(botId, folder, name)

    /** `DELETE /bots/:id/files?folder=...&name=...` — delete file from `files/` or `outputs/`. */
    fun deleteFile(api: ApiClient, botId: String, folder: String, name: String) {
        val f = URLEncoder.encode(folder, "UTF-8")
        val n = URLEncoder.encode(name, "UTF-8")
        api.request("/bots/$botId/files?folder=$f&name=$n", "DELETE")
    }
}
