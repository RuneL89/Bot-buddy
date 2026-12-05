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

/** One pickable row of the model sheet: reasoning levels are separate rows, as before. */
data class ModelOption(
    /** What gets POSTed as `model` — "providerId/modelId" or "providerId/modelId$level". */
    val ref: String,
    /** Provider display name (section header in the sheet). */
    val providerLabel: String,
    /** The flattened label the old dropdown showed, kept for the trigger button text. */
    val label: String,
)

/**
 * The /models inventory flattened exactly like the pre-sheet picker did: enabled
 * providers only, label fallback for unlabeled models, the vendor prefix dropped from
 * openrouter-style ids, and one row per reasoning level. Moved out of the composable so
 * the JVM tests pin it (COMP-08).
 */
fun parseModelOptions(inventoryJson: String): List<ModelOption> {
    val inventory = JSONObject(inventoryJson)
    val providers = inventory.optJSONArray("providers") ?: JSONArray()
    val options = mutableListOf<ModelOption>()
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
            val levels = model.optJSONArray("reasoningLevels")
            if (levels != null && levels.length() > 0) {
                for (l in 0 until levels.length()) {
                    val level = levels.textAt(l)
                    options.add(
                        ModelOption(
                            ref = "$providerId/$modelId\$$level",
                            providerLabel = providerLabel,
                            label = "$providerLabel · $display ($level)",
                        ),
                    )
                }
            } else {
                options.add(
                    ModelOption(
                        ref = "$providerId/$modelId",
                        providerLabel = providerLabel,
                        label = "$providerLabel · $display",
                    ),
                )
            }
        }
    }
    return options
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
