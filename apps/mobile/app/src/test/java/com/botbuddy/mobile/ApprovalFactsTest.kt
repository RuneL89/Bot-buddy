package com.botbuddy.mobile

import com.botbuddy.mobile.data.HOST_WAIT_MS
import com.botbuddy.mobile.data.approvalStatusLine
import com.botbuddy.mobile.data.classInWords
import com.botbuddy.mobile.data.expiryLine
import com.botbuddy.mobile.data.expiryRemainingMs
import com.botbuddy.mobile.data.expiryUrgent
import com.botbuddy.mobile.data.factsFor
import com.botbuddy.mobile.data.fallbackFacts
import com.botbuddy.mobile.data.isHighStakes
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 7 (R2-04, APPR-03): the decision card's key-facts extraction. One test per tool
 * family the host's classifier produces (command, file write, email, calendar, payment,
 * saved login, GUI input, office, delete), plus the ≤4-arg fallback and the null-safety
 * rules (unparsable JSON, JSON nulls, nested values, long-value truncation).
 */
class ApprovalFactsTest {

    private fun facts(tool: String, args: JSONObject) = factsFor(tool, args.toString())

    @Test
    fun `shell family shows the command itself`() {
        val rows = facts(
            "mcp__botbuddy-shell__run_command",
            JSONObject().put("command", "Remove-Item C:\\Temp\\old.txt"),
        )
        assertEquals(listOf("Command" to "Remove-Item C:\\Temp\\old.txt"), rows)
    }

    @Test
    fun `bash tool name without server prefix still reads the command`() {
        val rows = facts("Bash", JSONObject().put("cmd", "git status").put("timeout", 5000))
        assertEquals(listOf("Command" to "git status"), rows)
    }

    @Test
    fun `file write shows the target path and the change`() {
        val rows = facts(
            "Write",
            JSONObject().put("file_path", "C:\\notes\\todo.md").put("content", "buy milk"),
        )
        assertEquals("C:\\notes\\todo.md", rows.first { it.first == "File" }.second)
        assertEquals("buy milk", rows.first { it.first == "Change" }.second)
    }

    @Test
    fun `email send shows recipient and subject`() {
        val rows = facts(
            "mcp__botbuddy-gmail__send",
            JSONObject().put("to", "owner@example.com").put("subject", "Lunch"),
            )
        assertEquals("owner@example.com", rows.first { it.first == "To" }.second)
        assertEquals("Lunch", rows.first { it.first == "Subject" }.second)
    }

    @Test
    fun `draft family resolves through the server segment`() {
        val rows = facts(
            "mcp__botbuddy-gmail__create_draft",
            JSONObject().put("to", "a@b.co").put("subject", "Draft"),
        )
        assertEquals("a@b.co", rows.first { it.first == "To" }.second)
    }

    @Test
    fun `calendar event shows title and start time`() {
        val rows = facts(
            "mcp__botbuddy-calendar__create_event",
            JSONObject().put("summary", "Dentist").put("start", "2026-12-07T09:00:00Z"),
        )
        assertEquals("Dentist", rows.first { it.first == "Event" }.second)
        assertEquals("2026-12-07T09:00:00Z", rows.first { it.first == "Starts" }.second)
    }

    @Test
    fun `payment shows merchant amount and card`() {
        val rows = facts(
            "mcp__botbuddy-browser__pay_with_saved_card",
            JSONObject()
                .put("merchant", "Boozt")
                .put("amount_text", "45,90 €")
                .put("card_id", "visa-personal"),
        )
        assertEquals("Boozt", rows.first { it.first == "Merchant" }.second)
        assertEquals("45,90 €", rows.first { it.first == "Amount" }.second)
        assertEquals("visa-personal", rows.first { it.first == "Card" }.second)
    }

    @Test
    fun `saved login shows the site host, not the raw url`() {
        val rows = facts(
            "mcp__botbuddy-browser__autofill_login",
            JSONObject().put("url", "https://www.shop.example.com/login"),
        )
        assertEquals("shop.example.com", rows.first { it.first == "Site" }.second)
    }

    @Test
    fun `desktop typing shows the text that would be typed`() {
        val rows = facts(
            "mcp__botbuddy-desktop__type",
            JSONObject().put("text", "Hello world"),
        )
        assertEquals("Hello world", rows.first { it.first == "Text" }.second)
    }

    @Test
    fun `office operation shows the command and the document`() {
        val rows = facts(
            "mcp__wordcraft__run_command",
            JSONObject().put("command", "append_paragraph").put("file_path", "C:\\Office\\report.docx"),
        )
        assertEquals("append_paragraph", rows.first { it.first == "Operation" }.second)
        assertEquals("C:\\Office\\report.docx", rows.first { it.first == "File" }.second)
    }

