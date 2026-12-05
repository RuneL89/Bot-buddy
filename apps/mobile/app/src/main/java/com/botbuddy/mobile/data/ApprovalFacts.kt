package com.botbuddy.mobile.data

import org.json.JSONObject

/**
 * Decision-card v2 fact extraction (sprint 7, R2-04; plan §4.4, APPR-03): the card shows
 * WHAT is about to happen — command, recipient, file path, merchant and amount — pulled
 * from the redacted arguments the host already sends, instead of only a class code and a
 * risk sentence. Pure and Android-free so the JVM suite pins every tool family; the
 * renderer just draws label/value rows.
 *
 * Redaction note: the host replaces secret values with "[redacted]" before the payload is
 * broadcast, so a fact row can never leak a secret — whatever survives here is already
 * safe to show (and a "[redacted]" value is shown verbatim, which reads as intentional).
 */

/** How many characters of a single fact value the card row shows before ellipsis. */
private const val FACT_VALUE_MAX = 140

/** Fallback rows at most (plan §4.4: "key-value list of the first ≤4 args"). */
private const val FALLBACK_MAX = 4

/** The action class as words, never a code (APPR-03): Payment / Delete or security change / Send or publish / Everyday action. */
fun classInWords(actionClass: String): String = when (actionClass) {
    "A5" -> "Payment"
    "A4" -> "Delete or security change"
    "A3" -> "Send or publish"
    else -> "Everyday action"
}

/** True when the card deserves the loudest tone everywhere (pill, borders, notifications). */
fun isHighStakes(actionClass: String): Boolean = actionClass == "A5" || actionClass == "A4"

/**
 * F-19: the past-decisions headline — action class + verb phrase ("Send an email"),
 * never the raw tool identifier (`mcp__botbuddy-gmail__send`). Families follow the same
 * classifier order as [factsFor]; unknown tools degrade to the humanised name, so no
 * `mcp__`, `__` or CamelCase identifier can reach the list.
 */
fun decisionTitle(tool: String, actionClass: String): String {
    val (server, base) = splitTool(tool)
    if (tool.isBlank()) return when (actionClass) {
        "A5" -> "A payment"
        "A4" -> "A delete or security change"
        "A3" -> "A send or publish"
        else -> "An everyday action"
    }
    return when {
        server in setOf("pdfcraft", "photocraft", "wordcraft", "deckcraft", "gridcraft") || server.contains("office") ->
            "Ran an office operation"
        base in setOf("bash", "shell", "run_command", "terminal", "execute") || server.contains("shell") ->
            "Ran a command"
        base in setOf("write", "edit", "applypatch", "multiedit") -> "Wrote to a file"
        base in setOf("send", "reply", "forward", "send_email") -> "Sent an email"
        base in setOf("create_draft", "draft") -> "Wrote an email draft"
        server.contains("calendar") || base in setOf("create_event", "update_event", "delete_event") ->
            "Changed the calendar"
        base.contains("pay") || base.contains("purchase") || base.contains("checkout") -> "Made a payment"
        base in setOf("autofill_login", "fill_login", "fill_form") -> "Filled in a sign-in"
        base.contains("download") -> "Downloaded a file"
        base.contains("upload") -> "Uploaded a file"
        base in setOf("type", "key", "press") -> "Typed on the laptop"
        base == "click" || base == "scroll" -> "Used the mouse on the laptop"
        base.contains("delete") || base.contains("remove") || base.contains("trash") -> "Deleted something"
        server.contains("gmail") -> "Worked on the inbox"
        else -> humaniseToolName(tool)
    }
}

/** mcp__server__tool → (server, tool); bare and dotted names pass through (mirrors [actionPhrase]). */
private fun splitTool(tool: String): Pair<String, String> {
    var cleaned = tool.trim()
    var server = ""
    if (cleaned.startsWith("mcp__")) {
        cleaned = cleaned.removePrefix("mcp__")
        val split = cleaned.lastIndexOf("__")
        if (split >= 0) {
            server = cleaned.substring(0, split)
            cleaned = cleaned.substring(split + 2)
        }
    }
    return server.lowercase() to cleaned.substringAfterLast('.').lowercase()
}

