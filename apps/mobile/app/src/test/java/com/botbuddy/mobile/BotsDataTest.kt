package com.botbuddy.mobile

import com.botbuddy.mobile.data.BotLastChatUi
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.TasksTask
import com.botbuddy.mobile.data.botStatusLabel
import com.botbuddy.mobile.data.filterAndSortBots
import com.botbuddy.mobile.data.filterRoutinesByBot
import com.botbuddy.mobile.data.filterTasksByBot
import com.botbuddy.mobile.data.formatLastChatMeta
import com.botbuddy.mobile.data.parseBotDetail
import com.botbuddy.mobile.data.parseBotFiles
import com.botbuddy.mobile.data.parseBotSummaries
import com.botbuddy.mobile.data.parseWizardProposal
import com.botbuddy.mobile.data.parseWizardQuestions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/**
 * Pure-JVM unit suite for multi-bot data models, parsers, sorting/filtering,
 * last-chat metadata formatting, wizard proposals, workspace files, and store state
 * (docs/MULTI_BOT_PLAN.md §7, MB-2).
 */
class BotsDataTest {

    private fun sampleBot(
        id: String,
        slug: String = id,
        name: String = id,
        tagline: String = "",
        isPrimary: Boolean = false,
        createdAt: String = "2026-12-01T10:00:00Z",
        lastChat: BotLastChatUi? = null,
        status: String = "idle",
        pendingCount: Int = 0,
    ) = BotSummaryUi(
        id = id,
        slug = slug,
        name = name,
        tagline = tagline,
        model = "deepseek/deepseek-chat",
        isPrimary = isPrimary,
        hasAvatar = !isPrimary,
        avatarUpdatedAt = if (isPrimary) "" else "2026-12-10T10:00:00Z",
        createdAt = createdAt,
        lastChat = lastChat,
        status = status,
        pendingCount = pendingCount,
    )

    @Test
    fun `parseBotSummaries parses primary and specialists with null safety`() {
        val body = """
            [
              {
                "id": "b-primary",
                "slug": "primary",
                "name": "Bot Buddy",
                "tagline": null,
                "model": null,
                "is_primary": 1,
                "isPrimary": true,
                "hasAvatar": false,
                "avatarUpdatedAt": null,
                "created_at": "2026-11-25T09:00:00Z",
                "lastChat": {
                  "sessionId": "s-1",
                  "title": "Morning check",
                  "messageCount": 6,
                  "lastActiveAt": "2026-12-13T08:00:00Z"
                },
                "status": "working",
                "pendingCount": 0
              },
              {
                "id": "b-tax",
                "slug": "tax-coach",
                "name": "Tax Coach",
                "tagline": "Receipts & quarterly prep",
                "model": "anthropic/claude-sonnet-4",
                "is_primary": 0,
                "isPrimary": false,
                "hasAvatar": true,
                "avatarUpdatedAt": "2026-12-12T14:20:00Z",
                "created_at": "2026-12-10T10:00:00Z",
                "lastChat": null,
                "status": "needs_you",
                "pendingCount": 2
              }
            ]
        """.trimIndent()

        val list = parseBotSummaries(body)
        assertEquals(2, list.size)

        val primary = list[0]
        assertEquals("b-primary", primary.id)
        assertTrue(primary.isPrimary)
        assertEquals("Your all-purpose teammate", primary.tagline)
        assertEquals("", primary.model)
        assertEquals("", primary.avatarUpdatedAt)
        assertFalse(primary.hasAvatar)
        assertEquals("working", primary.status)
        assertEquals("s-1", primary.lastChat?.sessionId)
        assertEquals(6, primary.lastChat?.messageCount)

        val specialist = list[1]
        assertEquals("b-tax", specialist.id)
        assertFalse(specialist.isPrimary)
        assertEquals("Receipts & quarterly prep", specialist.tagline)
        assertEquals("anthropic/claude-sonnet-4", specialist.model)
        assertTrue(specialist.hasAvatar)
        assertEquals("2026-12-12T14:20:00Z", specialist.avatarUpdatedAt)
        assertNull(specialist.lastChat)
        assertEquals("needs_you", specialist.status)
        assertEquals(2, specialist.pendingCount)
    }