    @Test
    fun `delete family shows the target`() {
        val rows = facts(
            "mcp__botbuddy-tasks__delete_task",
            JSONObject().put("id", "tsk_123"),
        )
        assertEquals("tsk_123", rows.first { it.first == "Target" }.second)
    }

    @Test
    fun `unknown tool falls back to the first four flat arguments`() {
        val rows = facts(
            "mystery_tool",
            JSONObject()
                .put("alpha", "1")
                .put("beta", "2")
                .put("gamma", "3")
                .put("delta", "4")
                .put("epsilon", "5"),
        )
        assertEquals(4, rows.size)
        // Keys read sorted (org.json's own order is unspecified): the alphabetical first
        // four of these five, so the card is stable across reads.
        assertEquals(
            listOf("alpha" to "1", "beta" to "2", "delta" to "4", "epsilon" to "5"),
            rows,
        )
        assertFalse(rows.any { it.first == "gamma" })
    }

    @Test
    fun `fallback skips nested objects and arrays`() {
        val rows = fallbackFacts(
            JSONObject()
                .put("nested", JSONObject().put("x", 1))
                .put("list", org.json.JSONArray(listOf("a")))
                .put("plain", "visible"),
        )
        assertEquals(listOf("plain" to "visible"), rows)
    }

    @Test
    fun `unparsable json yields no rows rather than crashing`() {
        assertTrue(factsFor("Bash", "not json {").isEmpty())
        assertTrue(factsFor("Bash", "").isEmpty())
    }

    @Test
    fun `json null values are skipped, never the string null`() {
        val args = JSONObject().put("command", JSONObject.NULL).put("cmd", "dir")
        val rows = facts("Bash", args)
        assertEquals(listOf("Command" to "dir"), rows)
    }

    @Test
    fun `long values are truncated for the card row`() {
        val long = "x".repeat(500)
        val rows = facts("Bash", JSONObject().put("command", long))
        assertTrue(rows[0].second.length < 500)
    }

    @Test
    fun `class in words never shows the code`() {
        assertEquals("Payment", classInWords("A5"))
        assertEquals("Delete or security change", classInWords("A4"))
        assertEquals("Send or publish", classInWords("A3"))
        assertEquals("Everyday action", classInWords("A2"))
        assertEquals("Everyday action", classInWords("A0"))
        assertEquals("Everyday action", classInWords(""))
    }

    @Test
    fun `high stakes covers payments and deletes only`() {
        assertTrue(isHighStakes("A5"))
        assertTrue(isHighStakes("A4"))
        assertFalse(isHighStakes("A3"))
        assertFalse(isHighStakes("A1"))
    }

    // ---- APPR-09 / APPR-10: the 80-second window and the expiry clock ----

    @Test
    fun `status line says waiting inside the host's 80-second window`() {
        val now = System.currentTimeMillis()
        val line = approvalStatusLine(java.time.Instant.ofEpochMilli(now - 10_000L).toString(), now)
        assertEquals("Buddy pauses here until you decide.", line)
    }

    @Test
    fun `status line flips to the paused wording after the window`() {
        val now = System.currentTimeMillis()
        val line = approvalStatusLine(java.time.Instant.ofEpochMilli(now - HOST_WAIT_MS - 1_000L).toString(), now)
        assertEquals("Buddy paused here. Approve and it continues automatically.", line)
    }

    @Test
    fun `unparsable created-at reads as just-asked, not paused`() {
        assertEquals("Buddy pauses here until you decide.", approvalStatusLine("garbage", Long.MAX_VALUE / 2))
    }

    @Test
    fun `expiry countdown formats and goes urgent under five minutes`() {
        val now = System.currentTimeMillis()
        val soon = java.time.Instant.ofEpochMilli(now + 4 * 60_000L).toString()
        val late = java.time.Instant.ofEpochMilli(now + 90 * 60_000L).toString()
        assertEquals("expires in 4m", expiryLine(soon, now))
        assertTrue(expiryUrgent(soon, now))
        assertEquals("expires in 1h 30m", expiryLine(late, now))
        assertFalse(expiryUrgent(late, now))
        assertEquals(0L, expiryRemainingMs(java.time.Instant.ofEpochMilli(now - 1).toString(), now))
    }

    @Test
    fun `no expiry clock reads as waits-for-you`() {
        assertTrue(expiryLine("", 0L) == null)
        assertTrue(expiryLine("not a date", 0L) == null)
        assertFalse(expiryUrgent("", 0L))
    }

    @Test
    fun `expired cards read as expiring now`() {
        val now = System.currentTimeMillis()
        assertEquals("expires now", expiryLine(java.time.Instant.ofEpochMilli(now - 60_000L).toString(), now))
    }
}
