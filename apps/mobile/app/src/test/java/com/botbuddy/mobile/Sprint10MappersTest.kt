package com.botbuddy.mobile

import com.botbuddy.mobile.data.ActivityStatus
import com.botbuddy.mobile.data.ActivityUi
import com.botbuddy.mobile.data.FolderChoice
import com.botbuddy.mobile.data.activityPhrase
import com.botbuddy.mobile.data.activityRawJson
import com.botbuddy.mobile.data.activityRelativeTime
import com.botbuddy.mobile.data.groupActivityByRun
import com.botbuddy.mobile.data.lastAssistantBriefing
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.parseFolders
import com.botbuddy.mobile.data.parseRoutineSpec
import com.botbuddy.mobile.data.resolveActiveBotId
import com.botbuddy.mobile.data.routineRunLine
import com.botbuddy.mobile.data.routineScheduleText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

/**
 * Sprint 10 pure mappers (R3-03/R3-04/R3-05/R3-07): activity grouping + phrases,
 * routine schedule/briefing helpers, the /folders shapes, and the bot-switcher id
 * resolution. These pin the exact strings the UI renders.
 */
class Sprint10MappersTest {

    // ---------- activity grouping (R3-03, TASK-01/05/07) ----------

    private fun toolRow(ts: String, runId: String, tool: String, args: String) =
        ActivityUi(ts = ts, kind = "tool", title = "Tool: $tool", detail = args.take(160), ok = true, file = "", runId = runId, tool = tool, args = args)

    private fun resultRow(ts: String, runId: String, tool: String, ok: Boolean, summary: String) =
        ActivityUi(ts = ts, kind = if (ok) "result" else "error", title = "Result: $tool", detail = summary, ok = ok, file = "", runId = runId, tool = tool)

    @Test
    fun toolRowsSpeakTheRunCardPhraseVocabulary() {
        assertEquals(
            "Running a command",
            activityPhrase(toolRow("2026-12-05T10:00:00Z", "run_1", "mcp__botbuddy-shell__run_command", """{"command":"ls"}""")),
        )
        assertEquals(
            "Reading the page",
            activityPhrase(toolRow("2026-12-05T10:00:00Z", "run_1", "mcp__botbuddy-browser__read_page", "{}")),
        )
        // Never the audit-era "Tool: mcp__…raw" row.
        assertTrue(activityPhrase(toolRow("2026-12-05T10:00:00Z", "run_1", "bash", "{}")).startsWith("Running"))
    }

    @Test
    fun resultsShowTheirSummaryAndFallbackToHumanisedName() {
        assertEquals(
            "Found 3 products",
            activityPhrase(resultRow("2026-12-05T10:00:05Z", "run_1", "search", true, "Found 3 products")),
        )
        assertEquals(
            "Read page",
            activityPhrase(resultRow("2026-12-05T10:00:05Z", "run_1", "mcp__botbuddy-browser__read_page", true, "")),
        )
    }

    @Test
    fun rowsGroupByRunNewestFirstAndPairTheirResults() {
        val run1 = "run_1"
        val items = listOf(
            resultRow("2026-12-05T10:00:05Z", run1, "search", true, "Found 3 products"),
            toolRow("2026-12-05T10:00:00Z", run1, "search", "{}"),
            resultRow("2026-12-05T10:05:05Z", "run_2", "run_command", false, "exit 1"),
            toolRow("2026-12-05T10:05:00Z", "run_2", "run_command", "{}"),
            ActivityUi(ts = "2026-12-05T10:06:00Z", kind = "approval", title = "Approval allowed: send", detail = "", ok = true, file = ""),
        )
        val groups = groupActivityByRun(items)
        // Two run groups + one standalone decision row, merged newest-first: the decision
        // (10:06) outranks run_2 (10:05) which outranks run_1 (10:00).
        assertEquals(3, groups.size)
        assertEquals(false, groups[0].isRun)
        assertTrue(groups[0].key.startsWith("row-"))
        assertTrue(groups[1].key.endsWith("run_2"))
        assertTrue(groups[2].key.endsWith("run_1"))

        // The paired use renders ✓ (not forever-⟳) with its 5 s duration, newest entry first.
        val run1Group = groups.first { it.key.endsWith("run_1") }
        val glyphs = run1Group.entries.map { entry ->
            when (entry.status) {
                ActivityStatus.OK -> "✓"
                ActivityStatus.RUNNING -> "⟳"
                ActivityStatus.FAILED -> "✗"
            }
        }
        assertEquals(listOf("✓", "✓"), glyphs)
        // The duration rides on the tool call entry (the newest entry is its result).
        assertEquals(5000L, run1Group.entries.first { it.item.kind == "tool" }.durationMs)

        // The failed pair in run_2 shows ✗ twice (use + result both red).
        val run2Group = groups.first { it.key.endsWith("run_2") }
        assertTrue(run2Group.entries.all { it.status == ActivityStatus.FAILED })
        // An unpaired tool call (no result yet) stays ⟳.
        val openOnly = groupActivityByRun(listOf(toolRow("2026-12-05T10:00:00Z", "run_9", "search", "{}")))
        assertEquals(listOf("⟳"), openOnly.single().entries.map {
            when (it.status) {
                ActivityStatus.OK -> "✓"
                ActivityStatus.RUNNING -> "⟳"
                ActivityStatus.FAILED -> "✗"
            }
        })
    }

