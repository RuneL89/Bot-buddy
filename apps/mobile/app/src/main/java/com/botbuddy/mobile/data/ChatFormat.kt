package com.botbuddy.mobile.data

/**
 * Pure decision + formatting helpers for the chat transcript (sprint 4). Kept free of
 * Android classes so the JVM unit tests pin them exactly.
 */

/** How long the store may hold streamed deltas before publishing them to [ChatStore.messages]. */
const val DELTA_EMIT_THRESHOLD_MS = 50L

/**
 * Delta throttle (CHAT-06): the first emit of a message always goes through (the bubble must
 * appear immediately); afterwards a delta publishes only when [DELTA_EMIT_THRESHOLD_MS] has
 * elapsed since the last publish. Suppressed text is never lost — it stays in the store's
 * buffer until the next publish or the final flush.
 */
fun shouldEmit(lastEmitAtMs: Long, nowMs: Long, thresholdMs: Long = DELTA_EMIT_THRESHOLD_MS): Boolean =
    lastEmitAtMs <= 0L || nowMs - lastEmitAtMs >= thresholdMs

/**
 * The text the host writes into a pending assistant row while it waits for the first token.
 * (Older hosts may persist it verbatim into saved rows — the legacy fallback in [isPlaceholder].)
 */
const val PLACEHOLDER_TEXT = "Working on it…"

/**
 * Placeholder detection (CHAT-14): the pending flag is primary — a pending row with no real
 * content yet renders the muted sentinel instead of an empty bubble. The literal string stays
 * as the fallback for rows saved by the host with the sentinel still inside them (seen on
 * reload mid-run). Streaming text (pending but non-blank, not the sentinel) is real content.
 */
fun isPlaceholder(pending: Boolean, content: String): Boolean =
    (pending && content.isBlank()) || content.trim() == PLACEHOLDER_TEXT

/** One tool call of the current run, accumulated from SSE `run.event` payloads (R1-09). */
data class ToolCallUi(
    val toolCallId: String,
    val name: String,
    val startedAtMs: Long,
    /** Epoch ms of the matching `tool.result`; 0 while the call is still open. */
    val endedAtMs: Long = 0L,
    val ok: Boolean = true,
)

/** True while the call has no result yet — renders as ⟳ in the expanded chip list. */
val ToolCallUi.isOpen: Boolean get() = endedAtMs <= 0L

/**
 * Mechanical humanising of a tool name for the chip line (R1-09): strip the MCP server
 * prefix (`mcp__botbuddy-browser__read_page` → `read_page`), split snake/kebab/dot into
 * words, lowercase them and capitalise the first word — `Read page`. No verb rewriting
 * ("Searched …" would need per-tool knowledge; the audit's example is desktop-only copy).
 */
fun humaniseToolName(name: String): String {
    var cleaned = name.trim()
    if (cleaned.startsWith("mcp__")) {
        cleaned = cleaned.removePrefix("mcp__")
        val split = cleaned.lastIndexOf("__")
        if (split >= 0) cleaned = cleaned.substring(split + 2)
    }
    val words = cleaned
        .split(Regex("[_\\-. ]+"))
        .flatMap { it.split(Regex("(?<=[a-z])(?=[A-Z])")) } // WaitForMcpServers -> Wait For Mcp Servers
        .filter { it.isNotBlank() }
    if (words.isEmpty()) return "Tool"
    return words.joinToString(" ") { it.lowercase() }.replaceFirstChar { it.uppercase() }
}

/** Duration text for one closed tool call: sub-second reads as "<1 s", else whole seconds. */
fun formatToolDuration(ms: Long): String = when {
    ms <= 0L -> ""
    ms < 1_000L -> "<1 s"
    ms < 60_000L -> "${ms / 1_000} s"
    else -> "${ms / 60_000} m ${(ms % 60_000) / 1_000} s"
}

/**
 * Laptop paths the bot mentions become tappable download chips on the phone. The host
 * writes drive paths with FORWARD slashes in its own replies (C:/Users/...) while other
 * text uses backslashes — both must match (sprint-11 verifier ISSUE-1).
 */
val WIN_PATH_RE = Regex("[A-Za-z]:[\\\\/][A-Za-z0-9 ._()\\\\/-]{3,160}")
val REL_PATH_RE = Regex("(?<![A-Za-z0-9:])(?:files|downloads|office|artifacts)[\\\\/][A-Za-z0-9 ._()\\\\/-]{3,160}")

/**
 * The character classes include spaces (real paths contain them: "…/Bot Buddy/files/…"), so
 * a greedy match swallows trailing prose ("report.pdf for you."). Trim each match to its
 * last known file extension — the deliverables this product produces are a fixed, small set,
 * which makes the cut deterministic and testable.
 */
private val KNOWN_EXTENSIONS = Regex("\\.(?:pdf|docx?|xlsx?|pptx|txt|md|png|jpe?g|csv|zip|ps1|bat|json|html?)\\b", RegexOption.IGNORE_CASE)

private fun trimToPathTail(match: String): String {
    val ends = KNOWN_EXTENSIONS.findAll(match).toList()
    return if (ends.isEmpty()) match else match.substring(0, ends.last().range.last + 1)
}

fun mentionedPaths(content: String): List<String> {
    val found = LinkedHashMap<String, String>()
    for (match in WIN_PATH_RE.findAll(content)) {
        val path = trimToPathTail(match.value)
        found[path] = path
    }
    for (match in REL_PATH_RE.findAll(content)) {
        val path = trimToPathTail(match.value)
        // A relative path inside an already-matched drive path is the same file, not a chip.
        if (found.values.any { it.contains(path) }) continue
        found.putIfAbsent(path, path)
    }
    return found.values.toList()
}