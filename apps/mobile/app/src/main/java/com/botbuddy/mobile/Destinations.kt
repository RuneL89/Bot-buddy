package com.botbuddy.mobile

/**
 * The destination map for the three-bottom-destination IA (sprint 8, R3-01, gate D-07):
 * Chat · Tasks · Hub on the bottom bar; Approvals, Activity and every former "More"
 * surface live as Hub sub-screens (10+) whose Back returns to the Hub.
 *
 * Pure Kotlin on purpose (no Android imports), like [NavTargets] — the deep-link matrix is
 * JVM-pinned. [resolveTarget] maps the strings NavTargets produces onto destinations, so a
 * notification's `tab=approvals` keeps opening the Approvals screen even though it is no
 * longer a bottom tab.
 */
object Destinations {

    // Bottom destinations.
    const val CHAT = 0
    const val TASKS = 1
    const val HUB = 2

    // Hub sub-screens — Back returns to the Hub (10+ keeps MainActivity's "not a bottom
    // tab" test `tab >= 10` exactly as the sprint 1–7 code wrote it).
    const val APPROVALS = 10
    const val ACTIVITY = 11
    const val LAPTOP = 12
    const val SETTINGS = 13
    const val ROUTINES = 14
    const val CODING = 15
    const val REMOTE = 16
    const val ABOUT = 17
    // Vault manager (docs/VAULT_PLAN.md §8, V-09): logins, cards, addresses, personal,
    // notes, IDs — masked until an explicit hold-to-confirm reveal. Round B adds the
    // capture card the vault/<id> deep link will focus.
    const val VAULT = 18
    // Hub ▸ Skills & plugins (docs/SKILLS_PHONE_PLAN.md §4): read-only browse of MCP
    // servers / plugins / skills plus the per-bot tool toggles matrix (the one admitted
    // write, PUT /bots/:id/tools). No deep link this loop — no notification targets it.
    const val SKILLS_PLUGINS = 19

    /** Anything at 10+ renders above the Hub, not as one of the three bottom tabs. */
    fun isHubSubScreen(tab: Int): Boolean = tab >= 10

    /** System Back from a Hub sub-screen lands on the Hub; a bottom tab consumes Back. */
    fun backTarget(tab: Int): Int = if (isHubSubScreen(tab)) HUB else tab

    /**
     * Map a parsed nav target (NavTargets' string forms) to its destination. The task/
     * routine/session prefixes and the New-chat action carry side effects, so MainTabs
     * handles them before calling this with what remains — a bare tab name, or nothing
     * (a plain launch lands on Chat). Unknown strings never crash navigation; they fall
     * back to Chat, the app's home.
     */
    fun resolveTarget(target: String?): Int = when (target) {
        NavTargets.TAB_CHAT -> CHAT
        NavTargets.TAB_APPROVALS -> APPROVALS
        NavTargets.TAB_ACTIVITY -> ACTIVITY
        NavTargets.TAB_TASKS -> TASKS
        NavTargets.TAB_ROUTINES -> ROUTINES
        NavTargets.TAB_VAULT -> VAULT
        NavTargets.TAB_SKILLS -> SKILLS_PLUGINS
        else -> CHAT
    }
}
