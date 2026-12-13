package com.botbuddy.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 8 (R3-01, gate D-07): the three-destination IA's map, pinned on the JVM. The
 * deep-link strings from sprint 1–7 must keep resolving — `approvals` and `activity` now
 * land on Hub sub-screens instead of bottom tabs, but the strings and the screens are the
 * same; everything unknown falls back to Chat.
 */
class DestinationsTest {

    @Test
    fun `bottom bar is exactly Chat Tasks Hub`() {
        assertEquals(0, Destinations.CHAT)
        assertEquals(1, Destinations.TASKS)
        assertEquals(2, Destinations.HUB)
    }

    @Test
    fun `bare tab strings keep resolving to their screens`() {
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
    fun `unknown or absent targets fall back to Chat`() {
        assertEquals(Destinations.CHAT, Destinations.resolveTarget(null))
        assertEquals(Destinations.CHAT, Destinations.resolveTarget(""))
        assertEquals(Destinations.CHAT, Destinations.resolveTarget("more"))
        assertEquals(Destinations.CHAT, Destinations.resolveTarget("null"))
    }

    @Test
    fun `bottom tabs are not sub-screens`() {
        assertFalse(Destinations.isHubSubScreen(Destinations.CHAT))
        assertFalse(Destinations.isHubSubScreen(Destinations.TASKS))
        assertFalse(Destinations.isHubSubScreen(Destinations.HUB))
    }

    @Test
    fun `every hub sub-screen backs out to the Hub`() {
        for (tab in listOf(
            Destinations.APPROVALS, Destinations.ACTIVITY, Destinations.LAPTOP,
            Destinations.SETTINGS, Destinations.ROUTINES, Destinations.CODING,
            Destinations.REMOTE, Destinations.ABOUT, Destinations.VAULT,
            Destinations.SKILLS_PLUGINS,
        )) {
            assertEquals("tab $tab", Destinations.HUB, Destinations.backTarget(tab))
        }
    }

    @Test
    fun `back from a bottom tab stays put (consumed)`() {
        assertEquals(Destinations.CHAT, Destinations.backTarget(Destinations.CHAT))
        assertEquals(Destinations.TASKS, Destinations.backTarget(Destinations.TASKS))
        assertEquals(Destinations.HUB, Destinations.backTarget(Destinations.HUB))
    }

    @Test
    fun `all hub sub-screens sit above the bottom indexes`() {
        // The "tab >= 10" test is the navigation's division between bottom and sub-screens;
        // a sub-screen placed below 10 would highlight the wrong bottom item and lose Back.
        for (tab in listOf(
            Destinations.APPROVALS, Destinations.ACTIVITY, Destinations.LAPTOP,
            Destinations.SETTINGS, Destinations.ROUTINES, Destinations.CODING,
            Destinations.REMOTE, Destinations.ABOUT, Destinations.VAULT,
            Destinations.SKILLS_PLUGINS,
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
}
