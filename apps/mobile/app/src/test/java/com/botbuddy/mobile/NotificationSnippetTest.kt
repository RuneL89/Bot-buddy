package com.botbuddy.mobile

import com.botbuddy.mobile.data.NOTIFICATION_SNIPPET_CHARS
import com.botbuddy.mobile.data.notificationSnippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CU-05's pure snippet trimmer (docs/CHAT_UX_PLAN.md §6, D-CU-16): the run-finished
 * notification body — whitespace collapsed, cut on a word boundary at or under 120 chars,
 * "…" when truncated, blank maps to "" so the caller keeps its generic line.
 */
class NotificationSnippetTest {

    @Test
    fun `short content passes through trimmed`() {
        assertEquals("Here is your summary.", notificationSnippet("  Here is your summary.  "))
    }

    @Test
    fun `newlines and runs of whitespace collapse to single spaces`() {
        assertEquals(
            "line one line two spaced",
            notificationSnippet("line one\nline two\t  spaced"),
        )
    }

    @Test
    fun `long content is cut on a word boundary with an ellipsis`() {
        val content = "word ".repeat(60).trim() // 300 chars of five-letter words
        val snippet = notificationSnippet(content)
        assertTrue(snippet.endsWith("…"))
        val clipped = snippet.removeSuffix("…")
        // At or under the budget, never ending mid-word (no trailing space before the "…").
        assertTrue(clipped.length <= NOTIFICATION_SNIPPET_CHARS)
        assertFalse(clipped.endsWith(" "))
        // The cut is word-boundary: the next word of the original was dropped WHOLE, so the
        // clipped prefix is the start of a full word ("word "), never "wor".
        assertTrue(clipped.endsWith("word"))
    }

    @Test
    fun `a single word longer than the budget takes the hard cut`() {
        val snippet = notificationSnippet("x".repeat(300))
        assertEquals("x".repeat(NOTIFICATION_SNIPPET_CHARS) + "…", snippet)
    }

    @Test
    fun `content exactly at the budget is not truncated`() {
        val content = "y".repeat(NOTIFICATION_SNIPPET_CHARS)
        assertEquals(content, notificationSnippet(content))
        assertFalse(notificationSnippet(content).endsWith("…"))
    }

    @Test
    fun `the snippet keeps the answer's opening words`() {
        val content = "Your order history table is ready below — three orders from December, " +
            "the oldest first, with totals and status for each row of the table."
        val snippet = notificationSnippet(content)
        assertTrue(snippet.startsWith("Your order history table"))
    }

    @Test
    fun `blank content maps to blank - the caller keeps its generic line`() {
        assertEquals("", notificationSnippet(""))
        assertEquals("", notificationSnippet("   \n  "))
    }
}