    @Test
    fun `parseBotSummaries tolerates malformed json and skips id-less entries`() {
        assertEquals(emptyList<BotSummaryUi>(), parseBotSummaries("not json"))
        assertEquals(emptyList<BotSummaryUi>(), parseBotSummaries("""[{"name":"Ghost"}]"""))
    }

    @Test
    fun `filterAndSortBots pins primary first and sorts specialists by activity desc`() {
        val primary = sampleBot(
            id = "primary",
            slug = "primary",
            name = "Bot Buddy",
            isPrimary = true,
            createdAt = "2026-11-01T00:00:00Z",
            lastChat = BotLastChatUi("s0", "Old", 2, "2026-12-01T00:00:00Z"),
        )
        val quietOld = sampleBot(
            id = "old",
            name = "Archive Bot",
            createdAt = "2026-12-02T00:00:00Z",
            lastChat = null,
        )
        val freshlyCreated = sampleBot(
            id = "new-no-chat",
            name = "Fresh Bot",
            createdAt = "2026-12-12T00:00:00Z",
            lastChat = null,
        )
        val busiest = sampleBot(
            id = "busy",
            name = "Travel Bot",
            createdAt = "2026-12-03T00:00:00Z",
            lastChat = BotLastChatUi("s1", "Tokyo trip", 14, "2026-12-13T11:30:00Z"),
        )

        val sorted = filterAndSortBots(listOf(quietOld, busiest, primary, freshlyCreated))
        assertEquals(listOf("primary", "busy", "new-no-chat", "old"), sorted.map { it.id })
    }

    @Test
    fun `filterAndSortBots filters case-insensitively by name tagline slug and last chat title`() {
        val bots = listOf(
            sampleBot(id = "p", slug = "primary", name = "Bot Buddy", tagline = "All-purpose", isPrimary = true),
            sampleBot(id = "tax", slug = "tax-helper", name = "Tax Coach", tagline = "Quarterly filings"),
            sampleBot(
                id = "trip",
                slug = "wander",
                name = "Trip Planner",
                tagline = "Flights and hotels",
                lastChat = BotLastChatUi("s9", "Kyoto itinerary", 8, "2026-12-13T09:00:00Z"),
            ),
        )

        assertEquals(listOf("tax"), filterAndSortBots(bots, "QUARTERLY").map { it.id })
        assertEquals(listOf("tax"), filterAndSortBots(bots, "tax-helper").map { it.id })
        assertEquals(listOf("trip"), filterAndSortBots(bots, "kyoto").map { it.id })
        assertEquals(3, filterAndSortBots(bots, "   ").size)
    }

    @Test
    fun `formatLastChatMeta renders no chats fallback and chat title count and relative time`() {
        val nowMs = Instant.parse("2026-12-13T12:00:00Z").toEpochMilli()
        assertEquals("No chats yet", formatLastChatMeta(null, nowMs, ZoneOffset.UTC, Locale.US))

        val oneMsg = BotLastChatUi("s1", "Invoice review", 1, "2026-12-13T11:55:00Z")
        assertEquals("Invoice review · 1 message · 5 min", formatLastChatMeta(oneMsg, nowMs, ZoneOffset.UTC, Locale.US))

        val manyMsgs = BotLastChatUi("s2", "", 12, "2026-12-13T10:00:00Z")
        assertEquals("Untitled chat · 12 messages · 2 h", formatLastChatMeta(manyMsgs, nowMs, ZoneOffset.UTC, Locale.US))
    }

    @Test
    fun `parseBotDetail parses markdown docs and disabled tools`() {
        val body = """
            {
              "id": "b-2",
              "slug": "editor",
              "name": "Copy Editor",
              "tagline": "Sharp prose",
              "model": "openai/gpt-5",
              "isPrimary": false,
              "hasAvatar": true,
              "avatarUpdatedAt": "2026-12-13T07:00:00Z",
              "created_at": "2026-12-12T00:00:00Z",
              "personalityMd": "# Voice\nConcise.",
              "purposeMd": "# Mission\nEdit drafts.",
              "disabledTools": ["mcp__botbuddy-gmail", "mcp__rea"]
            }
        """.trimIndent()

        val detail = parseBotDetail(body)
        assertNotNull(detail)
        assertEquals("Copy Editor", detail!!.summary.name)
        assertEquals("# Voice\nConcise.", detail.personalityMd)
        assertEquals("# Mission\nEdit drafts.", detail.purposeMd)
        assertEquals(listOf("mcp__botbuddy-gmail", "mcp__rea"), detail.disabledTools)
    }

