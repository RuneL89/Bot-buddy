package com.botbuddy.mobile.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure list logic for the chat's surroundings (sprint 5): the chats drawer's date
 * grouping and search (R1-05, SESS-01) and the model sheet's provider grouping and
 * search (R1-04, COMP-08). No Android classes — the JVM tests pin the buckets exactly.
 */

// ---------- Chats drawer (R1-05) ----------

/** One dated bucket of the chats drawer: Today / Yesterday / This week / Older. */
data class SessionGroup(val label: String, val sessions: List<SessionUi>)

/**
 * Buckets sessions by their last-active day (SESS-01: the old dropdown showed 12 bare
 * titles, no times). "This week" means the last 7 days excluding today and yesterday —
 * a rolling window instead of a calendar week, because chat history reads by recency,
 * and it keeps the buckets deterministic across a Sunday/Monday boundary. Sessions
 * whose stamp is missing or unreadable land in "Older" rather than vanishing.
 * Input order (the host sorts by last_active_at DESC) is preserved inside each bucket.
 */
fun groupSessionsByDate(
    sessions: List<SessionUi>,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<SessionGroup> {
    val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)
    val todaySessions = mutableListOf<SessionUi>()
    val yesterdaySessions = mutableListOf<SessionUi>()
    val weekSessions = mutableListOf<SessionUi>()
    val olderSessions = mutableListOf<SessionUi>()
    for (session in sessions) {
        val ms = parseIsoMs(session.lastActiveAt)
        val bucket = if (ms <= 0L) {
            "older"
        } else {
            val day = LocalDate.ofInstant(Instant.ofEpochMilli(ms), zone)
            val diff = today.toEpochDay() - day.toEpochDay()
            // A future stamp (clock skew between phone and laptop) reads as today.
            when {
                diff <= 0L -> "today"
                diff == 1L -> "yesterday"
                diff < 7L -> "week"
                else -> "older"
            }
        }
        when (bucket) {
            "today" -> todaySessions
            "yesterday" -> yesterdaySessions
            "week" -> weekSessions
            else -> olderSessions
        }.add(session)
    }
    return listOf(
        SessionGroup("Today", todaySessions),
        SessionGroup("Yesterday", yesterdaySessions),
        SessionGroup("This week", weekSessions),
        SessionGroup("Older", olderSessions),
    ).filter { it.sessions.isNotEmpty() }
}

/** Drawer search (SESS-01): blank keeps everything; otherwise title or id contains. */
fun filterSessions(sessions: List<SessionUi>, query: String): List<SessionUi> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return sessions
    return sessions.filter { session ->
        session.title.lowercase().contains(needle) || session.id.lowercase().contains(needle)
    }
}

/**
 * F-45: titles that 2+ sessions share — exactly the rows that are indistinguishable in
 * the drawer and get a first-line subtitle. Blank titles don't count (they already show
 * as "Untitled chat" + their time).
 */
fun duplicateTitles(sessions: List<SessionUi>): Set<String> {
    val seen = HashMap<String, Int>()
    for (session in sessions) {
        val title = session.title.trim()
        if (title.isEmpty()) continue
        seen[title] = (seen[title] ?: 0) + 1
    }
    return seen.filterValues { it > 1 }.keys
}

/**
 * F-45: the chat's first real line — any role, placeholder sentinels skipped — as the
 * drawer's disambiguating subtitle under a duplicated title. "" when nothing reads.
 */
fun firstChatLine(messagesBody: String): String {
    val array = runCatching { JSONArray(messagesBody) }.getOrNull() ?: return ""
    for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        if (row.optBoolean("pending")) continue
        val content = row.optText("content").trim()
        if (content.isEmpty() || content == PLACEHOLDER_TEXT) continue
        return content.lines().firstOrNull { it.isNotBlank() }?.take(60) ?: ""
    }
    return ""
}

/**
 * R3-07 bot switcher: which bot id drives this phone. The stored choice wins while that
 * bot still exists; anything else (fresh pairing, bot removed, first launch) resolves to
 * the laptop's first bot, and an empty laptop list resolves to "" (nothing to drive yet).
 */
fun resolveActiveBotId(botIds: List<String>, stored: String): String =
    if (stored.isNotEmpty() && botIds.contains(stored)) stored else botIds.firstOrNull().orEmpty()

/**
 * Row timestamp for a chat (SESS-01): clock time today, "Yesterday", the weekday
 * within the week, "d MMM" beyond — "" when the stamp is unreadable.
 */
