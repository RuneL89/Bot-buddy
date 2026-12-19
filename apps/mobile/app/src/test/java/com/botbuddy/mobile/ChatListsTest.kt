package com.botbuddy.mobile

import com.botbuddy.mobile.data.SessionUi
import com.botbuddy.mobile.data.defaultEffort
import com.botbuddy.mobile.data.effortAt
import com.botbuddy.mobile.data.effortForRef
import com.botbuddy.mobile.data.effortIndex
import com.botbuddy.mobile.data.effortLabel
import com.botbuddy.mobile.data.filterModelOptions
import com.botbuddy.mobile.data.filterSessions
import com.botbuddy.mobile.data.groupModelOptions
import com.botbuddy.mobile.data.groupSessionsByDate
import com.botbuddy.mobile.data.modelDisplayLabel
import com.botbuddy.mobile.data.normalizeEffort
import com.botbuddy.mobile.data.parseModelCatalog
import com.botbuddy.mobile.data.parseModelOptions
import com.botbuddy.mobile.data.resolveInitialModelRef
import com.botbuddy.mobile.data.sessionRelativeTime
import com.botbuddy.mobile.data.splitModelRef
import com.botbuddy.mobile.data.withEffort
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
        {"globalDefault":"deepseek/deepseek-flash","currentDefault":"openrouter/vendor/sonnet",
         "providers":[
          {"id":"deepseek","label":"DeepSeek","enabled":true,"models":[
            {"id":"deepseek-chat","label":"DeepSeek Chat"},
            {"id":"deepseek-flash","label":"DeepSeek Flash","reasoningLevels":["disabled","low","high","max"]}]},
          {"id":"meta","label":"Meta","enabled":true,"models":[
            {"id":"muse-spark-1.3-contributor","label":"Muse Spark","reasoningLevels":["minimal","low","medium","high","xhigh"]}]},
          {"id":"openrouter","label":"OpenRouter","enabled":true,"models":[
            {"id":"vendor/sonnet","label":""}]},
          {"id":"disabled","label":"Disabled Co","enabled":false,"models":[{"id":"x","label":"X"}]}
        ]}
    """.trimIndent()

    private val deepseekLevels = listOf("disabled", "low", "high", "max")
    private val metaLevels = listOf("minimal", "low", "medium", "high", "xhigh")

    @Test
    fun `inventory parses one row per model with model-specific effort levels`() {
        val catalog = parseModelCatalog(inventory)
        // 2 DeepSeek + 1 Meta + 1 vendor row; disabled contributes none.
        assertEquals(4, catalog.models.size)
        assertEquals("DeepSeek · DeepSeek Chat", catalog.models[0].label)
        assertEquals(emptyList<String>(), catalog.models[0].reasoningLevels)
        assertEquals("deepseek/deepseek-flash", catalog.models[1].ref)
        assertEquals("DeepSeek · DeepSeek Flash", catalog.models[1].label)
        assertEquals(deepseekLevels, catalog.models[1].reasoningLevels)
        assertEquals(metaLevels, catalog.models[2].reasoningLevels)
        // Vendor-prefixed ids show the distinguishing part only.
        assertEquals("OpenRouter · sonnet", catalog.models[3].label)
        assertEquals(emptyList<String>(), catalog.models[3].reasoningLevels)
        assertEquals("deepseek/deepseek-flash", catalog.globalDefault)
        assertEquals("openrouter/vendor/sonnet", catalog.currentDefault)
        assertTrue(catalog.models.none { it.ref.isBlank() || it.label.contains("automatic", ignoreCase = true) })
    }

    @Test
    fun `model search filters by ref label and provider`() {
        val options = parseModelOptions(inventory)
        assertEquals(1, filterModelOptions(options, "flash").size)
        // Both DeepSeek rows match by ref and provider label.
        assertEquals(2, filterModelOptions(options, "deepseek").size)
        assertEquals(1, filterModelOptions(options, "sonnet").size)
        assertEquals(4, filterModelOptions(options, "").size)
    }

    @Test
    fun `model groups keep provider order`() {
        val groups = groupModelOptions(parseModelOptions(inventory))
        assertEquals(listOf("DeepSeek", "Meta", "OpenRouter"), groups.map { it.first })
        assertEquals(2, groups[0].second.size)
        assertEquals(1, groups[1].second.size)
        assertEquals(1, groups[2].second.size)
    }

    @Test
    fun `model option keeps the exact base ref format the host expects`() {
        val options = parseModelOptions(inventory)
        assertEquals(
            listOf(
                "deepseek/deepseek-chat",
                "deepseek/deepseek-flash",
                "meta/muse-spark-1.3-contributor",
                "openrouter/vendor/sonnet",
            ),
            options.map { it.ref },
        )
    }

    @Test
    fun `effort labels and defaults follow the model supported values`() {
        assertEquals("Off", effortLabel("disabled"))
        assertEquals("Minimal", effortLabel("minimal"))
        assertEquals("High", effortLabel("high"))
        assertEquals("Extra High", effortLabel("xhigh"))
        assertEquals("Max", effortLabel("max"))
        assertEquals("On", effortLabel("enabled"))
        assertEquals("high", defaultEffort(deepseekLevels))
        assertEquals("high", defaultEffort(metaLevels))
        assertEquals("high", defaultEffort(listOf("low", "high", "max")))
        // Unsupported Medium repairs to High when High exists; Meta supports Medium.
        assertEquals("high", normalizeEffort("medium", deepseekLevels))
        assertEquals("medium", normalizeEffort("medium", metaLevels))
        assertEquals("max", normalizeEffort("max", deepseekLevels))
        assertEquals("", normalizeEffort("high", emptyList()))
        assertEquals("high", effortForRef("deepseek/deepseek-flash\$bogus", deepseekLevels))
        assertEquals("xhigh", effortForRef("meta/muse-spark-1.3-contributor\$xhigh", metaLevels))
        assertEquals("", effortForRef("deepseek/deepseek-chat\$high", emptyList()))
        assertEquals(2, effortIndex("high", deepseekLevels))
        assertEquals("disabled", effortAt(-4, deepseekLevels))
        assertEquals("max", effortAt(99, deepseekLevels))
        assertEquals("", effortAt(0, emptyList()))
    }

    @Test
    fun `model ref split and join preserve the base and model specific effort`() {
        assertEquals("deepseek/deepseek-flash", splitModelRef("deepseek/deepseek-flash\$medium").baseRef)
        assertEquals("medium", splitModelRef("deepseek/deepseek-flash\$medium").effort)
        assertEquals("deepseek/deepseek-flash", splitModelRef("deepseek/deepseek-flash").baseRef)
        assertEquals(null, splitModelRef("deepseek/deepseek-flash").effort)
        assertEquals("deepseek/deepseek-flash\$max", withEffort("deepseek/deepseek-flash", "max", deepseekLevels))
        assertEquals("deepseek/deepseek-flash\$high", withEffort("deepseek/deepseek-flash\$low", "high", deepseekLevels))
        // A model without effort levels never carries a suffix.
        assertEquals("deepseek/deepseek-chat", withEffort("deepseek/deepseek-chat\$high", "high", emptyList()))
        assertEquals("", withEffort("", "high", deepseekLevels))
    }

    @Test
    fun `initial model normalizes a legacy effort and falls back concretely`() {
        val catalog = parseModelCatalog(inventory)
        assertEquals(
            "deepseek/deepseek-flash\$low",
            resolveInitialModelRef(catalog, "deepseek/deepseek-flash\$low"),
        )
        // Legacy 1.7.0 saved Medium for DeepSeek: repair to a value ZCode accepts.
        assertEquals(
            "deepseek/deepseek-flash\$high",
            resolveInitialModelRef(catalog, "deepseek/deepseek-flash\$medium"),
        )
        assertEquals("deepseek/deepseek-flash\$high", resolveInitialModelRef(catalog, "deepseek/deepseek-flash"))
        // A model without levels loses any stale suffix.
        assertEquals("deepseek/deepseek-chat", resolveInitialModelRef(catalog, "deepseek/deepseek-chat\$high"))
        // Saved ref no longer in the inventory falls back to globalDefault, then currentDefault.
        assertEquals("deepseek/deepseek-flash\$high", resolveInitialModelRef(catalog, "gone/model\$low"))
        assertEquals(
            "openrouter/vendor/sonnet",
            resolveInitialModelRef(catalog.copy(globalDefault = ""), "gone/model\$low"),
        )
        val noDefaults = catalog.copy(globalDefault = "", currentDefault = "")
        assertEquals("deepseek/deepseek-chat", resolveInitialModelRef(noDefaults, ""))
        // No catalog yet still keeps a concrete saved choice for offline sends.
        assertEquals(
            "deepseek/deepseek-flash\$max",
            resolveInitialModelRef(com.botbuddy.mobile.data.ModelCatalog(emptyList()), "deepseek/deepseek-flash\$max"),
        )
        assertEquals("", resolveInitialModelRef(com.botbuddy.mobile.data.ModelCatalog(emptyList()), ""))
    }

    @Test
    fun `chip label uses the model-specific effort and omits effort for plain models`() {
        val models = parseModelOptions(inventory)
        assertEquals("DeepSeek · DeepSeek Flash · High", modelDisplayLabel(models, "deepseek/deepseek-flash"))
        assertEquals("DeepSeek · DeepSeek Flash · Max", modelDisplayLabel(models, "deepseek/deepseek-flash\$max"))
        assertEquals("Meta · Muse Spark · Extra High", modelDisplayLabel(models, "meta/muse-spark-1.3-contributor\$xhigh"))
        assertEquals("DeepSeek · DeepSeek Chat", modelDisplayLabel(models, "deepseek/deepseek-chat"))
        assertEquals("Choose model", modelDisplayLabel(models, ""))
    }
}
