package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Hub ▸ Approval rules' pure logic (docs/APPROVAL_POLICY_PLAN.md §2 D-AP-11, §4, §6):
 * typed models and parsers for `GET /rules` (`[{ id, scope, botId, botName?, effect,
 * match, label, source, createdAt }]`), the add-rule form's validator and body builder,
 * the bot filter, and the display labels. Pure Kotlin over org.json — no Android imports
 * — so the JVM suite pins the contract.
 */

/** One standing approval rule from `GET /rules`. `matchSummary` is built from `match`. */
data class ApprovalRuleUi(
    val id: String,
    /** `global` | `bot` */
    val scope: String,
    val botId: String,
    val botName: String,
    /** `allow` | `ask` */
    val effect: String,
    val matchSummary: String,
    /** The primary match key (e.g. `recipient`, `pathPrefix`, `domain`, `commandPattern`, `tool`), if any. */
    val matchField: String?,
    /** The primary match value paired with [matchField], if any. */
    val matchValue: String?,
    val label: String,
    val source: String,
    val createdAt: String,
    /** Null/blank = standing forever; an ISO stamp otherwise (e.g. task-scoped temporary rules). */
    val expiresAt: String? = null,
)

/** One selectable match type in the add-rule sheet (matchType == match key). */
data class RuleMatchType(val key: String, val label: String, val hint: String)

/** The five match types the phone can create (D-AP-11); keys are the host's match keys. */
val RULE_MATCH_TYPES = listOf(
    RuleMatchType("tool", "Tool", "e.g. gmail_send"),
    RuleMatchType("pathPrefix", "Path prefix", "e.g. C:\\Temp"),
    RuleMatchType("domain", "Domain", "e.g. example.com"),
    RuleMatchType("commandPattern", "Command pattern", "e.g. rm temp\\.txt"),
    RuleMatchType("recipient", "Recipient", "e.g. bob@example.com"),
)

/** Display order + titles for the match keys the host understands (D-AP-10, §4). */
private val MATCH_FIELDS = listOf(
    "tool" to "Tool",
    "server" to "Server",
    "actionClass" to "Class",
    "recipient" to "Recipient",
    "pathPrefix" to "Path prefix",
    "domain" to "Domain",
    "commandPattern" to "Command",
    "amountMax" to "Max amount",
)

/** The key that best describes the target of a rule (used for matchField/matchValue). */
private val MATCH_PRIMARY_ORDER = listOf(
    "recipient",
    "pathPrefix",
    "domain",
    "commandPattern",
    "tool",
    "server",
    "actionClass",
    "amountMax",
)

/** Parse a `GET /rules` body (a JSON array, tolerant of a `{ rules: [...] }` wrapper). */
fun parseRules(body: String): List<ApprovalRuleUi> {
    val trimmed = body.trim()
    val array = runCatching {
        if (trimmed.startsWith("{")) JSONObject(trimmed).optJSONArray("rules") else JSONArray(trimmed)
    }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optText("id")
        if (id.isBlank()) return@mapNotNull null
        val match = row.optJSONObject("match") ?: JSONObject()
        val summary = buildMatchSummary(match)
        val primary = primaryMatch(match)
        val scope = row.optText("scope").ifBlank { "global" }
        ApprovalRuleUi(
            id = id,
            scope = scope,
            botId = row.optText("botId").ifBlank { row.optText("bot_id") },
            botName = row.optText("botName").ifBlank { row.optText("bot_name") },
            effect = row.optText("effect").ifBlank { "ask" },
            matchSummary = summary,
            matchField = primary?.first,
            matchValue = primary?.second,
            label = row.optText("label"),
            source = row.optText("source"),
            createdAt = row.optText("createdAt").ifBlank { row.optText("created_at") },
            expiresAt = row.optText("expiresAt").ifBlank { row.optText("expires_at") }.ifBlank { null },
        )
    }
}

/** One match value as display text; arrays join with commas (null/absent → ""). */
private fun matchText(match: JSONObject, key: String): String {
    if (!match.has(key) || match.isNull(key)) return ""
    val raw = match.opt(key) ?: return ""
    if (raw is JSONArray) {
        return (0 until raw.length())
            .map { raw.textAt(it).trim() }
            .filter { it.isNotEmpty() }
            .joinToString(", ")
    }
    if (raw === JSONObject.NULL) return ""
    return raw.toString().trim()
}

/** Human-readable summary of a rule's match object: known keys in stable order, then unknown keys. */
fun buildMatchSummary(match: JSONObject): String {
    val parts = mutableListOf<String>()
    val known = MATCH_FIELDS.map { it.first }.toSet()
    for ((key, title) in MATCH_FIELDS) {
        val value = matchText(match, key)
        if (value.isNotEmpty()) parts.add("$title: $value")
    }
    val extraKeys = match.keys().asSequence().filter { it !in known }.toList().sorted()
    for (key in extraKeys) {
        val value = matchText(match, key)
        if (value.isNotEmpty()) parts.add("$key: $value")
    }
    return parts.joinToString(" · ").ifBlank { "Any match" }
}