fun sessionRelativeTime(
    iso: String,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val ms = parseIsoMs(iso)
    if (ms <= 0L) return ""
    val day = LocalDate.ofInstant(Instant.ofEpochMilli(ms), zone)
    val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)
    val diff = today.toEpochDay() - day.toEpochDay()
    return when {
        diff <= 0L -> DateTimeFormatter.ofPattern("HH:mm", locale).withZone(zone).format(Instant.ofEpochMilli(ms))
        diff == 1L -> "Yesterday"
        diff < 7L -> day.format(DateTimeFormatter.ofPattern("EEE", locale))
        else -> day.format(DateTimeFormatter.ofPattern("d MMM", locale))
    }
}

// ---------- Model sheet (R1-04) ----------

/**
 * One pickable row of the model sheet. `ref` is always the model base
 * ("providerId/modelId") — effort is model-specific and appended as `$level`.
 */
data class ModelOption(
    val ref: String,
    val providerLabel: String,
    val label: String,
    /** ZCode's effective `optionSpecs.reasoningLevel.values` for this model, in order. */
    val reasoningLevels: List<String> = emptyList(),
)

/** The /models inventory plus the concrete defaults used when no model was picked yet. */
data class ModelCatalog(
    val models: List<ModelOption>,
    val globalDefault: String = "",
    val currentDefault: String = "",
)

const val DEFAULT_EFFORT = "high"
private val EFFORT_ORDER = listOf("disabled", "none", "minimal", "low", "medium", "high", "xhigh", "max", "enabled")
private val EFFORT_LABELS = mapOf(
    "disabled" to "Off",
    "none" to "None",
    "minimal" to "Minimal",
    "low" to "Low",
    "medium" to "Medium",
    "high" to "High",
    "xhigh" to "Extra High",
    "max" to "Max",
    "enabled" to "On",
)

data class SplitModelRef(val baseRef: String, val effort: String?)

fun splitModelRef(ref: String): SplitModelRef {
    val trimmed = ref.trim()
    val dollar = trimmed.indexOf('$')
    return if (dollar < 0) {
        SplitModelRef(trimmed, null)
    } else {
        SplitModelRef(trimmed.substring(0, dollar), trimmed.substring(dollar + 1).ifBlank { null })
    }
}

fun effortLabel(level: String): String {
    val key = level.trim().lowercase()
    return EFFORT_LABELS[key]
        ?: key.split('_', '-', ' ').filter { it.isNotBlank() }.joinToString(" ") { word ->
            word.replaceFirstChar { it.uppercase() }
        }.ifBlank { level }
}

private fun effortRank(level: String): Int {
    val index = EFFORT_ORDER.indexOf(level.trim().lowercase())
    return if (index >= 0) index else EFFORT_ORDER.indexOf(DEFAULT_EFFORT)
}

/** Prefer High when the model offers it; otherwise the closest supported level. */
fun defaultEffort(levels: List<String>): String {
    if (levels.isEmpty()) return ""
    levels.firstOrNull { it.equals(DEFAULT_EFFORT, ignoreCase = true) }?.let { return it }
    val target = effortRank(DEFAULT_EFFORT)
    return levels.minByOrNull { kotlin.math.abs(effortRank(it) - target) } ?: levels.first()
}

/** Normalize a saved/requested effort to one of the model's supported values. */
fun normalizeEffort(level: String?, levels: List<String>): String {
    if (levels.isEmpty()) return ""
    val wanted = level?.trim()?.lowercase().orEmpty()
    return levels.firstOrNull { it.lowercase() == wanted } ?: defaultEffort(levels)
}

fun effortForRef(ref: String, levels: List<String>): String = normalizeEffort(splitModelRef(ref).effort, levels)

fun effortIndex(level: String, levels: List<String>): Int {
    val normalized = normalizeEffort(level, levels)
    return levels.indexOfFirst { it.equals(normalized, ignoreCase = true) }.coerceAtLeast(0)
}

fun effortAt(index: Int, levels: List<String>): String =
    if (levels.isEmpty()) "" else levels[index.coerceIn(0, levels.lastIndex)]

fun withEffort(ref: String, level: String?, levels: List<String>): String {
    val base = splitModelRef(ref).baseRef
    if (base.isEmpty()) return ""
    if (levels.isEmpty()) return base
    return "$base\$${normalizeEffort(level, levels)}"
}

/**
 * The /models inventory as one row per model (enabled providers only, label fallback,
 * vendor prefix dropped), carrying ZCode's effective effort values per model.
 */