private fun String?.factValue(): String? =
    if (this.isNullOrBlank()) null else take(FACT_VALUE_MAX)

/** First non-blank string among [keys]; JSON nulls and absent keys read the same (ENG-02 rule). */
private fun JSONObject.arg(vararg keys: String): String? {
    for (key in keys) {
        if (isNull(key)) continue
        val value = optString(key, "").trim().factValue() ?: continue
        return value
    }
    return null
}

private fun JSONObject.argList(key: String): String? {
    if (isNull(key)) return null
    val array = optJSONArray(key) ?: return null
    val joined = (0 until array.length())
        .mapNotNull { index ->
            val entry = array.opt(index)
            when {
                entry == null || entry == JSONObject.NULL -> null
                entry is JSONObject -> entry.optString("email", "").ifBlank { entry.optString("name", "") }
                else -> entry.toString()
            }
        }
        .filter { it.isNotBlank() }
        .joinToString(", ")
    return joined.ifBlank { null }?.take(FACT_VALUE_MAX)
}

/** "https://shop.example.com/checkout" → "shop.example.com"; a non-URL passes through trimmed. */
private fun hostOf(value: String): String = runCatching {
    java.net.URI(value).host?.removePrefix("www.")
}.getOrNull() ?: value

/**
 * The key facts for one approval, as label/value rows in display order. Families follow the
 * host's classifier (packages/shared/src/action-classes.ts) so the phone and the policy
 * engine agree on what a call IS. Unknown tools fall back to the first ≤4 flat string
 * arguments; unparsable JSON returns an empty list (the card keeps title + risk sentence).
 */
fun factsFor(tool: String, argsJson: String): List<Pair<String, String>> {
    val args = runCatching { JSONObject(argsJson) }.getOrNull() ?: return emptyList()
    val (server, base) = splitTool(tool)

    // Office (ArtCraft) first: their generic verbs (run_command …) must not be mistaken
    // for the shell family — the server is what decides the reading (classifier order).
    if (server in setOf("pdfcraft", "photocraft", "wordcraft", "deckcraft", "gridcraft") || server.contains("office")) {
        return listOfNotNull(
            row("Operation", args.arg("command", "commandId", "action")),
            row("File", args.arg("file_path", "path", "filePath", "target_file")),
        )
    }

    // Shell family: the command itself is the whole story.
    if (base in setOf("bash", "shell", "run_command", "terminal", "execute") || server.contains("shell")) {
        return listOfNotNull(row("Command", args.arg("command", "cmd", "script")))
    }

    // File writes: the path is what the owner checks (and where).
    if (base in setOf("write", "edit", "applypatch", "multiedit")) {
        return listOfNotNull(
            row("File", args.arg("file_path", "path", "filePath", "target_file")),
            row("Change", args.arg("new_string", "content")),
        )
    }

    // Email: who gets it and what it says.
    if (server.contains("gmail") || base in setOf("send", "reply", "forward", "create_draft", "draft", "send_email")) {
        val to = args.arg("to", "recipient", "email") ?: args.argList("to")
        return listOfNotNull(
            row("To", to),
            row("Subject", args.arg("subject")),
        )
    }

    // Calendar: the event and when it lands.
    if (server.contains("calendar") || base in setOf("create_event", "update_event", "delete_event")) {
        return listOfNotNull(
            row("Event", args.arg("summary", "title")),
            row("Starts", args.arg("start", "start_time", "dateTime")),
        )
    }

    // Payments (A5): merchant, amount, which card.
    if (base.contains("pay") || base.contains("purchase") || base.contains("checkout") ||
        base.contains("place_order") || base.contains("submit_payment")
    ) {
        val merchant = args.arg("merchant", "site", "domain") ?: args.arg("url")?.let(::hostOf)
        return listOfNotNull(
            row("Merchant", merchant),
            row("Amount", args.arg("amount", "amount_text", "amountText", "total", "expected_total", "price")),
            row("Card", args.arg("card", "card_id", "cardId")),
        )
    }

    // Saved logins and form fills: which site.
    if (base in setOf("autofill_login", "fill_login", "fill_form")) {
        val site = args.arg("site", "domain", "merchant") ?: args.arg("url")?.let(::hostOf)
        return listOfNotNull(
            row("Site", site),
            row("Field", args.arg("field", "selector")),
        )
    }

    // Downloads / uploads: what moves where.
    if (base.contains("download") || base.contains("upload")) {
        return listOfNotNull(
            row("File", args.arg("filename", "file", "name")),
            row("From", args.arg("url", "source")),
        )
    }

    // Desktop/GUI input: what would be typed or clicked.
    if (base in setOf("type", "click", "key", "press", "scroll")) {
        return listOfNotNull(
            row("Text", args.arg("text", "value")),
            row("Target", args.arg("target", "selector", "x", "y")),
            row("Key", args.arg("key")),
        )
    }

    // Deletes and security changes outside the families above: the target is the story.
    if (base.contains("delete") || base.contains("remove") || base.contains("trash")) {
        return listOfNotNull(row("Target", args.arg("id", "path", "file_path", "name", "query")))
    }

    return fallbackFacts(args)
}

