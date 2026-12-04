package com.botbuddy.mobile

import com.botbuddy.mobile.ui.theme.BgPanel
import com.botbuddy.mobile.ui.theme.Outline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression for VIS-03: the outline must clear WCAG's 3:1 non-text floor on the panel
 * colour. Pure WCAG math; the constants are read from the palette file, which holds plain
 * Compose color values only (no Android framework classes) so this stays a JVM test.
 */
class ContrastTest {

    /** WCAG 2.x relative luminance of an sRGB ARGB int. */
    private fun luminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun `outline token passes 3 to 1 on the panel colour`() {
        // Compose packs an sRGB ARGB int in the upper 32 bits of its ULong value.
        val outline = Outline.value.toLong().ushr(32).toInt()
        val panel = BgPanel.value.toLong().ushr(32).toInt()
        assertEquals(0xFF606B80.toInt(), outline)
        assertEquals(0xFF121620.toInt(), panel)
        val ratio = contrast(outline, panel)
        assertTrue("expected #606B80 on #121620 >= 3.0, got $ratio", ratio >= 3.0)
    }

    @Test
    fun `the old outline really did fail`() {
        // Pins the finding: #242B3A on #121620 was 1.28:1 — the reason the token changed.
        val old = contrast(0xFF242B3A.toInt(), 0xFF121620.toInt())
        assertTrue("old outline should fail 3:1, got $old", old < 3.0)
    }
}