    @Test
    fun `parseWizardQuestions and parseWizardProposal handle wrapped response and strip A5 payment tools`() {
        val qBody = """{"questions":["What tone should it use?"," ","Which deliverables matter most?"],"model":"deepseek/deepseek-chat"}"""
        assertEquals(
            listOf("What tone should it use?", "Which deliverables matter most?"),
            parseWizardQuestions(qBody),
        )

        val draftBody = """
            {
              "proposal": {
                "name": "Chef Bot",
                "slug": "chef-bot",
                "tagline": "Weekly meal prep & grocery lists",
                "personalityMd": "# Chef Bot\nWarm and upbeat.",
                "purposeMd": "# Purpose\nPlan meals and export shopping PDFs to outputs/.",
                "recommendedDisabledTools": [
                  "mcp__rea",
                  "mcp__botbuddy-browser__pay_with_saved_card",
                  "mcp__shop__submit_payment",
                  "mcp__wordcraft"
                ],
                "mascotBrief": "Buddy wearing a white toque holding a wooden spoon"
              },
              "model": "deepseek/deepseek-chat"
            }
        """.trimIndent()

        val proposal = parseWizardProposal(draftBody)
        assertNotNull(proposal)
        assertEquals("Chef Bot", proposal!!.name)
        assertEquals("chef-bot", proposal.slug)
        assertEquals("Weekly meal prep & grocery lists", proposal.tagline)
        assertEquals("# Chef Bot\nWarm and upbeat.", proposal.personalityMd)
        assertEquals("# Purpose\nPlan meals and export shopping PDFs to outputs/.", proposal.purposeMd)
        assertEquals("Buddy wearing a white toque holding a wooden spoon", proposal.mascotBrief)
        // A5 payment tools must be stripped defensively (D-MB-7).
        assertEquals(listOf("mcp__rea", "mcp__wordcraft"), proposal.recommendedDisabledTools)
    }

    @Test
    fun `parseBotFiles supports wrapped and bare arrays and ignores incomplete rows`() {
        val wrapped = """
            {
              "workspacePath": "C:\\Users\\atavi\\Documents\\Bot Buddy\\Bots\\chef-bot",
              "files": [
                {"folder": "files", "name": "pantry.csv", "relativePath": "files/pantry.csv", "size": 1024, "mtime": "2026-12-13T08:00:00Z"},
                {"folder": "outputs", "name": "menu.pdf", "size": 45000, "mtime": "2026-12-13T09:00:00Z"},
                {"folder": "files", "name": ""}
              ]
            }
        """.trimIndent()

        val parsed = parseBotFiles(wrapped)
        assertEquals(2, parsed.size)
        assertEquals("files", parsed[0].folder)
        assertEquals("pantry.csv", parsed[0].name)
        assertEquals("files/pantry.csv", parsed[0].relativePath)
        assertEquals(1024L, parsed[0].size)
        assertEquals("outputs/menu.pdf", parsed[1].relativePath)
        assertEquals(45000L, parsed[1].size)

        val bare = """[{"folder":"outputs","name":"plan.md","size":200,"mtime":"2026-12-13T10:00:00Z"}]"""
        assertEquals(1, parseBotFiles(bare).size)
    }

