package com.botbuddy.mobile

import com.botbuddy.mobile.data.BotUi
import com.botbuddy.mobile.data.PAYMENT_TOOL_ENTRY
import com.botbuddy.mobile.data.SkillsStore
import com.botbuddy.mobile.data.SkillsTools
import com.botbuddy.mobile.data.ToolFlip
import com.botbuddy.mobile.data.botToolsPath
import com.botbuddy.mobile.data.isPaymentEntry
import com.botbuddy.mobile.data.parseAvailablePlugins
import com.botbuddy.mobile.data.parseBots
import com.botbuddy.mobile.data.parseDisabledTools
import com.botbuddy.mobile.data.parseMcpServers
import com.botbuddy.mobile.data.parsePlugins
import com.botbuddy.mobile.data.parseSkills
import com.botbuddy.mobile.data.serverEntry
import com.botbuddy.mobile.data.toolsPutBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hub ▸ Skills & plugins' pure logic (docs/SKILLS_PHONE_PLAN.md §5, SP-06): the parsers
 * for the three read-only lists plus bots and the tools shape, the A5 payment matcher (a
 * verbatim port of the desktop's isPaymentEntry, SkillsPlugins.tsx:23-28), the toggle
 * reducer (payment lock D-SP-2, the 200 cap, the preservation invariant), the write's
 * body builder, and the destination/nav pins. Every value below is fake; no token or
 * secret appears in this suite.
 */
class SkillsToolsTest {

    // ---- 1 · Parsers ---------------------------------------------------------------------

    @Test
    fun `mcp servers parse with envKeys botbuddy flag and args`() {
        val body = JSONObject().put(
            "servers",
            JSONArray()
                .put(
                    JSONObject()
                        .put("name", "browser")
                        .put("command", "node")
                        .put("args", JSONArray().put("servers/browser/index.js").put("--quiet"))
                        .put("envKeys", JSONArray().put("BROWSER_API_KEY"))
                        .put("botbuddy", true),
                )
                .put(
                    JSONObject()
                        .put("name", "custom")
                        .put("command", "python")
                        .put("args", JSONArray())
                        .put("envKeys", JSONArray())
                        .put("botbuddy", false),
                ),
        )
        val servers = parseMcpServers(body.toString())
        assertEquals(2, servers.size)
        with(servers[0]) {
            assertEquals("browser", name)
            assertEquals("node", command)
            assertEquals(listOf("servers/browser/index.js", "--quiet"), args)
            assertEquals(listOf("BROWSER_API_KEY"), envKeys) // names only — values never leave the laptop
            assertTrue(botbuddy)
        }
        assertTrue(!servers[1].botbuddy)
    }

    @Test
    fun `mcp servers tolerate a broken body and missing fields`() {
        assertEquals(0, parseMcpServers("not json").size)
        assertEquals(0, parseMcpServers(JSONObject().toString()).size)
        val servers = parseMcpServers(JSONObject().put("servers", JSONArray().put(JSONObject())).toString())
        assertEquals(1, servers.size)
        assertEquals("", servers[0].name)
    }

    @Test
    fun `plugins parse installed rows and marketplaces`() {
        val body = JSONObject()
            .put(
                "installed",
                JSONArray().put(
                    JSONObject()
                        .put("id", "p1")
                        .put("name", "reader")
                        .put("marketplace", "botbuddy-local")
                        .put("version", "1.2.0")
                        .put("enabled", true),
                ),
            )
            .put(
                "marketplaces",
                JSONArray().put(
                    JSONObject()
                        .put("id", "botbuddy-local")
                        .put("name", "Bot Buddy local")
                        .put("pluginCount", 4)
                        .put("source", "C:\\marketplaces\\local"),
                ),
            )
        val payload = parsePlugins(body.toString())
        assertEquals(1, payload.installed.size)
        assertEquals("reader", payload.installed[0].name)
        assertTrue(payload.installed[0].enabled)
        assertEquals(1, payload.marketplaces.size)
        assertEquals(4, payload.marketplaces[0].pluginCount)
        // No installed/marketplaces keys at all — empty payload, never a crash.
        assertEquals(0, parsePlugins(JSONObject().toString()).installed.size)
    }

    @Test
    fun `available plugins parse as an informational read-only list`() {
        val body = JSONObject()
            .put("marketplace", "botbuddy-local")
            .put(
                "plugins",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("marketplace", "botbuddy-local")
                            .put("name", "writer")
                            .put("description", "Drafts documents")
                            .put("version", "0.9.0")
                            .put("installed", false),
                    ),
            )
        val rows = parseAvailablePlugins(body.toString())
        assertEquals(1, rows.size)
        assertEquals("writer", rows[0].name)
        assertTrue(!rows[0].installed)
    }

    @Test
    fun `skills parse the BARE array shape`() {
        // GET /skills answers a bare array (server.ts:2772), not {skills: []}.
        val array = JSONArray()
            .put(JSONObject().put("id", "sk1").put("name", "inbox triage").put("description", "Draft-only triage"))
            .put(JSONObject().put("id", "sk2").put("name", "null-safe").put("description", JSONObject.NULL))
        val skills = parseSkills(array.toString())
        assertEquals(2, skills.size)
        assertEquals("inbox triage", skills[0].name)
        assertEquals("Draft-only triage", skills[0].description)
        // The expiresAt:null lesson: a JSON null description reads as "", never the word "null".
        assertEquals("", skills[1].description)
        assertEquals(0, parseSkills("not an array").size)
        assertEquals(0, parseSkills(JSONObject().put("skills", array).toString()).size)
    }

    @Test
    fun `bots parse id slug name`() {
        val array = JSONArray().put(
            JSONObject().put("id", "bot_1").put("slug", "primary").put("name", "Buddy"),
        )
        val bots = parseBots(array.toString())
        assertEquals(listOf(BotUi("bot_1", "primary", "Buddy")), bots)
        assertEquals(0, parseBots("").size)
    }

    @Test
    fun `tools shape parses the disabledTools wrapper verbatim`() {
        val body = JSONObject().put(
            "disabledTools",
            JSONArray().put("mcp__gridcraft").put("mcp__x__place_order").put(""),
        )
        assertEquals(listOf("mcp__gridcraft", "mcp__x__place_order", ""), parseDisabledTools(body.toString()))
        // Entries ride verbatim — no silent trimming or dropping on the phone side.
        assertEquals(0, parseDisabledTools("not json").size)
    }

    // ---- 2 · Entry helpers ----------------------------------------------------------------

    @Test
    fun `serverEntry prefixes mcp__`() {
        assertEquals("mcp__gridcraft", serverEntry("gridcraft"))
    }

    @Test
    fun `the payment tool entry is the browser's saved-card executor`() {
        assertEquals("mcp__botbuddy-browser__pay_with_saved_card", PAYMENT_TOOL_ENTRY)
        assertTrue(isPaymentEntry(PAYMENT_TOOL_ENTRY))
    }

    @Test
    fun `payment matcher matches the A5 family on the LAST part only`() {
        assertTrue(isPaymentEntry("mcp__x__checkout"))
        assertTrue(isPaymentEntry("mcp__x__place_order"))
        assertTrue(isPaymentEntry("mcp__x__submit_payment"))
        assertTrue(isPaymentEntry("mcp__x__purchase"))
        assertTrue(!isPaymentEntry("mcp__x__"))
    }

    @Test
    fun `the regex is a substring test exactly like the desktop and the host classifier`() {
        // Verbatim desktop semantics (SkillsPlugins.tsx:27) AND the host's A5 classifier
        // (shared/action-classes.ts:166) are plain substring tests: "pay" matches inside
        // "repayment"/"payload". The contract §5 case list's "payload → false" contradicts
        // its own "desktop :23-28 verbatim semantics" norm — the port wins (see the status
        // file's deviations), and phone, desktop and policy engine all classify alike.
        assertTrue(isPaymentEntry("mcp__x__repayment"))
        assertTrue(isPaymentEntry("mcp__x__payload"))
    }

    @Test
    fun `payment matcher never fires on two-part server prefixes`() {
        assertTrue(!isPaymentEntry("mcp__server"))
        assertTrue(!isPaymentEntry("mcp__pay"))
        assertTrue(!isPaymentEntry("mcp__checkout"))
        assertTrue(!isPaymentEntry("plain_name"))
        assertTrue(!isPaymentEntry(""))
    }

    // ---- 3 · Toggle reducer ----------------------------------------------------------------

    @Test
    fun `disable appends and enable removes`() {
        val applied = SkillsTools.flip(listOf("mcp__gridcraft"), "mcp__vault", false)
        assertEquals(listOf("mcp__gridcraft", "mcp__vault"), (applied as ToolFlip.Applied).next)
        val removed = SkillsTools.flip(listOf("mcp__gridcraft", "mcp__vault"), "mcp__vault", true)
        assertEquals(listOf("mcp__gridcraft"), (removed as ToolFlip.Applied).next)
    }

    @Test
    fun `disable is a no-dupe no-op when already disabled`() {
        val applied = SkillsTools.flip(listOf("mcp__a", "mcp__b"), "mcp__a", false)
        assertEquals(listOf("mcp__a", "mcp__b"), (applied as ToolFlip.Applied).next)
    }

    @Test
    fun `disabling a payment-family entry is refused with the lock reason`() {
        val refused = SkillsTools.flip(emptyList(), PAYMENT_TOOL_ENTRY, false)
        assertEquals(SkillsTools.PAYMENT_LOCK_MESSAGE, (refused as ToolFlip.Refused).reason)
        val foreignPayment = SkillsTools.flip(emptyList(), "mcp__x__checkout", false)
        assertEquals(SkillsTools.PAYMENT_LOCK_MESSAGE, (foreignPayment as ToolFlip.Refused).reason)
    }

    @Test
    fun `re-enabling a payment entry is allowed`() {
        val applied = SkillsTools.flip(listOf(PAYMENT_TOOL_ENTRY, "mcp__a"), PAYMENT_TOOL_ENTRY, true)
        assertEquals(listOf("mcp__a"), (applied as ToolFlip.Applied).next)
    }

    @Test
    fun `exactly 200 entries are allowed and 201 refused`() {
        val full = (1..200).map { "mcp__srv$it" }
        val atCap = SkillsTools.flip(full.dropLast(1), "mcp__srv200", false)
        assertEquals(200, (atCap as ToolFlip.Applied).next.size)
        val over = SkillsTools.flip(full, "mcp__one-more", false)
        assertEquals(SkillsTools.CAP_MESSAGE, (over as ToolFlip.Refused).reason)
        // Removing one from a full list still works — the cap guards adds only.
        val below = SkillsTools.flip(full, "mcp__srv200", true)
        assertEquals(199, (below as ToolFlip.Applied).next.size)
    }

    @Test
    fun `unknown non-rendered entries survive a flip verbatim`() {
        val stored = listOf("weird_bare_name", "mcp__ghost__unlisted_tool")
        val applied = SkillsTools.flip(stored, "mcp__gridcraft", false)
        assertEquals(stored + "mcp__gridcraft", (applied as ToolFlip.Applied).next)
    }

    @Test
    fun `a stored payment entry survives an unrelated flip verbatim`() {
        val stored = listOf(PAYMENT_TOOL_ENTRY, "mcp__other")
        // An unrelated disable keeps it…
        val disabledOther = SkillsTools.flip(stored, "mcp__third", false)
        assertEquals(stored + "mcp__third", (disabledOther as ToolFlip.Applied).next)
        // …and an unrelated enable keeps it too — only an explicit re-enable removes it.
        val enabledOther = SkillsTools.flip(stored, "mcp__other", true)
        assertEquals(listOf(PAYMENT_TOOL_ENTRY), (enabledOther as ToolFlip.Applied).next)
    }

    // ---- 4 · Body builder ------------------------------------------------------------------

    @Test
    fun `the PUT body carries the full next list as strings`() {
        val next = listOf("mcp__gridcraft", PAYMENT_TOOL_ENTRY)
        val body = toolsPutBody(next)
        assertEquals(1, body.length())
        val array = body.getJSONArray("disabledTools")
        assertEquals(2, array.length())
        assertEquals("mcp__gridcraft", array.getString(0))
        assertEquals(PAYMENT_TOOL_ENTRY, array.getString(1))
        // Round-trips through the response parser — the route answers the same shape.
        assertEquals(next, parseDisabledTools(body.toString()))
        assertEquals(listOf<String>(), parseDisabledTools(toolsPutBody(emptyList()).toString()))
    }

    @Test
    fun `the tools path is the exactly-pinned write route`() {
        assertEquals("/bots/bot_1/tools", botToolsPath("bot_1"))
        // One id segment, no trailing parts — what the tailnet write rule admits.
        assertTrue(Regex("^/bots/[\\w-]+/tools$").containsMatchIn(botToolsPath("bot_abc-9")))
    }

    // ---- Store wiring (pure halves) ----------------------------------------------------------

    @Test
    fun `an unavailable bot refuses to plan a toggle instead of guessing`() {
        val store = SkillsStore()
        assertNull(store.disabledList("bot_1"))
        val refused = store.planToggle("bot_1", "mcp__gridcraft", false)
        assertEquals("Tool state unavailable", (refused as ToolFlip.Refused).reason)
    }

    @Test
    fun `adopting a null list marks the bot unavailable and a list restores it`() {
        val store = SkillsStore()
        store.adoptTools("bot_1", null)
        assertNull(store.disabledList("bot_1"))
        store.adoptTools("bot_1", listOf("mcp__a"))
        assertEquals(listOf("mcp__a"), store.disabledList("bot_1"))
        // planToggle runs on the cached read (D-SP-7) and hands back the full next list.
        val plan = store.planToggle("bot_1", "mcp__b", false)
        assertEquals(listOf("mcp__a", "mcp__b"), (plan as ToolFlip.Applied).next)
    }

    @Test
    fun `ready flags separate loading from honestly empty`() {
        val store = SkillsStore()
        assertTrue(!store.skillsReady.value)
        store.loadSkills("[]")
        assertTrue(store.skillsReady.value)
        assertTrue(store.skills.value.isEmpty())
        store.loadPlugins(JSONObject().put("installed", JSONArray()).put("marketplaces", JSONArray()).toString())
        assertTrue(store.extensionsReady.value)
        store.loadBots("[]")
        assertTrue(store.botsReady.value)
    }

    // ---- 5 · Destination / nav pins ------------------------------------------------------------

    @Test
    fun `skills and plugins is destination 19 a hub sub-screen backing out to the hub`() {
        assertEquals(19, Destinations.SKILLS_PLUGINS)
        assertTrue(Destinations.isHubSubScreen(Destinations.SKILLS_PLUGINS))
        assertEquals(Destinations.HUB, Destinations.backTarget(Destinations.SKILLS_PLUGINS))
    }

    @Test
    fun `the bare skills target resolves to the screen`() {
        assertEquals(Destinations.SKILLS_PLUGINS, Destinations.resolveTarget("skills"))
        assertEquals(Destinations.SKILLS_PLUGINS, Destinations.resolveTarget(NavTargets.TAB_SKILLS))
    }
}
