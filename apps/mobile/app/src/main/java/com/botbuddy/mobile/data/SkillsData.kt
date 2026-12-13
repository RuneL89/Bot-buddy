package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Hub ▸ Skills & plugins' pure logic (docs/SKILLS_PHONE_PLAN.md §5, SP-06): the typed
 * models and parsers for the three read-only lists (GET /zcode/mcp, GET /zcode/plugins,
 * GET /skills) plus bots and the per-bot tools shape, the A5 payment matcher (a verbatim
 * port of the desktop's `isPaymentEntry`, SkillsPlugins.tsx:23-28), the toggle reducer
 * behind the one admitted write (PUT /bots/:id/tools) and the write's body builder.
 * Pure Kotlin over org.json — no Android imports — so the JVM suite pins the contract:
 * the payment lock (D-SP-2), the 200 cap, and the preservation invariant (unknown and
 * stored payment entries survive a flip verbatim).
 */

/** One MCP server row from GET /zcode/mcp. Env VALUES never leave the laptop — names only. */
data class McpServerUi(
    val name: String,
    val command: String,
    val args: List<String>,
    val envKeys: List<String>,
    val botbuddy: Boolean,
)

/** One installed plugin row from GET /zcode/plugins. */
data class PluginUi(
    val id: String,
    val name: String,
    val marketplace: String,
    val version: String,
    val enabled: Boolean,
)

/** One marketplace row from GET /zcode/plugins. */
data class MarketplaceUi(
    val id: String,
    val name: String,
    val pluginCount: Int,
    val source: String,
)

/** One availability row from GET /zcode/plugins/available — informational, never installable here. */
data class AvailablePluginUi(
    val marketplace: String,
    val name: String,
    val description: String,
    val version: String,
    val installed: Boolean,
)

/** One skill row from GET /skills. body_md is never parsed here — the phone renders name + description only. */
data class SkillUi(
    val id: String,
    val name: String,
    val description: String,
)

/** One bot row from GET /bots (the selector chips; host answers creation-ordered, primary first). */
data class BotUi(
    val id: String,
    val slug: String,
    val name: String,
)

/** GET /zcode/plugins answers { installed: PluginInfo[], marketplaces: MarketplaceInfo[] }. */
data class PluginsPayload(
    val installed: List<PluginUi>,
    val marketplaces: List<MarketplaceUi>,
)

/** org.json array of strings, tolerant of null elements (read as ""). */
private fun JSONArray.stringList(): List<String> = (0 until length()).map { textAt(it) }

/** GET /zcode/mcp answers { servers: McpServerInfo[] }. */
fun parseMcpServers(body: String): List<McpServerUi> {
    val payload = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
    val array = payload.optJSONArray("servers") ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        McpServerUi(
            name = row.optText("name"),
            command = row.optText("command"),
            args = row.optJSONArray("args")?.stringList() ?: emptyList(),
            envKeys = row.optJSONArray("envKeys")?.stringList() ?: emptyList(),
            botbuddy = row.optBoolean("botbuddy"),
        )
    }
}

/** GET /zcode/plugins answers { installed, marketplaces }; a broken body reads as empty, never a crash. */
fun parsePlugins(body: String): PluginsPayload {
    val payload = runCatching { JSONObject(body) }.getOrNull() ?: return PluginsPayload(emptyList(), emptyList())
    val installed = payload.optJSONArray("installed")?.let { array ->
        (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            PluginUi(
                id = row.optText("id"),
                name = row.optText("name"),
                marketplace = row.optText("marketplace"),
                version = row.optText("version"),
                enabled = row.optBoolean("enabled"),
            )
        }
    } ?: emptyList()
    val marketplaces = payload.optJSONArray("marketplaces")?.let { array ->
        (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            MarketplaceUi(
                id = row.optText("id"),
                name = row.optText("name"),
                pluginCount = row.optInt("pluginCount"),
                source = row.optText("source"),
            )
        }
    } ?: emptyList()
    return PluginsPayload(installed, marketplaces)
}