    @Test
    fun `BotsStore resolves active bot and re-resolves immediately when active bot is deleted`() {
        val store = BotsStore()
        val persisted = mutableListOf<String>()
        store.onActiveBotChanged = { persisted.add(it) }
        store.load(
            """
            [
              {"id":"b1","slug":"primary","name":"Bot Buddy","isPrimary":true,"created_at":"2026-11-01T00:00:00Z"},
              {"id":"b2","slug":"coach","name":"Coach","isPrimary":false,"created_at":"2026-12-01T00:00:00Z"},
              {"id":"b3","slug":"chef","name":"Chef","isPrimary":false,"created_at":"2026-12-02T00:00:00Z"}
            ]
            """.trimIndent(),
        )
        assertTrue(store.loaded.value)
        assertEquals("b1", store.activeBotId.value)
        assertEquals("Bot Buddy", store.primaryBot()?.name)
        assertEquals("Coach", store.botById("b2")?.name)

        // Switching to specialist b2 then deleting non-active b3 keeps b2 active.
        store.setActiveBotId("b2")
        assertEquals("b2", store.activeBotId.value)
        store.onBotDeleted("b3")
        assertEquals("b2", store.activeBotId.value)

        // Deleting the ACTIVE specialist immediately re-resolves activeBotId to primary b1 and persists it.
        store.onBotDeleted("b2")
        assertEquals(1, store.bots.value.size)
        assertNull(store.botById("b2"))
        assertEquals("b1", store.activeBotId.value)
        assertEquals("b1", persisted.last())
    }

    @Test
    fun `BotsStore refreshWith coalesces overlapping concurrent refreshes into a single fetch`() {
        val store = BotsStore()
        val fetchCount = java.util.concurrent.atomic.AtomicInteger(0)
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val body = """[{"id":"b1","slug":"primary","name":"Bot Buddy","isPrimary":true,"created_at":"2026-11-01T00:00:00Z"}]"""

        var firstResult: List<BotSummaryUi>? = null
        var secondResult: List<BotSummaryUi>? = null
        val t1 = Thread {
            firstResult = store.refreshWith {
                fetchCount.incrementAndGet()
                started.countDown()
                release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                body
            }
        }
        val t2 = Thread {
            started.await(5, java.util.concurrent.TimeUnit.SECONDS)
            secondResult = store.refreshWith {
                fetchCount.incrementAndGet()
                body
            }
        }
        t1.start()
        t2.start()
        // Wait until t1 is inside fetch, then let t2 join the in-flight refresh before releasing.
        assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
        Thread.sleep(60)
        release.countDown()
        t1.join(5_000)
        t2.join(5_000)

        assertEquals(1, fetchCount.get())
        assertEquals(listOf("b1"), firstResult?.map { it.id })
        assertEquals(listOf("b1"), secondResult?.map { it.id })
    }

    @Test
    fun `botStatusLabel and filterTasksByBot work cleanly`() {
        assertEquals("", botStatusLabel("idle", 0))
        assertEquals("Working", botStatusLabel("working", 0))
        assertEquals("Needs you (2)", botStatusLabel("needs_you", 2))
        assertEquals("Needs you (1)", botStatusLabel("idle", 1))

        val tasks = listOf(
            TasksTask("t1", "A", "", "running", "chat", "s1", "", 100L, 100L, botId = "b1", botName = "Bot Buddy"),
            TasksTask("t2", "B", "", "done", "routine", "s2", "", 200L, 200L, botId = "b2", botName = "Tax Coach"),
        )
        assertEquals(2, filterTasksByBot(tasks, "").size)
        assertEquals(listOf("t2"), filterTasksByBot(tasks, "b2").map { it.id })
    }

    @Test
    fun `filterRoutinesByBot keeps only the selected bot's routines`() {
        val routines = listOf(
            JSONObject().put("id", "r1").put("bot_id", "b1").put("name", "Briefing"),
            JSONObject().put("id", "r2").put("bot_id", "b2").put("name", "Weekly review"),
            JSONObject().put("id", "r3").put("bot_id", "b2").put("name", "Food check-in"),
        )
        // Blank botId = bots not loaded yet (or single-bot setup): show every row.
        assertEquals(listOf("r1", "r2", "r3"), filterRoutinesByBot(routines, "").map { it.optString("id") })
        // A selected bot chip shows only that bot's routines.
        assertEquals(listOf("r2", "r3"), filterRoutinesByBot(routines, "b2").map { it.optString("id") })
        assertEquals(listOf("r1"), filterRoutinesByBot(routines, "b1").map { it.optString("id") })
        assertTrue(filterRoutinesByBot(routines, "b9").isEmpty())
    }
}
