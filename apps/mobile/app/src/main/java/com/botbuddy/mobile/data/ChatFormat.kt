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

/**
 * Row-level form of [isPlaceholder] (D-CU-8): the host's HW-7 `placeholder` flag is primary,
 * the literal sentinel string stays as the fallback for rows saved before the flag existed.
 * Placeholder rows are excluded from the final/earlier split and never counted in the
 * expander's N — sentinels are status, not updates.
 */
fun isPlaceholderRow(message: ChatMessageUi): Boolean =
    message.placeholder || isPlaceholder(message.pending, message.content)

/**
 * The one `bb-widget` fence regex for the whole app (CU-02): ChatScreen's bubble splitter
 * and the transcript's ask-ending classifier share this single object, so a fence either
 * renders as a widget everywhere or nowhere.
 */
val WIDGET_RE = Regex("```bb-widget\\s*\\n([\\s\\S]*?)```")

/** Notification snippet length (D-CU-16): what a results notification shows of the answer. */
const val NOTIFICATION_SNIPPET_CHARS = 120

/**
 * CU-05 (D-CU-16): the run-finished notification body — a ~120-character snippet of the
 * final assistant text. Pure so the JVM suite pins the shape: whitespace (newlines included)
 * collapses to single spaces, the cut lands on a word boundary at or under [maxChars], a
 * truncated snippet ends in "…", and blank input maps to "" (the caller keeps its generic
 * "Tap to open the chat" line). Never logs, never re-sends — text renders as data only.
 */
fun notificationSnippet(content: String, maxChars: Int = NOTIFICATION_SNIPPET_CHARS): String {
    val collapsed = content.replace(Regex("\\s+"), " ").trim()
    if (collapsed.isEmpty() || collapsed.length <= maxChars) return collapsed
    val cut = collapsed.substring(0, maxChars)
    // The last space inside the cut is the word boundary; a single word longer than the
    // budget has none and takes the hard cut (still ≤ maxChars).
    val boundary = cut.lastIndexOf(' ')
    val clipped = if (boundary > 0) cut.substring(0, boundary) else cut
    return "$clipped…"
}

/** Live thinking-preview budget (docs/CHAT_UX_PLAN.md §5.2). */
const val THINKING_PREVIEW_CHARS = 160

/**
 * CU-04 (D-CU-10): the "Thinking…" bubble's one-to-two-line preview — the text after the
 * last sentence terminator (`.` `!` `?` or newline) of the capped buffer. A blank fragment
 * (the stream's last character WAS a terminator) falls back to the buffer's own tail;
 * anything longer than [maxChars] is cropped to its last [maxChars] characters behind a
 * leading "…". Pure, JVM-tested.
 */
fun latestSentencePreview(buffer: String, maxChars: Int = THINKING_PREVIEW_CHARS): String {
    val clean = buffer.trim()
    if (clean.isEmpty()) return ""
    val cut = clean.indexOfLast { it == '.' || it == '!' || it == '?' || it == '\n' }
    val fragment = if (cut >= 0 && cut < clean.length - 1) clean.substring(cut + 1).trim() else ""
    val tail = fragment.ifEmpty { clean }
    return if (tail.length <= maxChars) tail else "…" + tail.takeLast(maxChars)
}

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
 * F-22: the long-press menu's non-selectable time line — "Sent today 14:32", or
 * "Sent 3 Dec 14:32" once the day is gone; "" when the stamp is unreadable.
 */
fun sentTimeHeader(
    createdAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String {
    if (createdAtMs <= 0L) return ""
    val local = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(createdAtMs), zone)
    val today = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
    val pattern = if (local.toLocalDate() == today) "'Sent today' HH:mm" else "'Sent' d MMM HH:mm"
    return java.time.format.DateTimeFormatter.ofPattern(pattern, locale).format(local)
}

/**
 * F-09/F-24: a byte count as the owner reads it — "12 KB", "1.2 MB"; whole numbers lose
 * the decimal, anything under a kilobyte says "bytes".
 */
fun formatFileSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1_000L -> "$bytes bytes"
    bytes < 1_000_000L -> {
        val kb = bytes / 1_000.0
        if (kb >= 100) "${kb.toInt()} KB" else "%.1f KB".format(kb)
    }
    else -> {
        val mb = bytes / 1_000_000.0
        if (mb >= 100) "${mb.toInt()} MB" else "%.1f MB".format(mb)
    }
}

/** The tool's verb base: MCP prefix stripped, last dot segment, lowercase (see actionPhrase). */
internal fun toolBaseName(name: String): String {
    var cleaned = name.trim()
    if (cleaned.startsWith("mcp__")) {
        cleaned = cleaned.removePrefix("mcp__")
        val split = cleaned.lastIndexOf("__")
        if (split >= 0) cleaned = cleaned.substring(split + 2)
    }
    return cleaned.substringAfterLast('.').lowercase()
}

/**
 * The chip line's collapsed label (F-32): the run's work as words ("Browsed 8 pages"),
 * not a tool identifier + "N steps". When every call was the same action the count is
 * that action's noun; a mixed run says honestly what it did — steps worked through.
 * The count is the number of tool calls, the same number the old label showed.
 */
fun chipLineLabel(calls: List<ToolCallUi>): String {
    if (calls.isEmpty()) return ""
    val n = calls.size
    fun count(singular: String, plural: String) = "$n ${if (n == 1) singular else plural}"
    val bases = calls.map { toolBaseName(it.name) }.toSet()
    if (bases.size != 1) return "Worked through ${count("step", "steps")}"
    return when (bases.first()) {
        "open", "navigate" -> "Browsed ${count("page", "pages")}"
        "read_page", "snapshot" -> "Read ${count("page", "pages")}"
        "search" -> "Ran ${count("search", "searches")}"
        "bash", "shell", "run_command", "terminal" -> "Ran ${count("command", "commands")}"
        "click" -> "Clicked the page ${count("time", "times")}"
        "type" -> "Typed into the page ${count("time", "times")}"
        "press" -> "Pressed ${count("key", "keys")}"
        "screenshot" -> "Took ${count("screenshot", "screenshots")}"
        "download" -> "Downloaded ${count("file", "files")}"
        "upload_file" -> "Uploaded ${count("file", "files")}"
        "tabs", "tab_new", "tab_select", "tab_close" -> "Switched ${count("tab", "tabs")}"
        "send", "create_draft", "draft" -> "Wrote ${count("email", "emails")}"
        "read_thread" -> "Read ${count("thread", "threads")}"
        "archive", "mark_read", "trash" -> "Tidied ${count("message", "messages")}"
        "list_calendars", "list_events", "create_event", "update_event" -> "Worked on the calendar · ${count("step", "steps")}"
        "wait_for", "watch_page" -> "Watched the page · ${count("step", "steps")}"
        else -> "Worked through ${count("step", "steps")}"
    }
}

/**
 * Laptop paths the bot mentions become tappable download chips on the phone. The host
 * writes drive paths with FORWARD slashes in its own replies (C:/Users/...) while other
 * text uses backslashes — both must match (sprint-11 verifier ISSUE-1).
 * F-08: a NON-LETTER/ DIGIT must sit before the drive letter — every https:// link
 * carries an "s:/" inside, and without the lookbehind the scheme matched and plain links
 * became "Files Buddy produced" cards that opened nothing.
 */
val WIN_PATH_RE = Regex("(?<![A-Za-z0-9])[A-Za-z]:[\\\\/][A-Za-z0-9 ._()\\\\/-]{3,160}")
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