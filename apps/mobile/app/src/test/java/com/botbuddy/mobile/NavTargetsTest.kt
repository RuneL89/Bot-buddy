package com.botbuddy.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The intent-to-target matrix (R0-03 / NAV-09): every entry point (notifications,
 * shortcuts, later botbuddy:// links) parses through NavTargets.parseNavTarget, so the
 * whole mapping is pinned here on the JVM. F-29 adds the per-decision target: an
 * approval notification (or botbuddy://approval/<id> link) lands on `approval/<id>`
 * and the shell opens THAT card's decision sheet.
 */
class NavTargetsTest {

    private fun parse(
        action: String? = null,
        session: String? = null,
        tab: String? = null,
        task: String? = null,
        routine: String? = null,
        approval: String? = null,
    ): String? = NavTargets.parseNavTarget(action, session, tab, task, routine, approval)

    @Test
    fun `plain app launch parses to nothing`() {
        assertNull(parse())
        assertNull(parse(action = "android.intent.action.MAIN"))
    }

    @Test
    fun `empty and null strings parse to nothing`() {
        assertNull(parse(session = "", tab = "", task = "", routine = "", approval = ""))
        assertNull(parse(session = null, tab = null, task = null, routine = null, approval = null))
    }

    @Test
    fun `literal null text is treated as absent everywhere`() {
        // ENG-02 lesson: hosts have emitted the literal text "null" into fields.
        assertNull(parse(session = "null", tab = "null", task = "null", routine = "null", approval = "null"))
        assertEquals("approvals", parse(session = "null", tab = "approvals"))
    }

    @Test
    fun `new chat shortcut action wins`() {
        assertEquals(NavTargets.ACTION_NEW_CHAT, parse(action = NavTargets.ACTION_NEW_CHAT, tab = "approvals"))
    }

    @Test
    fun `run result notification opens its conversation`() {
        assertEquals("session:s-123", parse(session = "s-123", tab = "chat"))
    }

    @Test
    fun `task and routine notifications open the exact item`() {
        assertEquals("task:t-9", parse(task = "t-9", tab = "activity"))
        assertEquals("routine:r-4", parse(routine = "r-4", tab = "routines"))
    }

    @Test
    fun `approval notification opens that decision not just the tab`() {
        // F-29: the approval id rides its own extra and parses to approval/<id>.
        assertEquals("approval:apr_1", parse(approval = "apr_1", tab = "approvals"))
    }

    @Test
    fun `botbuddy approval deep link parses to the same target`() {
        assertEquals("approval:apr_9", NavTargets.parseDeepLink("botbuddy://approval/apr_9"))
        assertNull(NavTargets.parseDeepLink("botbuddy://task/t_1"))
        assertNull(NavTargets.parseDeepLink(null))
        assertNull(NavTargets.parseDeepLink("https://example.com/approval/x"))
    }

    @Test
    fun `botbuddy vault deep links parse to the manager or one item`() {
        // V-09 (docs/VAULT_PLAN.md §8): the bare link opens the Vault; vault/<id> targets
        // an item (Round B's capture card reuses it).
        assertEquals("vault", NavTargets.parseDeepLink("botbuddy://vault"))
        assertEquals("vault:vlt_9", NavTargets.parseDeepLink("botbuddy://vault/vlt_9"))
        assertNull(NavTargets.parseDeepLink("botbuddy://vault/"))
        assertNull(NavTargets.parseDeepLink("botbuddy://vaults"))
    }

    @Test
    fun `botbuddy bot deep links and extras parse to bots tab or specific bot`() {
        assertEquals("bots", NavTargets.parseDeepLink("botbuddy://bots"))
        assertEquals("bot:bot_42", NavTargets.parseDeepLink("botbuddy://bot/bot_42"))
        assertNull(NavTargets.parseDeepLink("botbuddy://bot/"))
        assertEquals("bot:b-7", NavTargets.parseNavTarget(null, null, "chat", null, null, bot = "b-7"))
        assertEquals("bots", parse(tab = NavTargets.TAB_BOTS))
    }

    @Test
    fun `bare tabs still parse as themselves`() {
        assertEquals("approvals", parse(tab = "approvals"))
        assertEquals("activity", parse(tab = "activity"))
        assertEquals("chat", parse(tab = "chat"))
        assertEquals("tasks", parse(tab = "tasks"))
        assertEquals("routines", parse(tab = "routines"))
        // SP-01 (docs/SKILLS_PHONE_PLAN.md §4.1): the skills tab constant exists for any
        // future sender; no notification or deep link targets it this loop.
        assertEquals("skills", parse(tab = NavTargets.TAB_SKILLS))
        // AP-4 (docs/APPROVAL_POLICY_PLAN.md §6): the rules tab constant maps like skills.
        assertEquals("rules", parse(tab = NavTargets.TAB_RULES))
    }

    @Test
    fun `most specific item outranks the tab extra`() {
        // A sender that carries both a conversation and a tab lands on the conversation;
        // the same for decisions, tasks and routines. (documented priority in NavTargets)
        assertEquals("session:s-1", parse(session = "s-1", task = "t-1", routine = "r-1", approval = "a-1", tab = "approvals"))
        assertEquals("approval:a-1", parse(task = "t-1", routine = "r-1", approval = "a-1", tab = "approvals"))
        assertEquals("task:t-1", parse(task = "t-1", routine = "r-1", tab = "approvals"))
        assertEquals("routine:r-1", parse(routine = "r-1", tab = "approvals"))
    }

    @Test
    fun `unknown tab names still navigate as themselves`() {
        // The tab branch is a pass-through: a future sender must not be dropped.
        assertEquals("somewhere", parse(tab = "somewhere"))
    }
}