/** A label/value row only when the value exists — keeps the family lists type-clean. */
private fun row(label: String, value: String?): Pair<String, String>? = value?.let { label to it }

/** First ≤4 flat string arguments as rows (plan §4.4 fallback); objects/arrays are skipped.
 *  Keys are read sorted: org.json's key order is unspecified, and the card must be stable. */
fun fallbackFacts(args: JSONObject): List<Pair<String, String>> {
    val rows = mutableListOf<Pair<String, String>>()
    for (key in args.keys().asSequence().sorted()) {
        if (rows.size >= FALLBACK_MAX) break
        if (args.isNull(key)) continue
        val value = args.opt(key)
        if (value is JSONObject || value is org.json.JSONArray) continue
        val text = value.toString().trim().factValue() ?: continue
        rows.add(key to text)
    }
    return rows
}

// ---- decision-card timing (APPR-09 / APPR-10) --------------------------------

/**
 * The host waits [HOST_WAIT_MS] for a decision on a hook call (apps/host/src/approvals.ts
 * `HOOK_WAIT_MS`), then lets the run go on with "approval pending" and resumes it if the
 * owner approves later (APPR-09, HOST-06). The phone mirrors that window: until it elapses
 * the card says Buddy is waiting; after it, the card explains what actually happens —
 * the step went on and a later approval resumes automatically. Pure so JVM tests pin the
 * boundary (HOST-06: "explicit client states").
 */
const val HOST_WAIT_MS = 80_000L

/** The card's status line under the facts: waiting wording vs the 80-second paused wording. */
fun approvalStatusLine(createdAtIso: String, nowMs: Long): String {
    val createdAtMs = runCatching { java.time.Instant.parse(createdAtIso).toEpochMilli() }.getOrNull()
    val elapsed = if (createdAtMs == null) 0L else (nowMs - createdAtMs).coerceAtLeast(0L)
    return if (elapsed >= HOST_WAIT_MS) {
        "Buddy paused here. Approve and it continues automatically."
    } else {
        "Buddy pauses here until you decide."
    }
}

/** Remaining expiry milliseconds, or null when the card has no (parsable) expiry clock. */
fun expiryRemainingMs(expiresAtIso: String, nowMs: Long): Long? {
    if (expiresAtIso.isBlank()) return null
    val millis = runCatching { java.time.Instant.parse(expiresAtIso).toEpochMilli() }.getOrNull() ?: return null
    return (millis - nowMs).coerceAtLeast(0L)
}

/** Under five minutes the countdown turns red (APPR-10). */
fun expiryUrgent(expiresAtIso: String, nowMs: Long): Boolean =
    (expiryRemainingMs(expiresAtIso, nowMs) ?: Long.MAX_VALUE) < 5 * 60_000L

/** "expires in 24m" / "expires in 2h 3m" / "expires now"; null reads as "waits for you". */
fun expiryLine(expiresAtIso: String, nowMs: Long): String? {
    val remaining = expiryRemainingMs(expiresAtIso, nowMs) ?: return null
    val minutes = remaining / 60_000
    return when {
        remaining <= 0 -> "expires now"
        minutes < 60 -> "expires in ${minutes}m"
        else -> "expires in ${minutes / 60}h ${minutes % 60}m"
    }
}

