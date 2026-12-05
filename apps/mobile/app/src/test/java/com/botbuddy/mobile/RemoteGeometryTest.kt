package com.botbuddy.mobile

import com.botbuddy.mobile.data.RemoteTransform
import com.botbuddy.mobile.data.clampZoom
import com.botbuddy.mobile.data.fitRect
import com.botbuddy.mobile.data.framePointAt
import com.botbuddy.mobile.data.isTap
import com.botbuddy.mobile.data.scrollDelta
import com.botbuddy.mobile.data.trackpadDelta
import com.botbuddy.mobile.data.typingDiff
import com.botbuddy.mobile.data.zoomedRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 11 (R4-01) pure remote geometry: the letter-box fix generalised to pinch zoom and
 * pan, the trackpad's drag→pointer math, and the landscape aspect fit. A 1920×1080 frame
 * (16:9) in boxes of both orientations is the reference case — a click that maps one row
 * off lands on the owner's real desktop.
 */
class RemoteGeometryTest {

    private val frameW = 1920
    private val frameH = 1080

    @Test
    fun `fit letterboxes a wide frame in a taller box`() {
        // 320×640 box: width-limited (320/1920 = 0.1667), drawn 320×180, bars of 230 total.
        val rect = fitRect(frameW, frameH, 320, 640)!!
        assertEquals(0f, rect.left)
        assertEquals(320f, rect.width)
        assertEquals(180f, rect.height)
        assertEquals(230f, rect.top)
    }

    @Test
    fun `landscape box still centers the picture`() {
        // Rotated phone (~640×320): height-limited (320/1080), drawn 568.9×320.
        val rect = fitRect(frameW, frameH, 640, 320)!!
        assertEquals(320f, rect.height)
        assertEquals(320f * 1920f / 1080f, rect.width, 0.01f)
        assertEquals((640 - rect.width) / 2f, rect.left, 0.01f)
        assertEquals(0f, rect.top)
        // The mapping is identical in both orientations for a tap inside the picture.
        val point = framePointAt(320f, 160f, frameW, frameH, 640, 320)!!
        assertEquals(0.5f, point.first, 0.001f)
        assertEquals(0.5f, point.second, 0.001f)
    }

    @Test
    fun `tap on the empty bars is ignored, tap inside maps to the frame`() {
        val boxW = 320
        val boxH = 640
        // Bars: top 0..230 and bottom 410..640.
        assertNull(framePointAt(160f, 100f, frameW, frameH, boxW, boxH))
        assertNull(framePointAt(160f, 500f, frameW, frameH, boxW, boxH))
        val point = framePointAt(80f, 320f, frameW, frameH, boxW, boxH)!!
        assertEquals(0.25f, point.first, 0.001f)
        assertEquals(0.5f, point.second, 0.001f)
    }

    @Test
    fun `zoom by two doubles the picture around its center`() {
        val base = fitRect(frameW, frameH, 320, 640)!!
        val zoomed = zoomedRect(base, RemoteTransform(zoom = 2f), 320, 640)
        assertEquals(base.width * 2f, zoomed.width)
        assertEquals(base.height * 2f, zoomed.height)
        // Center stays put when offsets are zero.
        assertEquals(base.left + base.width / 2f, zoomed.left + zoomed.width / 2f)
        assertEquals(base.top + base.height / 2f, zoomed.top + zoomed.height / 2f)
    }

