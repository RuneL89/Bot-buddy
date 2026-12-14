package com.botbuddy.mobile

/**
 * The destination map for the four-bottom-destination IA (docs/MULTI_BOT_PLAN.md D-MB-2):
 * Bots · Chat · Tasks · Hub on the bottom bar (landing on Bots); Hub sub-screens (10..22,
 * excluding the Bot sub-screens 20..21) back out to Hub, and Bot sub-screens (20..21:
 * wizard, bot settings) back out to Bots.
 *
 * Pure Kotlin on purpose (no Android imports), like [NavTargets] — the deep-link matrix is
 * JVM-pinned. [resolveTarget] maps the strings NavTargets produces onto destinations, so a
 * notification's `tab=approvals` keeps opening the Approvals screen even though it is no
 * longer a bottom tab.
 */
object Destinations {

    // Bottom destinations.
    const val BOTS = 0
    const val CHAT = 1
    const val TASKS = 2
    const val HUB = 3

    // Hub sub-screens — Back returns to the Hub (10..22, except the Bot sub-screens 20..21).
    const val APPROVALS = 10
    const val ACTIVITY = 11
    const val LAPTOP = 12
    const val SETTINGS = 13
    const val ROUTINES = 14
    const val CODING = 15
    const val REMOTE = 16
    const val ABOUT = 17
    // Vault manager (docs/VAULT_PLAN.md §8, V-09): logins, cards, addresses, personal,
    // notes, IDs — masked until an explicit hold-to-confirm reveal.
    const val VAULT = 18
    // Hub ▸ Skills & plugins (docs/SKILLS_PHONE_PLAN.md §4): read-only browse of MCP
    // servers / plugins / skills plus the per-bot tool toggles matrix.
    const val SKILLS_PLUGINS = 19

    // Bot sub-screens (docs/MULTI_BOT_PLAN.md §7, MB-2) — Back returns to Bots.
    const val BOT_WIZARD = 20
    const val BOT_SETTINGS = 21

    // Hub ▸ Approval rules (docs/APPROVAL_POLICY_PLAN.md §6, AP-4): standing allow /
    // ask-first rules — list, delete with confirm, add with scope/effect/match pickers.
    const val APPROVAL_RULES = 22

    /** Bot-owned sub-screens (wizard, per-bot settings) — Back returns to Bots. */
    fun isBotSubScreen(tab: Int): Boolean = tab == BOT_WIZARD || tab == BOT_SETTINGS

    /**
     * Hub-owned sub-screens (10..22) — Back returns to Hub and keeps Hub highlighted.
     * The Bot sub-screens sit inside the same numeric span (20..21) and stay Bot-owned,
     * so the range excludes them explicitly.
     */
    fun isHubSubScreen(tab: Int): Boolean = tab in 10..22 && !isBotSubScreen(tab)

    /** Any non-bottom sub-screen (10+). */
    fun isSubScreen(tab: Int): Boolean = tab >= 10

    /** System Back from a Bot sub-screen lands on Bots; from a Hub sub-screen lands on Hub; bottom tabs consume Back. */
    fun backTarget(tab: Int): Int = when {
        isBotSubScreen(tab) -> BOTS
        isHubSubScreen(tab) -> HUB
        else -> tab
    }

    /**
     * Map a parsed nav target (NavTargets' string forms) to its destination. The task/
     * routine/session/bot prefixes and the New-chat action carry side effects, so MainTabs
     * handles them before calling this with what remains — a bare tab name, or nothing
     * (a plain launch lands on Bots). Unknown strings never crash navigation; they fall
     * back to Bots, the app's home.
     */
    fun resolveTarget(target: String?): Int = when (target) {
        NavTargets.TAB_BOTS -> BOTS
        NavTargets.TAB_CHAT -> CHAT
        NavTargets.TAB_APPROVALS -> APPROVALS
        NavTargets.TAB_ACTIVITY -> ACTIVITY
        NavTargets.TAB_TASKS -> TASKS
        NavTargets.TAB_ROUTINES -> ROUTINES
        NavTargets.TAB_VAULT -> VAULT
        NavTargets.TAB_SKILLS -> SKILLS_PLUGINS
        NavTargets.TAB_RULES -> APPROVAL_RULES
        else -> BOTS
    }
}