fun parseModelCatalog(inventoryJson: String): ModelCatalog {
    val inventory = JSONObject(inventoryJson)
    val providers = inventory.optJSONArray("providers") ?: JSONArray()
    val models = mutableListOf<ModelOption>()
    for (p in 0 until providers.length()) {
        val provider = providers.getJSONObject(p)
        if (!provider.optBoolean("enabled", true)) continue
        val providerId = provider.optText("id")
        val providerLabel = provider.optText("label").ifBlank { providerId }
        val modelArray = provider.optJSONArray("models") ?: JSONArray()
        for (m in 0 until modelArray.length()) {
            val model = modelArray.getJSONObject(m)
            val modelId = model.optText("id")
            // Hosts vary: some rows carry "label", some leave it empty, and vendor-prefixed
            // ids ("vendor/model") duplicate the provider name — show the distinguishing part.
            val label = model.optText("label").ifBlank { modelId }
            val display = if (modelId.contains('/')) modelId.substringAfterLast('/') else label
            val baseRef = splitModelRef("$providerId/$modelId").baseRef
            if (baseRef.isEmpty()) continue
            val levels = model.optJSONArray("reasoningLevels")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    array.optString(index).trim().takeIf { it.isNotEmpty() }
                }.distinct()
            }.orEmpty()
            models.add(
                ModelOption(
                    ref = baseRef,
                    providerLabel = providerLabel,
                    label = "$providerLabel · $display",
                    reasoningLevels = levels,
                ),
            )
        }
    }
    return ModelCatalog(
        models = models,
        globalDefault = inventory.optText("globalDefault"),
        currentDefault = inventory.optText("currentDefault"),
    )
}

/** Back-compat list view; callers that need defaults use [parseModelCatalog]. */
fun parseModelOptions(inventoryJson: String): List<ModelOption> = parseModelCatalog(inventoryJson).models

/**
 * Resolve the concrete ref a picker should show: the last explicit model (with its
 * effort normalized to the model's supported values), else the global default, else
 * ZCode's current default, else the first model. Without catalog metadata the saved ref
 * is preserved verbatim; models with no effort levels never carry a `$level`.
 */
fun resolveInitialModelRef(catalog: ModelCatalog, savedRef: String): String {
    val byBase = catalog.models.associateBy { it.ref }
    fun pick(ref: String): String? {
        val split = splitModelRef(ref)
        if (split.baseRef.isEmpty()) return null
        if (byBase.isNotEmpty()) {
            val option = byBase[split.baseRef] ?: return null
            return withEffort(split.baseRef, split.effort, option.reasoningLevels)
        }
        return ref.trim()
    }
    pick(savedRef)?.let { return it }
    pick(catalog.globalDefault)?.let { return it }
    pick(catalog.currentDefault)?.let { return it }
    catalog.models.firstOrNull()?.let { option ->
        return withEffort(option.ref, null, option.reasoningLevels)
    }
    if (byBase.isNotEmpty()) return ""
    return savedRef.trim().ifEmpty { catalog.globalDefault.trim() }
}

/** Chip label: "Provider · model · Effort" (or model only when it has no effort levels). */
fun modelDisplayLabel(models: List<ModelOption>, ref: String): String {
    val split = splitModelRef(ref)
    if (split.baseRef.isEmpty()) return "Choose model"
    val option = models.firstOrNull { it.ref == split.baseRef }
        ?: return if (split.effort != null) "${split.baseRef} · ${effortLabel(split.effort)}" else split.baseRef
    if (option.reasoningLevels.isEmpty()) return option.label
    return "${option.label} · ${effortLabel(effortForRef(ref, option.reasoningLevels))}"
}

/** Sheet search (COMP-08): case-insensitive contains over ref, label and provider. */
fun filterModelOptions(options: List<ModelOption>, query: String): List<ModelOption> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return options
    return options.filter { option ->
        option.ref.lowercase().contains(needle) ||
            option.label.lowercase().contains(needle) ||
            option.providerLabel.lowercase().contains(needle)
    }
}

/**
 * Provider groups in first-seen order (the host already lists providers meaningfully;
 * alphabetical resorting would scramble that). (providerLabel, rows-in-that-provider).
 */
fun groupModelOptions(options: List<ModelOption>): List<Pair<String, List<ModelOption>>> {
    val order = mutableListOf<String>()
    val byProvider = LinkedHashMap<String, MutableList<ModelOption>>()
    for (option in options) {
        if (!byProvider.containsKey(option.providerLabel)) {
            byProvider[option.providerLabel] = mutableListOf()
            order.add(option.providerLabel)
        }
        byProvider[option.providerLabel]!!.add(option)
    }
    return order.map { provider -> provider to byProvider[provider].orEmpty() }
}