    @Test
    fun `tap maps through zoom and pan`() {
        val boxW = 320
        val boxH = 640
        val base = fitRect(frameW, frameH, boxW, boxH)!!
        // zoom 2×, panned fully right (clamp = 160): picture 640×360 sits at left 0, top 140.
        val transform = RemoteTransform(zoom = 2f, offsetX = 160f, offsetY = 0f)
        val zoomed = zoomedRect(base, transform, boxW, boxH)
        assertEquals(0f, zoomed.left)
        assertEquals(140f, zoomed.top)
        // Box point (0, 140) is now exactly the picture's top-left corner → frame (0, 0);
        // the box's center maps to a quarter across the zoomed picture.
        val corner = framePointAt(0f, 140f, frameW, frameH, boxW, boxH, transform)!!
        assertEquals(0f, corner.first, 0.0001f)
        assertEquals(0f, corner.second, 0.0001f)
        val center = framePointAt(160f, 320f, frameW, frameH, boxW, boxH, transform)!!
        assertEquals(0.25f, center.first, 0.001f)
        assertEquals(0.5f, center.second, 0.001f)
        // Outside the ZOOMED picture (on the bars the zoom created): ignored.
        assertNull(framePointAt(160f, 100f, frameW, frameH, boxW, boxH, transform))
    }

    @Test
    fun `pan is clamped so the picture never leaves the box`() {
        val base = fitRect(frameW, frameH, 320, 640)!!
        // Absurd pan requests are pulled back to the picture-edge clamp. Horizontal: the
        // zoomed picture (640) may travel ±160 → left lands at 0. Vertical: the zoomed
        // picture (360) is still SHORTER than the box, so no vertical pan is allowed at all.
        val clamped = zoomedRect(base, RemoteTransform(zoom = 2f, offsetX = 10_000f, offsetY = -10_000f), 320, 640)
        assertEquals(0f, clamped.left)
        assertEquals(140f, clamped.top)
        // At zoom 1 any offset is meaningless — the base fit comes back.
        val unzoomed = zoomedRect(base, RemoteTransform(zoom = 1f, offsetX = 500f), 320, 640)
        assertEquals(base, unzoomed)
    }

    @Test
    fun `zoom is bounded 1 to 4`() {
        assertEquals(1f, clampZoom(0.2f))
        assertEquals(4f, clampZoom(9f))
        assertEquals(2.5f, clampZoom(2.5f))
    }

    @Test
    fun `trackpad drag converts finger pixels to pointer fractions`() {
        // Full-width swipe (320 px on a 320-wide picture) with the default 1.6× gain:
        // 1.0 of the screen width.
        val (dx, dy) = trackpadDelta(320f, 0f, 320f, 180f)
        assertEquals(1.6f, dx, 0.001f)
        assertEquals(0f, dy, 0.001f)
        // Low-quality stream (scale 0.6) needs a bigger fraction for the same real movement.
        val (ldx, _) = trackpadDelta(320f, 0f, 320f, 180f, streamScale = 0.6f)
        assertEquals(1.6f / 0.6f, ldx, 0.001f)
        // Degenerate picture size contributes nothing.
        assertEquals(0f to 0f, trackpadDelta(50f, 50f, 0f, 0f))
    }

    @Test
    fun `scroll and tap classification helpers`() {
        assertEquals(300, scrollDelta(200f))
        assertEquals(-150, scrollDelta(-100f))
        assertEquals(2000, scrollDelta(50_000f))
        assertTrue(isTap(0f, 100, 12f, 400))
        assertTrue(!isTap(40f, 100, 12f, 400))
        assertTrue(!isTap(0f, 900, 12f, 400))
    }

    @Test
    fun `typing diff yields appended text and backspace markers`() {
        assertEquals(listOf("hello"), typingDiff("", "hello"))
        assertEquals(listOf("\b"), typingDiff("hello", "hell"))
        assertEquals(listOf(" world"), typingDiff("hello", "hello world"))
        // Autocorrect-style edit "teh" → "the": two backspaces, then the corrected tail.
        assertEquals(listOf("\b", "\b", "he"), typingDiff("teh", "the"))
        assertEquals(emptyList<String>(), typingDiff("same", "same"))
        // Pure insertion in the middle diffs from the divergence point: "ac" → "abc"
        // re-types from position 2 — one backspace, then "bc".
        assertEquals(listOf("\b", "bc"), typingDiff("ac", "abc"))
    }
}
