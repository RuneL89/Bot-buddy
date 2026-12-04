package com.botbuddy.mobile

import com.botbuddy.mobile.data.HoldConfirm
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The hold-to-confirm math (APPR-04, gate D-06): the ring fraction the "Always allow"
 * sheet animates is a pure ms-to-fraction mapping pinned here.
 */
class HoldConfirmTest {

    @Test
    fun `hold starts at zero`() {
        assertEquals(0f, HoldConfirm.fraction(0L), 0.0001f)
    }

    @Test
    fun `hold is half done at 300 ms`() {
        assertEquals(0.5f, HoldConfirm.fraction(300L), 0.0001f)
    }

    @Test
    fun `hold completes at 600 ms`() {
        assertEquals(1f, HoldConfirm.fraction(HoldConfirm.HOLD_MS), 0.0001f)
        assertEquals(600L, HoldConfirm.HOLD_MS)
    }

    @Test
    fun `holding longer stays clamped at one`() {
        assertEquals(1f, HoldConfirm.fraction(1_200L), 0.0001f)
        assertEquals(1f, HoldConfirm.fraction(60_000L), 0.0001f)
    }

    @Test
    fun `negative elapsed reads as zero`() {
        // A clock hiccup must not show a partially-filled ring before the press.
        assertEquals(0f, HoldConfirm.fraction(-1L), 0.0001f)
    }

    @Test
    fun `quarter marks land where the haptic ticks fire`() {
        // HoldToAllowButton ticks at each quarter of the ring.
        assertEquals(0.25f, HoldConfirm.fraction(150L), 0.0001f)
        assertEquals(0.75f, HoldConfirm.fraction(450L), 0.0001f)
    }
}
