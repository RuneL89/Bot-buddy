package com.botbuddy.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Four-destination IA map (docs/MULTI_BOT_PLAN.md D-MB-2): Bots · Chat · Tasks · Hub on
 * the bottom bar (landing on Bots); Hub sub-screens (10..22, excluding the Bot
 * sub-screens 20..21) back out to Hub; Bot sub-screens (20..21: wizard, bot settings)
 * back out to Bots; everything unknown falls back to Bots.
 */
class DestinationsTest {

    @Test
    fun `bottom bar is exactly Bots Chat Tasks Hub`() {
        assertEquals(0, Destinations.BOTS)
        assertEquals(1, Destinations.CHAT)
        assertEquals(2, Destinations.TASKS)
        assertEquals(3, Destinations.HUB)
    }

    @Test
    fun `bare tab strings keep resolving to their screens`() {
        assertEquals(Destinations.BOTS, Destinations.resolveTarget("bots"))
        assertEquals(Destinations.CHAT, Destinations.resolveTarget("chat"))
        assertEquals(Destinations.TASKS, Destinations.resolveTarget("tasks"))
        assertEquals(Destinations.ROUTINES, Destinations.resolveTarget("routines"))
    }

    @Test
    fun `approvals and activity strings open their Hub sub-screens`() {
        assertEquals(Destinations.APPROVALS, Destinations.resolveTarget("approvals"))
        assertEquals(Destinations.ACTIVITY, Destinations.resolveTarget("activity"))
        assertTrue(Destinations.isHubSubScreen(Destinations.APPROVALS))
        assertTrue(Destinations.isHubSubScreen(Destinations.ACTIVITY))
    }

    @Test
    fun `unknown or absent targets fall back to Bots`() {
        assertEquals(Destinations.BOTS, Destinations.resolveTarget(null))
        assertEquals(Destinations.BOTS, Destinations.resolveTarget(""))
        assertEquals(Destinations.BOTS, Destinations.resolveTarget("more"))
        assertEquals(Destinations.BOTS, Destinations.resolveTarget("null"))
    }

    @Test
    fun `bottom tabs are not sub-screens`() {
        for (tab in listOf(Destinations.BOTS, Destinations.CHAT, Destinations.TASKS, Destinations.HUB)) {
            assertFalse("tab $tab", Destinations.isHubSubScreen(tab))
            assertFalse("tab $tab", Destinations.isBotSubScreen(tab))
            assertFalse("tab $tab", Destinations.isSubScreen(tab))
        }
    }

    @Test
    fun `every hub sub-screen backs out to the Hub`() {
        for (tab in listOf(
            Destinations.APPROVALS, Destinations.ACTIVITY, Destinations.LAPTOP,
            Destinations.SETTINGS, Destinations.ROUTINES, Destinations.CODING,
            Destinations.REMOTE, Destinations.ABOUT, Destinations.VAULT,
            Destinations.SKILLS_PLUGINS, Destinations.APPROVAL_RULES,
        )) {
            assertEquals("tab $tab", Destinations.HUB, Destinations.backTarget(tab))
        }
    }

    @Test
    fun `bot sub-screens back out to Bots`() {
        assertEquals(20, Destinations.BOT_WIZARD)
        assertEquals(21, Destinations.BOT_SETTINGS)
        for (tab in listOf(Destinations.BOT_WIZARD, Destinations.BOT_SETTINGS)) {
            assertTrue("tab $tab", tab >= 10)
            assertTrue("tab $tab", Destinations.isBotSubScreen(tab))
            assertFalse("tab $tab", Destinations.isHubSubScreen(tab))
            assertEquals("tab $tab", Destinations.BOTS, Destinations.backTarget(tab))
        }
        // AP-4: Hub sub-screens now span 10..22 (bot sub-screens 20..21 stay Bot-owned);
        // higher future ids and the bottom indexes must not misclassify as Hub.
        assertTrue(Destinations.isHubSubScreen(22))
        assertFalse(Destinations.isHubSubScreen(23))
        assertFalse(Destinations.isHubSubScreen(9))
    }

    @Test
    fun `back from a bottom tab stays put (consumed)`() {
        assertEquals(Destinations.BOTS, Destinations.backTarget(Destinations.BOTS))
        assertEquals(Destinations.CHAT, Destinations.backTarget(Destinations.CHAT))
        assertEquals(Destinations.TASKS, Destinations.backTarget(Destinations.TASKS))
        assertEquals(Destinations.HUB, Destinations.backTarget(Destinations.HUB))
    }

    @Test
    fun `all hub and bot sub-screens sit above the bottom indexes`() {
        // The "tab >= 10" test is the navigation's division between bottom and sub-screens;
        // a sub-screen placed below 10 would highlight the wrong bottom item and lose Back.
        for (tab in listOf(
            Destinations.APPROVALS, Destinations.ACTIVITY, Destinations.LAPTOP,
            Destinations.SETTINGS, Destinations.ROUTINES, Destinations.CODING,
            Destinations.REMOTE, Destinations.ABOUT, Destinations.VAULT,
            Destinations.SKILLS_PLUGINS, Destinations.APPROVAL_RULES,
            Destinations.BOT_WIZARD, Destinations.BOT_SETTINGS,
        )) {
            assertTrue("tab $tab", tab >= 10)
        }
    }

    @Test
    fun `skills and plugins is the next hub sub-screen after vault`() {
        // SP-01 (docs/SKILLS_PHONE_PLAN.md §4.1): 19 directly after VAULT = 18.
        assertEquals(Destinations.VAULT + 1, Destinations.SKILLS_PLUGINS)
        assertEquals(Destinations.SKILLS_PLUGINS, Destinations.resolveTarget("skills"))
    }

    @Test
    fun `approval rules is hub sub-screen 22 and backs out to Hub`() {
        // AP-4 (docs/APPROVAL_POLICY_PLAN.md §6): APPROVAL_RULES = 22, Hub-owned. The
        // Bot sub-screens occupy 20..21, so 22 is the next free id after them.
        assertEquals(22, Destinations.APPROVAL_RULES)
        assertEquals(Destinations.BOT_SETTINGS + 1, Destinations.APPROVAL_RULES)
        assertTrue(Destinations.isHubSubScreen(Destinations.APPROVAL_RULES))
        assertFalse(Destinations.isBotSubScreen(Destinations.APPROVAL_RULES))
        assertEquals(Destinations.HUB, Destinations.backTarget(Destinations.APPROVAL_RULES))
        assertEquals(Destinations.APPROVAL_RULES, Destinations.resolveTarget("rules"))
        assertEquals(Destinations.APPROVAL_RULES, Destinations.resolveTarget(NavTargets.TAB_RULES))
    }
}
