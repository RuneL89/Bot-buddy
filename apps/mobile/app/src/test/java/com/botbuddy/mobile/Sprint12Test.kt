package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.optText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 12 (R5): the two pieces of new pure logic — the Quick Settings tile's state
 * word (R5-04) and the once-per-install "first successful reply" hook that times the
 * notification permission prompt (NTF-06). The Android-side wiring (the gate flow, the
 * prompt launch, the tile service) is device code; these tests pin the decisions it
 * depends on so a wording or timing change cannot land silently.
 */
class Sprint12Test {

    @Test
    fun `the tile says Linked when the link is live`() {
        assertEquals("Linked", LinkTileService.linkTileSubtitle(live = true))
    }

    @Test
    fun `the tile says Offline when it is not`() {
        assertEquals("Offline", LinkTileService.linkTileSubtitle(live = false))
    }

    @Test
    fun `the first completed run fires the notification-timing hook`() {
        val chat = ChatStore()
        var fired = 0
        chat.onFirstSuccessfulReply = { fired++ }
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        assertEquals(1, fired)
    }

    @Test
    fun `failed and stopped runs never fire the hook`() {
        val chat = ChatStore()
        var fired = 0
        chat.onFirstSuccessfulReply = { fired++ }
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "failed"))
        chat.onRunFinished(JSONObject().put("sessionId", "s2").put("status", "cancelled"))
        chat.onRunFinished(JSONObject().put("sessionId", "s3")) // unknown status
        assertEquals(0, fired)
    }

    @Test
    fun `the hook fires on every completed run - the app graph makes it once-per-install`() {
        // The store deliberately does not de-duplicate: ConnectionStore.firstReplySeen
        // is the once-guard, so the store staying "dumb" keeps it testable. These cases
        // pin the contract the AppGraph wiring relies on.
        val chat = ChatStore()
        var fired = 0
        chat.onFirstSuccessfulReply = { fired++ }
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        assertEquals(2, fired)
    }

    @Test
    fun `run finished still records the outcome beside the hook`() {
        val chat = ChatStore()
        var fired = 0
        chat.onFirstSuccessfulReply = { fired++ }
        chat.onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "r1"))
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "completed"))
        assertEquals(1, fired)
        assertEquals("s1", chat.outcome.value?.sessionId)
    }

    @Test
    fun `optText stays null-free for the tile-adjacent payloads`() {
        val empty = JSONObject()
        assertEquals("", empty.optText("status"))
    }

    @Test
    fun `the battery prompt fires after the first completed run - never twice`() {
        // F-35: the battery-optimisation ask shares the first-completed-run moment with
        // the notification prompt, with its OWN once-per-install flag — pairing itself
        // fires no system dialog.
        var notifAsked = false
        var batteryAsked = false
        val gates = com.botbuddy.mobile.data.FirstReplyGates(
            notificationSeen = { notifAsked },
            batterySeen = { batteryAsked },
            markNotificationSeen = { notifAsked = true },
            markBatterySeen = { batteryAsked = true },
        )
        assertTrue(!gates.batteryPromptNeeded.value)
        gates.onFirstSuccessfulReply()
        assertTrue(gates.notificationPromptNeeded.value)
        assertTrue(gates.batteryPromptNeeded.value)
        // A second completed run asks for neither — both are once-per-install.
        gates.onFirstSuccessfulReply()
        assertTrue(notifAsked && batteryAsked)
    }
}
