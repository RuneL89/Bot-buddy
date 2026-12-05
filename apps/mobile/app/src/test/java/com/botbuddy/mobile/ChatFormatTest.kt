package com.botbuddy.mobile

import com.botbuddy.mobile.data.DELTA_EMIT_THRESHOLD_MS
import com.botbuddy.mobile.data.PLACEHOLDER_TEXT
import com.botbuddy.mobile.data.ToolCallUi
import com.botbuddy.mobile.data.chipLineLabel
import com.botbuddy.mobile.data.formatToolDuration
import com.botbuddy.mobile.data.humaniseToolName
import com.botbuddy.mobile.data.isPlaceholder
import com.botbuddy.mobile.data.mentionedPaths
import com.botbuddy.mobile.data.shouldEmit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the pure chat-format helpers of sprint 4: the delta throttle (CHAT-06), placeholder
 * detection (CHAT-14) and tool-name humanising (R1-09).
 */
class ChatFormatTest {

    // --- shouldEmit: first emit always, sub-threshold suppressed, threshold crossed emits.

    @Test
    fun `first emit goes through`() {
        assertTrue(shouldEmit(lastEmitAtMs = 0L, nowMs = 123L))
    }

    @Test
    fun `sub-threshold delta is suppressed`() {
        assertFalse(shouldEmit(lastEmitAtMs = 1_000L, nowMs = 1_000L + DELTA_EMIT_THRESHOLD_MS - 1))
    }

    @Test
    fun `threshold-crossing delta emits`() {
        assertTrue(shouldEmit(lastEmitAtMs = 1_000L, nowMs = 1_000L + DELTA_EMIT_THRESHOLD_MS))
    }

    @Test
    fun `old emit emits immediately`() {
        assertTrue(shouldEmit(lastEmitAtMs = 1_000L, nowMs = 5_000L))
    }

    @Test
    fun `zero threshold emits every time`() {
        assertTrue(shouldEmit(lastEmitAtMs = 1_000L, nowMs = 1_000L, thresholdMs = 0L))
    }

    @Test
    fun `negative last emit reads as first`() {
        assertTrue(shouldEmit(lastEmitAtMs = -5L, nowMs = 10L))
    }

    @Test
    fun `default threshold is the shipped 50 ms`() {
        assertEquals(50L, DELTA_EMIT_THRESHOLD_MS)
    }

    // --- isPlaceholder: pending flag primary, literal string the legacy fallback.

    @Test
    fun `pending with blank content is placeholder`() {
        assertTrue(isPlaceholder(pending = true, content = ""))
    }

    @Test
    fun `pending with whitespace content is placeholder`() {
        assertTrue(isPlaceholder(pending = true, content = "   "))
    }

    @Test
    fun `pending with real streamed text is not placeholder`() {
        assertFalse(isPlaceholder(pending = true, content = "Here is your answer…"))
    }

    @Test
    fun `pending row holding the saved sentinel is placeholder`() {
        assertTrue(isPlaceholder(pending = true, content = PLACEHOLDER_TEXT))
    }

    @Test
    fun `settled row holding the sentinel falls back to placeholder`() {
        assertTrue(isPlaceholder(pending = false, content = PLACEHOLDER_TEXT))
    }

    @Test
    fun `sentinel match is whitespace tolerant`() {
        assertTrue(isPlaceholder(pending = false, content = " Working on it… "))
    }

    @Test
    fun `settled ordinary content is not placeholder`() {
        assertFalse(isPlaceholder(pending = false, content = "Working on it… done!"))
    }

    // --- humaniseToolName: prefix strip + separator split + first-word capitalisation.

    @Test
    fun `mcp botbuddy prefix strips to the tool`() {
        assertEquals("Read page", humaniseToolName("mcp__botbuddy-browser__read_page"))
    }

    @Test
    fun `mcp prefix strips regardless of server name`() {
        assertEquals("Create document", humaniseToolName("mcp__artcraft-wordcraft__create_document"))
    }

    @Test
    fun `snake case splits into words`() {
        assertEquals("Search files", humaniseToolName("search_files"))
    }

    @Test
    fun `kebab case splits into words`() {
        assertEquals("Read email", humaniseToolName("read-email"))
    }

    @Test
    fun `dotted names split into words`() {
        assertEquals("Browser search", humaniseToolName("browser.search"))
    }