/** The primary target key/value: recipient > pathPrefix > domain > commandPattern > tool > … */
private fun primaryMatch(match: JSONObject): Pair<String, String>? {
    for (key in MATCH_PRIMARY_ORDER) {
        val value = matchText(match, key)
        if (value.isNotEmpty()) return key to value
    }
    val extraKeys = match.keys().asSequence().toList().sorted()
    for (key in extraKeys) {
        val value = matchText(match, key)
        if (value.isNotEmpty()) return key to value
    }
    return null
}

/** Plain-words scope for a rule card: "All bots" or the bot's name (id fallback). */
fun ruleScopeLabel(rule: ApprovalRuleUi): String =
    if (rule.scope == "bot") {
        rule.botName.ifBlank { rule.botId.ifBlank { "Bot" } }
    } else {
        "All bots"
    }

/** Plain-words effect badge: Allow / Ask first. */
fun ruleEffectLabel(effect: String): String = when (effect) {
    "allow" -> "Allow"
    "ask" -> "Ask first"
    else -> effect.replaceFirstChar { it.uppercase() }.ifBlank { "Rule" }
}

/** "14 Dec 2026" for a rule's created-at stamp; "" when missing or unparseable. */
fun ruleCreatedLabel(
    createdAt: String,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val ms = parseIsoMs(createdAt)
    if (ms <= 0L) return ""
    return DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        .withZone(zone)
        .format(Instant.ofEpochMilli(ms))
}

/** "until 31 Dec 2026" for a temporary rule; "" for a standing rule (null/blank/unparseable). */
fun ruleExpiryLabel(
    expiresAt: String?,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    if (expiresAt.isNullOrBlank()) return ""
    val date = ruleCreatedLabel(expiresAt, zone, locale)
    return if (date.isBlank()) "" else "until $date"
}

/**
 * Filter rules by the selected bot chip ("" = All). A global rule governs every bot, so
 * it stays visible under a bot chip alongside that bot's own rules.
 */
fun filterRulesByBot(rules: List<ApprovalRuleUi>, botId: String): List<ApprovalRuleUi> {
    val selected = botId.trim()
    if (selected.isEmpty()) return rules
    return rules.filter { it.scope == "global" || (it.scope == "bot" && it.botId == selected) }
}

/** The match key a saved rule uses for a match type (identity for the five phone types). */
fun matchKeyFor(matchType: String): String = when (matchType) {
    "tool", "pathPrefix", "domain", "commandPattern", "recipient" -> matchType
    else -> throw IllegalArgumentException("Unknown match type: $matchType")
}

private val DOMAIN_RE = Regex("^(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,63}$")
private val EMAIL_RE = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

/**
 * Validate the add-rule form before POSTing: an error message for the inline field, or
 * null when the rule is saveable. Values are trimmed; domain/pathPrefix/commandPattern/
 * recipient get simple sanity checks (bare domain, path with a separator, compilable
 * regex, email shape).
 */
fun validateNewRule(effect: String, matchType: String, value: String): String? {
    if (effect != "allow" && effect != "ask") return "Pick Allow or Ask first"
    if (RULE_MATCH_TYPES.none { it.key == matchType }) return "Pick a match type"
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return "Enter a value to match"
    return when (matchType) {
        "tool" -> null
        "pathPrefix" -> validatePathPrefix(trimmed)
        "domain" -> validateDomain(trimmed)
        "commandPattern" -> validateCommandPattern(trimmed)
        "recipient" -> validateRecipient(trimmed)
        else -> null
    }
}

private fun validateDomain(value: String): String? {
    if (value.any { it.isWhitespace() } || value.contains("://") || value.contains('/') || value.contains('@')) {
        return "Enter a bare domain like example.com (no http://, path, or email)"
    }
    if (!DOMAIN_RE.matches(value)) return "Enter a domain like example.com"
    return null
}

private fun validatePathPrefix(value: String): String? {
    if (value.any { it == '\n' || it == '\r' }) return "Path prefix must be a single line"
    if (!value.contains('/') && !value.contains('\\')) {
        return "Enter a path prefix like C:\\Temp or /home/me/Documents"
    }
    return null
}

private fun validateCommandPattern(value: String): String? {
    if (value.any { it == '\n' || it == '\r' }) return "Command pattern must be a single line"
    if (runCatching { Regex(value) }.isFailure) {
        return "Not a valid regular expression — escape characters like ( or ."
    }
    return null
}

private fun validateRecipient(value: String): String? {
    if (!EMAIL_RE.matches(value)) return "Enter an email address like bob@example.com"
    return null
}

/**
 * Build the `POST /rules` body: `{ scope, botId?, effect, match, label? }` — `matchType`
 * maps onto its match key (`tool` / `pathPrefix` / `domain` / `commandPattern` /
 * `recipient`), value trimmed. The host labels the rule when `label` is omitted.
 */
fun buildRuleBody(
    scope: String,
    botId: String?,
    effect: String,
    matchType: String,
    value: String,
): JSONObject {
    val match = JSONObject().put(matchKeyFor(matchType), value.trim())
    val body = JSONObject()
        .put("scope", scope)
        .put("effect", effect)
        .put("match", match)
    val bot = botId?.trim().orEmpty()
    if (scope == "bot" && bot.isNotEmpty()) body.put("botId", bot)
    return body
}