/** GET /zcode/plugins/available?marketplace=… answers { marketplace, plugins: AvailablePlugin[] }. */
fun parseAvailablePlugins(body: String): List<AvailablePluginUi> {
    val payload = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
    val array = payload.optJSONArray("plugins") ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        AvailablePluginUi(
            marketplace = row.optText("marketplace"),
            name = row.optText("name"),
            description = row.optText("description"),
            version = row.optText("version"),
            installed = row.optBoolean("installed"),
        )
    }
}

/** GET /skills answers a BARE array of skill rows (server.ts:2772) — not an object wrapper. */
fun parseSkills(body: String): List<SkillUi> {
    val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        SkillUi(
            id = row.optText("id"),
            name = row.optText("name"),
            description = row.optText("description"),
        )
    }
}

/** GET /bots answers a bare array of bot rows (id, slug, name, …). */
fun parseBots(body: String): List<BotUi> {
    val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        BotUi(
            id = row.optText("id"),
            slug = row.optText("slug"),
            name = row.optText("name"),
        )
    }
}

/** GET /bots/:id/tools answers { disabledTools: string[] }; entries are preserved verbatim. */
fun parseDisabledTools(body: String): List<String> {
    val payload = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
    return payload.optJSONArray("disabledTools")?.stringList() ?: emptyList()
}

/** The disabled-list entry that switches one MCP server's whole toolset (desktop `serverEntry`). */
fun serverEntry(name: String): String = "mcp__$name"

/** The one payment execution tool today (servers/browser, classifier A5). */
const val PAYMENT_TOOL_ENTRY = "mcp__botbuddy-browser__pay_with_saved_card"

/**
 * A5 family matcher — desktop SkillsPlugins.tsx:23-28 verbatim semantics: full tool
 * entries only (`mcp__server__tool`, ≥3 `__` parts), tested against the LAST part alone;
 * a two-part `mcp__server` prefix is never a payment entry.
 */
fun isPaymentEntry(entry: String): Boolean {
    val parts = entry.split("__")
    if (parts.size < 3) return false
    return Regex("(pay|purchase|place_order|checkout|submit_payment)").containsMatchIn(parts.last())
}

/** The outcome of one flip: the FULL next list for the full-list-replace PUT, or a refusal reason. */
sealed interface ToolFlip {
    data class Applied(val next: List<String>) : ToolFlip
    data class Refused(val reason: String) : ToolFlip
}

/**
 * The toggle reducer behind PUT /bots/:id/tools (a full-list replace, D-SP-1): disable
 * appends (no dupes), enable removes — including a stored payment entry, the only
 * payment-adjacent action the phone offers (D-SP-2). The phone refuses to ADD a
 * payment-family entry to the disabled list, and enforces the host's 200-entry cap
 * client-side (a next list of 201 is refused; exactly 200 passes). The list is built as
 * a copy with exactly the one entry changed, so unknown (non-rendered) entries and a
 * stored payment-family entry survive an unrelated flip verbatim.
 */
object SkillsTools {

    const val CAP = 200
    const val CAP_MESSAGE = "The disabled list caps at 200 entries"
    const val PAYMENT_LOCK_MESSAGE = "Payment tools stay carded — they cannot be disabled"

    fun flip(current: List<String>, entry: String, enable: Boolean): ToolFlip {
        if (enable) return ToolFlip.Applied(current.filterNot { it == entry })
        if (isPaymentEntry(entry)) return ToolFlip.Refused(PAYMENT_LOCK_MESSAGE)
        if (entry in current) return ToolFlip.Applied(current) // already disabled — no dupe, no write
        if (current.size >= CAP) return ToolFlip.Refused(CAP_MESSAGE)
        return ToolFlip.Applied(current + entry)
    }
}

/** The one admitted device write's body: { disabledTools: [...] } — strings only, ≤200 (server.ts:808-832). */
fun toolsPutBody(next: List<String>): JSONObject {
    val array = JSONArray()
    next.forEach { array.put(it) }
    return JSONObject().put("disabledTools", array)
}