    @Test
    fun `plain names pass through capitalised`() {
        assertEquals("Bash", humaniseToolName("Bash"))
    }

    @Test
    fun `blank names fall back to tool`() {
        assertEquals("Tool", humaniseToolName(""))
        assertEquals("Tool", humaniseToolName("   "))
    }

    @Test
    fun `prefix-only names fall back to tool`() {
        assertEquals("Tool", humaniseToolName("mcp__"))
    }

    // --- formatToolDuration: chip-line duration text.

    @Test
    fun `open call has no duration`() {
        assertEquals("", formatToolDuration(0L))
    }

    @Test
    fun `sub-second reads as under one second`() {
        assertEquals("<1 s", formatToolDuration(400L))
    }

    @Test
    fun `seconds render whole`() {
        assertEquals("3 s", formatToolDuration(3_400L))
    }

    @Test
    fun `minutes render with remainder`() {
        assertEquals("1 m 4 s", formatToolDuration(64_000L))
    }

    // --- chipLineLabel (F-32): the collapsed chip line reads as words, not identifiers.

    @Test
    fun `chip label says what was browsed`() {
        val calls = (1..8).map { ToolCallUi("c$it", "mcp__botbuddy-browser__read_page", startedAtMs = it.toLong()) }
        assertEquals("Read 8 pages", chipLineLabel(calls))
    }

    @Test
    fun `chip label singularises one step`() {
        assertEquals("Ran 1 command", chipLineLabel(listOf(ToolCallUi("c1", "Bash", startedAtMs = 1))))
    }

    @Test
    fun `chip label is honest about a mixed run`() {
        val calls = listOf(
            ToolCallUi("c1", "mcp__botbuddy-browser__open", startedAtMs = 1),
            ToolCallUi("c2", "Bash", startedAtMs = 2),
        )
        assertEquals("Worked through 2 steps", chipLineLabel(calls))
    }

    @Test
    fun `unknown tools still read as words`() {
        assertEquals(
            "Worked through 3 steps",
            chipLineLabel((1..3).map { ToolCallUi("c$it", "mcp__artcraft-wordcraft__whatever", startedAtMs = it.toLong()) }),
        )
    }
}

class Sprint11PathTest {
    // ISSUE-1 (P1): the host writes drive paths with FORWARD slashes in its replies.
    @Test
    fun `mentionedPaths trims trailing prose to the file extension`() {
        val reply = "Saved to C:/Users/rune/Documents/Bot Buddy/files/report.pdf for you."
        assertEquals(listOf("C:/Users/rune/Documents/Bot Buddy/files/report.pdf"), mentionedPaths(reply))
    }

    @Test
    fun `mentionedPaths still matches backslash paths`() {
        val reply = "Saved to C:\\Users\\rune\\files\\report.pdf."
        assertEquals(listOf("C:\\Users\\rune\\files\\report.pdf"), mentionedPaths(reply))
    }

    @Test
    fun `mentionedPaths keeps relative file paths and dedupes`() {
        // Real bot replies list files one per line; space-chained prose collapses into a
        // single trimmed match by design (paths may contain spaces: "…/Bot Buddy/…").
        val reply = "files/a.pdf\ndownloads/b.pdf\nfiles/a.pdf"
        val found = mentionedPaths(reply)
        assertEquals(listOf("files/a.pdf", "downloads/b.pdf"), found)
    }

    @Test
    fun `mentionedPaths ignores non-paths`() {
        assertEquals(emptyList<String>(), mentionedPaths("Just text, no paths here. C: drive mention alone."))
    }

    // ISSUE regression (F-08): sprint 11's both-slashes fix made the drive-letter pattern
    // match the "s:/" inside EVERY https:// link — plain links turned into "Files Buddy
    // produced" cards that opened nothing. The guard must keep links out.

    @Test
    fun `https links are never files`() {
        val reply = "Here are options: https://www.booztlet.com/sale and https://example.com/s:page"
        assertEquals(emptyList<String>(), mentionedPaths(reply))
    }

    @Test
    fun `a drive-letter path still is`() {
        // The sprint-11 ISSUE-1 fix must not regress: forward-slash drive paths match,
        // including one right after an https link in the same reply.
        assertEquals(
            listOf("C:/Users/rune/files/report.docx"),
            mentionedPaths("See https://example.com/x then open C:/Users/rune/files/report.docx"),
        )
    }
}
