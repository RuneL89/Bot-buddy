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
