package com.botbuddy.mobile

import com.botbuddy.mobile.data.ModelOption
import com.botbuddy.mobile.data.SessionUi
import com.botbuddy.mobile.data.filterModelOptions
import com.botbuddy.mobile.data.filterSessions
import com.botbuddy.mobile.data.groupModelOptions
import com.botbuddy.mobile.data.groupSessionsByDate
import com.botbuddy.mobile.data.parseModelOptions
import com.botbuddy.mobile.data.sessionRelativeTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Sprint 5 pure list logic (R1-04/R1-05): the chats drawer's date buckets and search,
 * and the model sheet's search + provider grouping. Times are pinned to a fixed zone
 * and "now" so the buckets are deterministic.
 */
class ChatListsTest {

    private val zone = ZoneId.of("Europe/Helsinki")

    // 2026-12-05 12:00:00Z (14:00 Helsinki) — a Friday.
    private val nowMs = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()

    private fun session(id: String, title: String, iso: String) = SessionUi(id, title, iso)

    @Test
    fun `sessions group into Today Yesterday This week Older`() {
        val sessions = listOf(
            session("a", "this morning", "2026-12-05T09:00:00Z"),
            session("b", "yesterday", "2026-12-04T09:00:00Z"),
            session("c", "three days ago", "2026-12-02T09:00:00Z"),
            session("d", "two weeks ago", "2026-11-20T09:00:00Z"),
            session("e", "no timestamp", ""),
        )
        val groups = groupSessionsByDate(sessions, nowMs, zone)
        assertEquals(listOf("Today", "Yesterday", "This week", "Older"), groups.map { it.label })
        assertEquals(listOf("a"), groups[0].sessions.map { it.id })
        assertEquals(listOf("b"), groups[1].sessions.map { it.id })
        // 2026-12-02 is 3 days back — inside the rolling week, not Older.
        assertEquals(listOf("c"), groups[2].sessions.map { it.id })
        assertEquals(listOf("d", "e"), groups[3].sessions.map { it.id })
    }

    @Test
    fun `empty buckets drop out and order is preserved inside buckets`() {
        val sessions = listOf(
            session("a", "newest", "2026-12-05T10:00:00Z"),
            session("b", "also today", "2026-12-05T08:00:00Z"),
            session("c", "old", "2026-01-01T08:00:00Z"),
        )
        val groups = groupSessionsByDate(sessions, nowMs, zone)
        assertEquals(listOf("Today", "Older"), groups.map { it.label })
        // The host sorts newest-first; the bucket keeps that order.
        assertEquals(listOf("a", "b"), groups[0].sessions.map { it.id })
    }

    @Test
    fun `a future timestamp reads as Today`() {
        val groups = groupSessionsByDate(listOf(session("a", "clock skew", "2026-12-06T08:00:00Z")), nowMs, zone)
        assertEquals(listOf("Today"), groups.map { it.label })
    }

    @Test
    fun `drawer search filters by title case-insensitively`() {
        val sessions = listOf(
            session("s1", "Sweater shopping", ""),
            session("s2", "Word doc plan", ""),
        )
        assertEquals(listOf("s1"), filterSessions(sessions, "sweater").map { it.id })
        // Blank keeps everything.
        assertEquals(2, filterSessions(sessions, "  ").size)
    }

    @Test
    fun `relative time buckets match the drawer groups`() {
        assertEquals(true, sessionRelativeTime("2026-12-05T09:30:00Z", nowMs, zone).matches(Regex("\\d\\d:\\d\\d")))
        assertEquals("Yesterday", sessionRelativeTime("2026-12-04T09:30:00Z", nowMs, zone))
        assertEquals("Thu", sessionRelativeTime("2026-12-03T09:30:00Z", nowMs, zone))
        assertTrue(sessionRelativeTime("2026-11-20T09:30:00Z", nowMs, zone).contains("Nov"))
        assertEquals("", sessionRelativeTime("garbage", nowMs, zone))
    }

    // ---------- Model sheet (R1-04) ----------

    private val inventory = """
        {"providers":[
          {"id":"deepseek","label":"DeepSeek","enabled":true,"models":[
            {"id":"deepseek-chat","label":"DeepSeek Chat"},
            {"id":"deepseek-reasoner","label":"DeepSeek Reasoner","reasoningLevels":["medium","high"]}]},
          {"id":"openrouter","label":"OpenRouter","enabled":true,"models":[
            {"id":"vendor/sonnet","label":""}]},
          {"id":"disabled","label":"Disabled Co","enabled":false,"models":[{"id":"x","label":"X"}]}
        ]}
    """.trimIndent()

    @Test
    fun `inventory parses into provider rows with reasoning levels`() {
        val options = parseModelOptions(inventory)
        // 1 flat + 2 reasoning levels + 1 vendor row = 4; the disabled provider contributes none.
        assertEquals(4, options.size)
        assertEquals("DeepSeek · DeepSeek Chat", options[0].label)
        assertEquals("deepseek/deepseek-reasoner\$high", options[2].ref)
        assertEquals("DeepSeek · DeepSeek Reasoner (high)", options[2].label)
        // Vendor-prefixed ids show the distinguishing part only.
        assertEquals("OpenRouter · sonnet", options[3].label)
    }

    @Test
    fun `model search filters by ref label and provider`() {
        val options = parseModelOptions(inventory)
        assertEquals(2, filterModelOptions(options, "reasoner").size)
        // All three DeepSeek rows match by ref and provider label.
        assertEquals(3, filterModelOptions(options, "deepseek").size)
        assertEquals(1, filterModelOptions(options, "sonnet").size)
        assertEquals(4, filterModelOptions(options, "").size)
    }

    @Test
    fun `model groups keep provider order`() {
        val groups = groupModelOptions(parseModelOptions(inventory))
        assertEquals(listOf("DeepSeek", "OpenRouter"), groups.map { it.first })
        assertEquals(3, groups[0].second.size)
        assertEquals(1, groups[1].second.size)
    }

    @Test
    fun `model option keeps the exact ref format the host expects`() {
        val options = parseModelOptions(inventory)
        assertEquals(listOf("deepseek/deepseek-chat", "deepseek/deepseek-reasoner\$medium", "deepseek/deepseek-reasoner\$high", "openrouter/vendor/sonnet"), options.map { it.ref })
    }
}
