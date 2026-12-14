package com.botbuddy.mobile

/**
 * The single intent→target mapping for every entry point — notifications (LiveService),
 * app shortcuts (res/xml/shortcuts.xml), and later botbuddy:// links. MainActivity reads
 * intent extras through [parseNavTarget] on both cold start (onCreate) and onNewIntent;
 * the returned string forms are what MainTabs' navigation effect consumes.
 *
 * Pure Kotlin on purpose (no Android imports) so the JVM test suite pins the whole matrix.
 */
object NavTargets {

    /** App-shortcut action: open a fresh chat. */
    const val ACTION_NEW_CHAT = "com.botbuddy.mobile.NEW_CHAT"

    const val EXTRA_TAB = "tab"

    /** The conversation a run-result notification points at. */
    const val EXTRA_SESSION = "session"

    /** A specific task a notification or link points at (R0-03). */
    const val EXTRA_TASK = "task"

    /** A specific routine a notification or link points at (R0-03). */
    const val EXTRA_ROUTINE = "routine"

    /** F-29: a specific DECISION an approval notification points at. */
    const val EXTRA_APPROVAL = "approval"

    /** V-14: a vault capture request a notification (or vault deep link) points at. */
    const val EXTRA_VAULT_REQUEST = "vaultRequest"

    /** MB-2: a specific bot a deep link or notification points at. */
    const val EXTRA_BOT = "bot"

    const val SESSION_PREFIX = "session:"
    const val TASK_PREFIX = "task:"
    const val ROUTINE_PREFIX = "routine:"
    const val APPROVAL_PREFIX = "approval:"

    /** V-09 (docs/VAULT_PLAN.md §8): a specific vault item (Round B: a capture request). */
    const val VAULT_PREFIX = "vault:"

    /** MB-2 (docs/MULTI_BOT_PLAN.md §7): open a specific bot's latest conversation. */
    const val BOT_PREFIX = "bot:"

    // Tab names carried in intents. approvals/chat/activity come from notifications and the
    // app shortcut; tasks/routines have no senders yet (they arrive as task:/routine: ids
    // until Tasks v2 / Routines v2 add notifications of their own).
    const val TAB_BOTS = "bots"
    const val TAB_CHAT = "chat"
    const val TAB_APPROVALS = "approvals"
    const val TAB_ACTIVITY = "activity"
    const val TAB_TASKS = "tasks"
    const val TAB_ROUTINES = "routines"
    const val TAB_VAULT = "vault"

    // Skills & plugins (docs/SKILLS_PHONE_PLAN.md §4.1): reachable from the Hub only — no
    // notification or deep link targets it this loop, the constant keeps resolveTarget's
    // mapping complete for any future sender.
    const val TAB_SKILLS = "skills"

    // Approval rules (docs/APPROVAL_POLICY_PLAN.md §6, AP-4): reachable from the Hub only —
    // same pass-through tab mapping as skills, kept complete for any future sender.
    const val TAB_RULES = "rules"

    /**
     * Map raw intent fields to a navigation target. Priority follows the senders: a
     * shortcut action wins, then the most specific item (conversation → decision → task
     * → routine → bot), then a bare tab name. Hosts have emitted the literal text "null"
     * before (ENG-02), so every field also treats "null" as absent. Returns null when
     * the intent carries nothing navigable (a plain app launch).
     */
    fun parseNavTarget(
        action: String?,
        session: String?,
        tab: String?,
        task: String?,
        routine: String?,
        approval: String? = null,
        vaultRequest: String? = null,
        bot: String? = null,
    ): String? {
        if (action == ACTION_NEW_CHAT) return ACTION_NEW_CHAT
        session.takeIf { isRealValue(it) }?.let { return SESSION_PREFIX + it }
        approval.takeIf { isRealValue(it) }?.let { return APPROVAL_PREFIX + it }
        vaultRequest.takeIf { isRealValue(it) }?.let { return VAULT_PREFIX + it }
        task.takeIf { isRealValue(it) }?.let { return TASK_PREFIX + it }
        routine.takeIf { isRealValue(it) }?.let { return ROUTINE_PREFIX + it }
        bot.takeIf { isRealValue(it) }?.let { return BOT_PREFIX + it }
        tab.takeIf { isRealValue(it) }?.let { return it }
        return null
    }

    /**
     * F-29: a `botbuddy://approval/<id>` VIEW link parses to the same target the
     * notification extra produces — one mapping, every entry point. V-09 adds the Vault
     * links: bare `botbuddy://vault` opens the manager; `botbuddy://vault/<id>` targets
     * one item. MB-2 adds `botbuddy://bot/<id>` (and bare `botbuddy://bots`).
     */
    fun parseDeepLink(uri: String?): String? {
        if (uri.isNullOrEmpty()) return null
        val link = uri.trim()
        Regex("^botbuddy://approval/([\\w-]+)$").find(link)?.let { return APPROVAL_PREFIX + it.groupValues[1] }
        Regex("^botbuddy://vault/([\\w-]+)$").find(link)?.let { return VAULT_PREFIX + it.groupValues[1] }
        if (Regex("^botbuddy://vault$").find(link) != null) return TAB_VAULT
        Regex("^botbuddy://bot/([\\w-]+)$").find(link)?.let { return BOT_PREFIX + it.groupValues[1] }
        if (Regex("^botbuddy://bots$").find(link) != null) return TAB_BOTS
        return null
    }

    private fun isRealValue(value: String?): Boolean = !value.isNullOrEmpty() && value != "null"
}