    @Test
    fun rawJsonIsTheFullArgsNotTheTruncatedDetail() {
        val args = """{"command":"${"x".repeat(200)}"}"""
        val row = toolRow("2026-12-05T10:00:00Z", "run_1", "run_command", args)
        assertTrue(activityRawJson(row).length > 160) // TASK-05: details hold the whole payload
        assertEquals(args, activityRawJson(row))
    }

    @Test
    fun relativeTimeSpeaksCoarseHumanBuckets() {
        val now = java.time.Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
        assertEquals("now", activityRelativeTime("2026-12-05T11:59:30Z", now, java.time.ZoneId.of("UTC")))
        assertEquals("4 min", activityRelativeTime("2026-12-05T11:56:00Z", now, java.time.ZoneId.of("UTC")))
        assertEquals("2 h", activityRelativeTime("2026-12-05T10:00:00Z", now, java.time.ZoneId.of("UTC")))
        assertEquals("", activityRelativeTime("not-a-date", now))
    }

    // ---------- routines v2 (R3-04, AUTO-01/02/03) ----------

    @Test
    fun routineScheduleReadsTheJoinedSpec() {
        val row = JSONObject()
            .put("name", "briefing")
            .put("trigger_kind", "cron")
            .put("spec_json", """{"cron":"0 8 * * *","timezone":"UTC","nextRunAt":"2026-12-05T08:00:00Z"}""")
        assertEquals("0 8 * * *", parseRoutineSpec(row).optText("cron"))
        assertEquals("UTC", parseRoutineSpec(row).optText("timezone"))
        val text = routineScheduleText(row, java.time.Instant.parse("2026-12-05T07:00:00Z").toEpochMilli(), java.time.ZoneId.of("UTC"))
        assertTrue(text.contains("cron 0 8 * * *"))
        assertTrue(text.contains("next"))
        // A corrupt spec degrades to an empty schedule line, never a crash.
        assertTrue(routineScheduleText(JSONObject().put("spec_json", "not json")).isEmpty())
    }

    @Test
    fun briefingIsTheLastRealAssistantMessage() {
        val messages = """
            [
              {"role":"system","content":"Routine: briefing"},
              {"role":"assistant","content":"Working on it…","pending":true},
              {"role":"assistant","content":"## Today\n* 2 meetings, no conflicts."},
              {"role":"assistant","content":"Drafted 2 replies.","pending":false}
            ]
        """.trimIndent()
        assertEquals("Drafted 2 replies.", lastAssistantBriefing(messages))
        assertEquals("", lastAssistantBriefing("[]"))
        assertEquals("", lastAssistantBriefing("broken"))
    }

    @Test
    fun runHistoryLinesAreHumanReadable() {
        val run = JSONObject()
            .put("id", "rr_1")
            .put("status", "done")
            .put("started_at", "2026-12-05T08:00:00Z")
            .put("summary", "Briefed: 2 meetings.\nSecond line")
        val line = routineRunLine(run, java.time.Instant.parse("2026-12-05T09:00:00Z").toEpochMilli(), java.time.ZoneId.of("UTC"))
        assertTrue(line.startsWith("✓ · done · 08:00") || line.startsWith("✓ · done"))
        assertTrue(line.contains("Briefed: 2 meetings."))
        assertFalseLike(line, "null")
    }

    private fun assertFalseLike(text: String, needle: String) {
        assertTrue("unexpected \"$needle\" in \"$text\"", !text.contains(needle))
    }

    // ---------- folders (R3-05, HW-3) ----------

    @Test
    fun rootCallParsesRootsAndRecents() {
        val body = """
            {"ok":true,
             "roots":[{"name":"Documents","path":"C:\\Users\\x\\Documents"}],
             "recent":[{"path":"C:\\proj\\demo","lastUsedAt":"2026-12-05T00:00:00Z"}]}
        """.trimIndent()
        val page = parseFolders(body)
        assertEquals(listOf(FolderChoice("Documents", "C:\\Users\\x\\Documents")), page.roots)
        assertEquals("demo", page.recent.single().name)
        assertNull(page.current)
    }

    @Test
    fun listingCallParsesDirectoriesAndParent() {
        val body = """
            {"ok":true,"path":"C:\\proj","name":"proj","parent":"C:\\",
             "directories":[{"name":"demo","path":"C:\\proj\\demo"}],"truncated":false}
        """.trimIndent()
        val page = parseFolders(body)
        assertEquals("C:\\proj", page.current!!.path)
        assertEquals("C:\\", page.current!!.parent)
        assertEquals(listOf("demo"), page.current!!.directories.map { it.name })
        assertEquals(emptyList<FolderChoice>(), page.roots)
        // A corrupt body never crashes the picker.
        assertEquals(emptyList<FolderChoice>(), parseFolders("oops").roots)
    }

    // ---------- bot switcher (R3-07, SESS-03) ----------

    @Test
    fun activeBotResolutionPrefersTheStoredBotWhenItStillExists() {
        val bots = listOf("bot_a", "bot_b")
        assertEquals("bot_b", resolveActiveBotId(bots, "bot_b"))
        // Stored bot vanished (unpaired/re-created) → the laptop's first bot.
        assertEquals("bot_a", resolveActiveBotId(bots, "bot_gone"))
        assertEquals("bot_a", resolveActiveBotId(bots, ""))
        assertEquals("", resolveActiveBotId(emptyList(), "bot_a"))
    }
}
