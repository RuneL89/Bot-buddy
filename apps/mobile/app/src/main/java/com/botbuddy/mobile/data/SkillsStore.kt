package com.botbuddy.mobile.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Hub ▸ Skills & plugins' shared state (docs/SKILLS_PHONE_PLAN.md §4.4): the three
 * read-only lists plus the per-bot tools matrix, one AppGraph-singleton store so the Hub
 * entry, the screen and any future pull share one state. VaultStore style — the REST
 * refresh is the source of truth and nothing persists on disk (the laptop owns it all).
 *
 * Tools have no SSE broadcast today, so the matrix lives on its pulls: a per-bot list
 * reads as `null` when its GET fails — the honest "unavailable" the screen renders,
 * never all-on. The write path is confirm-then-update (D-SP-6): no optimistic flip —
 * the switch moves only when the PUT's answer lands, and the route's response list is
 * the new truth.
 */
class SkillsStore {

    val mcpServers = MutableStateFlow<List<McpServerUi>>(emptyList())
    val plugins = MutableStateFlow<List<PluginUi>>(emptyList())
    val marketplaces = MutableStateFlow<List<MarketplaceUi>>(emptyList())
    val skills = MutableStateFlow<List<SkillUi>>(emptyList())
    val bots = MutableStateFlow<List<BotUi>>(emptyList())

    /** Read-only availability rows per expanded marketplace (informational, never installable here). */
    private val _availableByMarketplace = MutableStateFlow<Map<String, List<AvailablePluginUi>>>(emptyMap())
    val availableByMarketplace: StateFlow<Map<String, List<AvailablePluginUi>>> = _availableByMarketplace

    /** bot id → its disabled list; null = the per-bot route failed (honest "unavailable"). */
    private val _disabledByBot = MutableStateFlow<Map<String, List<String>?>>(emptyMap())
    val disabledByBot: StateFlow<Map<String, List<String>?>> = _disabledByBot

    /** Per-bot PUT-in-flight flag (desktop `toolsBusy` parity) — switches disable while submitting. */
    private val _busyByBot = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val busyByBot: StateFlow<Map<String, Boolean>> = _busyByBot

    /** First successful pull per list — the screen's loading-vs-empty discriminator. */
    private val _extensionsReady = MutableStateFlow(false)
    val extensionsReady: StateFlow<Boolean> = _extensionsReady
    private val _skillsReady = MutableStateFlow(false)
    val skillsReady: StateFlow<Boolean> = _skillsReady
    private val _botsReady = MutableStateFlow(false)
    val botsReady: StateFlow<Boolean> = _botsReady

    fun loadMcpServers(body: String) {
        mcpServers.value = parseMcpServers(body)
        _extensionsReady.value = true
    }

    fun loadPlugins(body: String) {
        val payload = parsePlugins(body)
        plugins.value = payload.installed
        marketplaces.value = payload.marketplaces
        _extensionsReady.value = true
    }

    fun loadSkills(body: String) {
        skills.value = parseSkills(body)
        _skillsReady.value = true
    }

    fun loadBots(body: String) {
        bots.value = parseBots(body)
        _botsReady.value = true
    }

    /** Adopt one GET /zcode/plugins/available answer (on demand, per expanded marketplace). */
    fun loadAvailable(marketplaceId: String, body: String) {
        _availableByMarketplace.value = _availableByMarketplace.value + (marketplaceId to parseAvailablePlugins(body))
    }

    /** Adopt one GET /bots/:id/tools answer; a null list marks the bot unavailable. */
    fun adoptTools(botId: String, list: List<String>?) {
        _disabledByBot.value = _disabledByBot.value + (botId to list)
    }

    fun disabledList(botId: String): List<String>? = _disabledByBot.value[botId]

    fun setBusy(botId: String, busy: Boolean) {
        _busyByBot.value = _busyByBot.value + (botId to busy)
    }

    fun isBusy(botId: String): Boolean = _busyByBot.value[botId] ?: false

    /**
     * The toggle's pure half (JVM-pinned): the cached read → one flip → the full next
     * list, or a refusal reason. The network half is [toggle].
     */
    fun planToggle(botId: String, entry: String, enable: Boolean): ToolFlip {
        val current = disabledList(botId) ?: return ToolFlip.Refused("Tool state unavailable")
        return SkillsTools.flip(current, entry, enable)
    }

    /** What one toggle call ended as — the screen turns each into its own feedback. */
    sealed interface ToggleOutcome {
        /** The PUT answered 200 and the route's response list is now the store's truth. */
        data object Applied : ToggleOutcome
        /** Refused before anything was sent (payment lock / 200 cap / no cached state). */
        data class Refused(val reason: String) : ToggleOutcome
        /** The PUT failed (403/404/network) — nothing changed locally (confirm-then-update). */
        data class Failed(val message: String) : ToggleOutcome
    }

    /**
     * One toggle = read → flip → PUT (D-SP-7), full-list replace (D-SP-1): the flip runs
     * on the cached list, exactly one entry changes, the PUT carries the whole next list.
     * The switch state lives in [disabledByBot], which this only updates from the route's
     * answer — a failed PUT reverts by never having moved (D-SP-6).
     */
    suspend fun toggle(api: ApiClient, botId: String, entry: String, enable: Boolean): ToggleOutcome {
        when (val plan = planToggle(botId, entry, enable)) {
            is ToolFlip.Refused -> return ToggleOutcome.Refused(plan.reason)
            is ToolFlip.Applied -> {
                // Nothing changed (already in the wanted state): no write, no audit noise.
                if (plan.next == disabledList(botId)) return ToggleOutcome.Applied
                setBusy(botId, true)
                try {
                    val body = withContext(Dispatchers.IO) {
                        api.request(botToolsPath(botId), "PUT", toolsPutBody(plan.next))
                    }
                    adoptTools(botId, parseDisabledTools(body))
                    return ToggleOutcome.Applied
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Exception) {
                    return ToggleOutcome.Failed(throwable.message ?: "tool toggle failed")
                } finally {
                    setBusy(botId, false)
                }
            }
        }
    }
}

/** The PUT path — query-free, exactly one id segment (the tailnet write rule admits /^\/bots\/[\w-]+\/tools$/). */
fun botToolsPath(botId: String): String = "/bots/$botId/tools"
