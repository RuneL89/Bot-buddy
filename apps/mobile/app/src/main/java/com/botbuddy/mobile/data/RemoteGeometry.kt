package com.botbuddy.mobile.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure math for Remote v2 (R4-01): the letter-boxed frame's geometry under pinch zoom and
 * pan, tap→frame-fraction mapping, and the trackpad's drag→pointer-delta conversion.
 * No Android types — the JVM unit tests pin every mapping exactly, since a click that
 * lands one row off on the laptop is a click on the owner's real desktop.
 */

/** Zoom/pan state of the frame view. Zoom 1 means "fit"; offsets are box pixels. */
data class RemoteTransform(val zoom: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
    val isZoomed: Boolean get() = zoom > 1.01f
}

/** The drawn (letter-boxed) picture rect inside the view box, in box pixels. */
data class FitRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height

    fun contains(px: Float, py: Float): Boolean =
        px >= left && px <= right && py >= top && py <= bottom
}

/**
 * Where [ContentScale.Fit] draws a frame inside a box: centered, scaled by
 * min(box/frame), null when any dimension is not measurable yet.
 */
fun fitRect(frameW: Int, frameH: Int, boxW: Int, boxH: Int): FitRect? {
    if (frameW <= 0 || frameH <= 0 || boxW <= 0 || boxH <= 0) return null
    val scale = min(boxW.toFloat() / frameW, boxH.toFloat() / frameH)
    val width = frameW * scale
    val height = frameH * scale
    return FitRect((boxW - width) / 2f, (boxH - height) / 2f, width, height)
}

/**
 * The base fit under a zoom transform: the picture scales by [RemoteTransform.zoom] around
 * its own center, then the pan offsets are clamped so the picture never drifts away — when
 * the scaled picture is smaller than the box it snaps back to center; otherwise its edges
 * stop at the box edges. Same math in portrait and landscape; only the box differs.
 */
fun zoomedRect(base: FitRect, transform: RemoteTransform, boxW: Int, boxH: Int): FitRect {
    val zoom = transform.zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
    if (zoom <= 1.0001f) return base
    val width = base.width * zoom
    val height = base.height * zoom
    val centerX = base.left + base.width / 2f
    val centerY = base.top + base.height / 2f
    val left = centerX - width / 2f
    val top = centerY - height / 2f
    // Pan clamp: the drawn rect may travel only until its edge meets the box edge.
    val maxPanX = max(0f, (width - boxW) / 2f)
    val maxPanY = max(0f, (height - boxH) / 2f)
    val panX = transform.offsetX.coerceIn(-maxPanX, maxPanX)
    val panY = transform.offsetY.coerceIn(-maxPanY, maxPanY)
    return FitRect(left + panX, top + panY, width, height)
}

/**
 * A tap in box pixels → a 0..1 (x, y) fraction on the frame, accounting for the letter
 * box AND the current zoom/pan. Null when the tap falls on the empty bars — those must
 * never click the laptop. This is the R0 letter-box fix generalised to zoom.
 */
fun framePointAt(
    px: Float,
    py: Float,
    frameW: Int,
    frameH: Int,
    boxW: Int,
    boxH: Int,
    transform: RemoteTransform = RemoteTransform(),
): Pair<Float, Float>? {
    val base = fitRect(frameW, frameH, boxW, boxH) ?: return null
    val rect = zoomedRect(base, transform, boxW, boxH)
    if (!rect.contains(px, py)) return null
    val x = ((px - rect.left) / rect.width).coerceIn(0f, 1f)
    val y = ((py - rect.top) / rect.height).coerceIn(0f, 1f)
    return x to y
}

/**
 * Trackpad drag (box pixels) → `/remote/move` fractions. The finger distance is divided by
 * the on-screen picture size, so the cursor tracks the finger's proportion of the laptop
 * screen; [gain] > 1 keeps one full-screen sweep comfortably within one thumb-swipe.
 * [streamScale] undoes the host's downscaling (`?s=`) — /remote/move multiplies the
 * fraction by the STREAM's pixel width, which is screenW × scale, so without this the
 * cursor would move slower the lower the chosen frame quality.
 */
fun trackpadDelta(
    dxPx: Float,
    dyPx: Float,
    drawnFrameWidthPx: Float,
    drawnFrameHeightPx: Float,
    gain: Float = TRACKPAD_GAIN,
    streamScale: Float = 1f,
): Pair<Float, Float> {
    if (drawnFrameWidthPx <= 0f || drawnFrameHeightPx <= 0f) return 0f to 0f
    val scale = if (streamScale > 0.05f) streamScale else 1f
    val dxPct = (dxPx / drawnFrameWidthPx) * gain / scale
    val dyPct = (dyPx / drawnFrameHeightPx) * gain / scale
    // Beyond one screen per drag is legitimate with the gain (a fast full-width swipe at
    // a low stream scale); the laptop clamps the cursor at the screen edge anyway.
    return dxPct.coerceIn(-8f, 8f) to dyPct.coerceIn(-8f, 8f)
}

/** Two-finger scroll (box pixels) → the host's wheel delta, signed so drag-down scrolls down. */
fun scrollDelta(dyPx: Float, gain: Float = SCROLL_GAIN): Int =
    (dyPx * gain).toInt().coerceIn(-2000, 2000)

/** Zoom after a pinch event; clamped to the supported range. */
fun clampZoom(zoom: Float): Float = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

/** Whether a gesture's total movement stays within the tap slop (px) for a given duration. */
fun isTap(movedPx: Float, durationMs: Long, slopPx: Float, longPressMs: Long): Boolean =
    abs(movedPx) <= slopPx && durationMs < longPressMs

const val MIN_ZOOM = 1f
const val MAX_ZOOM = 4f
const val TRACKPAD_GAIN = 1.6f
const val SCROLL_GAIN = 1.5f

/** Small helper for gesture code: distance between two points. */
fun distance(ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = ax - bx
    val dy = ay - by
    return max(abs(dx), abs(dy))
}

/**
 * On-screen keyboard (R4-01): composer old→new text → the keystrokes that reproduce it on
 * the laptop. Literal text chunks to type, plus a single "\b" marker per deletion. IMEs
 * contract as well as append (autocorrect, swipe edits), so an append-only assumption
 * would type wrong text — every field change is diffed against what was sent last.
 */
fun typingDiff(old: String, new: String): List<String> {
    val out = mutableListOf<String>()
    var prefix = 0
    val common = min(old.length, new.length)
    while (prefix < common && old[prefix] == new[prefix]) prefix++
    var backspaces = old.length - prefix
    while (backspaces-- > 0) out.add("\b")
    val appended = new.substring(prefix)
    if (appended.isNotEmpty()) out.add(appended)
    return out
}
