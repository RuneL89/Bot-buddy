package com.botbuddy.mobile

import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.topBarMoodFor
import org.junit.Assert.assertEquals
import org.junit.Test

/** Sprint 8 (plan §3.3): the top-bar mascot says offline, alert, or nothing — nothing else. */
class TopBarMoodTest {

    @Test
    fun `a down link wins over everything`() {
        assertEquals(Mood.OFFLINE, topBarMoodFor(linkLive = false, pendingDecisions = 3))
        assertEquals(Mood.OFFLINE, topBarMoodFor(linkLive = false, pendingDecisions = 0))
    }

    @Test
    fun `pending decisions make the mascot alert`() {
        assertEquals(Mood.ALERT, topBarMoodFor(linkLive = true, pendingDecisions = 1))
        assertEquals(Mood.ALERT, topBarMoodFor(linkLive = true, pendingDecisions = 5))
    }

    @Test
    fun `quiet and connected is idle`() {
        assertEquals(Mood.IDLE, topBarMoodFor(linkLive = true, pendingDecisions = 0))
    }
}
