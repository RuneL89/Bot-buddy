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

    const val SESSION_PREFIX = "session:"
    const val TASK_PREFIX = "task:"
    const val ROUTINE_PREFIX = "routine:"
    const val APPROVAL_PREFIX = "approval:"

    // Tab names carried in intents. approvals/chat/activity come from notifications and the
    // app shortcut; tasks/routines have no senders yet (they arrive as task:/routine: ids
    // until Tasks v2 / Routines v2 add notifications of their own).
    const val TAB_CHAT = "chat"
    const val TAB_APPROVALS = "approvals"
    const val TAB_ACTIVITY = "activity"
    const val TAB_TASKS = "tasks"
    const val TAB_ROUTINES = "routines"

    /**
     * Map raw intent fields to a navigation target. Priority follows the senders: a
     * shortcut action wins, then the most specific item (conversation → decision → task
     * → routine), then a bare tab name. Hosts have emitted the literal text "null"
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
    ): String? {
        if (action == ACTION_NEW_CHAT) return ACTION_NEW_CHAT
        session.takeIf { isRealValue(it) }?.let { return SESSION_PREFIX + it }
        approval.takeIf { isRealValue(it) }?.let { return APPROVAL_PREFIX + it }
        task.takeIf { isRealValue(it) }?.let { return TASK_PREFIX + it }
        routine.takeIf { isRealValue(it) }?.let { return ROUTINE_PREFIX + it }
        tab.takeIf { isRealValue(it) }?.let { return it }
        return null
    }

    /**
     * F-29: a `botbuddy://approval/<id>` VIEW link parses to the same target the
     * notification extra produces — one mapping, every entry point.
     */
    fun parseDeepLink(uri: String?): String? {
        if (uri.isNullOrEmpty()) return null
        val match = Regex("^botbuddy://approval/([\\w-]+)$").find(uri.trim()) ?: return null
        return APPROVAL_PREFIX + match.groupValues[1]
    }

    private fun isRealValue(value: String?): Boolean = !value.isNullOrEmpty() && value != "null"
}
