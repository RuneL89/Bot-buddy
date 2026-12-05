package com.botbuddy.mobile.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.ui.theme.Coral
import com.botbuddy.mobile.ui.theme.Cyan
import com.botbuddy.mobile.ui.theme.MascotBodyBottom
import com.botbuddy.mobile.ui.theme.MascotBodyEdge
import com.botbuddy.mobile.ui.theme.MascotBodyTop
import com.botbuddy.mobile.ui.theme.MascotEdge
import com.botbuddy.mobile.ui.theme.MascotHeadBottom
import com.botbuddy.mobile.ui.theme.MascotHeadTop
import com.botbuddy.mobile.ui.theme.MascotMouth
import com.botbuddy.mobile.ui.theme.Warn
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Buddy, the desktop's mascot, ported 1 : 1 to a Compose Canvas (owner requirement REQ-01,
 * plan §5.4). Everything is drawn in a 100 × 100 unit space scaled to [size] — no image
 * assets — so the same drawing is sharp at 28 dp beside replies and 96 dp on the welcome
 * screen. Positions follow the anatomy table's percentages; the desktop's fixed-pixel
 * glows are expressed in the same units so they scale with the mascot.
 *
 * Rules honoured here: exactly one mascot per screen animates (callers pass `animated`
 * only for the live one); animation also stops when the system animations are off or the
 * app is not in the foreground; the Canvas carries no semantics label — every mood is
 * stated in words by the composable beside it.
 */
@Composable
fun BuddyMascot(
    mood: Mood,
    size: Dp,
    animated: Boolean,
    modifier: Modifier = Modifier,
    // F-28: the welcome mascot is tappable — a tap plays a spring hop. Null = not
    // interactive (avatars beside replies stay inert). Respects remove-animations.
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val systemAnimations = remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        }.getOrDefault(true)
    }
    // "App resumed" for animation purposes: the activity is at least started (visible).
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val anim = animated && systemAnimations && lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    // The desktop's idle bob runs under idle/listening/speaking; alert is still after its
    // entrance bounce, and happy/concerned/offline hold a fixed expression.
    val bobbing = anim && mood in setOf(Mood.IDLE, Mood.LISTENING, Mood.SPEAKING)
    val bob = if (bobbing) {
        rememberInfiniteTransition(label = "mascot-bob").animateFloat(
            initialValue = 0f,
            targetValue = -1f,
            animationSpec = infiniteRepeatable(tween(2250, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bob",
        )
    } else null
    val blinking = anim && mood in setOf(Mood.IDLE, Mood.LISTENING)
    val blink = if (blinking) {
        rememberInfiniteTransition(label = "mascot-blink").animateFloat(
            initialValue = 1f,
            targetValue = 1f,
            // A short dip roughly every 3.2 s — the desktop's blink-eye cycle.
            animationSpec = infiniteRepeatable(
                keyframes {
                    durationMillis = 3200
                    1f at 0 using LinearEasing
                    1f at 2800
                    0.08f at 2920
                    1f at 3040
                },
            ),
            label = "blink",
        )
    } else null
    val pulsing = anim && mood == Mood.LISTENING
    val pulse = if (pulsing) {
        rememberInfiniteTransition(label = "mascot-pulse").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pulse",
        )
    } else null
    val talking = anim && mood == Mood.SPEAKING
    val mouth = if (talking) {
        rememberInfiniteTransition(label = "mascot-mouth").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "mouth",
        )
    } else null
    // ALERT's entrance: a short double-bounce (two quick hops), then the figure holds still.
    val bounce = remember { Animatable(0f) }
    LaunchedEffect(mood, anim) {
        if (anim && mood == Mood.ALERT) {
            bounce.snapTo(0f)
            bounce.animateTo(
                1f,
                keyframes {
                    durationMillis = 280
                    0f at 0
                    -1.6f at 70 using FastOutSlowInEasing
                    0f at 140
                    -1.2f at 210
                    0f at 280
                },
            )
        } else {
            bounce.snapTo(0f)
        }
    }

    // F-28: the welcome hop — one spring bounce per tap (monotonically rising trigger so
    // repeated taps replay), skipped entirely when the system animations are off.
    val hop = remember { Animatable(0f) }
    var hopTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(hopTrigger, anim) {
        if (hopTrigger > 0 && anim) {
            hop.snapTo(0f)
            hop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 380f))
            hop.snapTo(0f)
        }
    }

    val drawModifier = if (onClick != null) {
        modifier
            .size(size)
            .clickable { hopTrigger = hopTrigger + 1; onClick() }
    } else {
        modifier.size(size)
    }
    Canvas(modifier = drawModifier) {
        // Animated values are read only inside this draw lambda, so an animated mascot
        // invalidates drawing — never composition.
        val u = this.size.minDimension / 100f
        val bobPx = (bob?.value ?: 0f) * u * 2f // plan §5.4: bob amplitude ±2 % of the box
        val bouncePx = bounce.value * u
        val hopPx = -hop.value * u * 12f // the hop lifts Buddy ~12 % of his box
        translate(top = bobPx + bouncePx + hopPx) {
            drawBuddy(mood, u, blinkValue = blink?.value ?: 1f, pulseValue = pulse?.value ?: 0f, mouthValue = 1f - (mouth?.value ?: 0f))
        }
    }
}

/** The head, with its per-corner radii: 42/42/38/38 % horizontal, 48/48/42/42 % vertical. */
private fun headOutline(u: Float): RoundRect {
    val rect = Rect(u * 12f, u * 16f, u * 88f, u * 74f)
    val rxTop = u * 76f * 0.42f
    val rxBottom = u * 76f * 0.38f
    val ryTop = u * 58f * 0.48f
    val ryBottom = u * 58f * 0.42f
    return RoundRect(
        rect,
        topLeft = CornerRadius(rxTop, ryTop),
        topRight = CornerRadius(rxTop, ryTop),
        bottomRight = CornerRadius(rxBottom, ryBottom),
        bottomLeft = CornerRadius(rxBottom, ryBottom),
    )
}

private fun pathOf(roundRect: RoundRect): Path = Path().apply { addRoundRect(roundRect) }

private fun DrawScope.drawBuddy(mood: Mood, u: Float, blinkValue: Float, pulseValue: Float, mouthValue: Float) {
    val edgeStroke = Stroke(width = 1.dp.toPx())

    // ----- antenna stalk (centred, 4 % × 20 %) + coral tip -----
    drawRoundRect(
        color = MascotEdge,
        topLeft = Offset(u * 48f, u * 5f),
        size = Size(u * 4f, u * 15f),
        cornerRadius = CornerRadius(u * 2f, u * 2f),
    )
    val tipColor = when (mood) {
        Mood.ALERT -> Warn
        Mood.CONCERNED -> MascotEdge // dim antenna
        else -> Coral
    }
    val tipCenter = Offset(u * 50f, u * 3.4f)
    // Glow scales with the mascot: base ~10 units, the listening pulse reaches ~16.
    val glowRadius = u * when (mood) {
        Mood.LISTENING -> 10f + 6f * pulseValue
        Mood.SPEAKING -> 12f
        Mood.IDLE, Mood.HAPPY -> 8f
        else -> 0f
    }
    if (glowRadius > 0f) {
        drawCircle(
            brush = Brush.radialGradient(
                listOf(tipColor.copy(alpha = 0.45f), Color.Transparent),
                tipCenter,
                glowRadius,
            ),
            radius = glowRadius,
            center = tipCenter,
        )
    }
    drawOval(color = tipColor, topLeft = Offset(u * 42f, u * 0.4f), size = Size(u * 16f, u * 6f))

    // ----- head (12/16 → 88/74, gradient at ~155°, 1 dp edge, inner highlight, shadow) -----
    val head = headOutline(u)
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.25f), // cheap stand-in for the desktop's drop shadow
        topLeft = Offset(head.left, head.top + u * 1.5f),
        size = Size(head.width, head.height),
        cornerRadius = head.topLeftCornerRadius,
    )
    val angle = Math.toRadians(155.0)
    val dir = Offset(sin(angle).toFloat(), -cos(angle).toFloat()) // CSS 155° points down-right
    val halfDiag = sqrt(head.width * head.width + head.height * head.height) / 2f
    val mid = Offset((head.left + head.right) / 2f, (head.top + head.bottom) / 2f)
    drawPath(
        pathOf(head),
        brush = Brush.linearGradient(listOf(MascotHeadTop, MascotHeadBottom), start = mid - dir * halfDiag, end = mid + dir * halfDiag),
    )
    drawPath(pathOf(head), color = MascotEdge, style = edgeStroke)
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.08f), Color.Transparent),
            startY = head.top,
            endY = head.top + head.height * 0.4f,
        ),
        topLeft = Offset(head.left + u * 2f, head.top + u * 1.5f),
        size = Size(head.width - u * 4f, head.height * 0.35f),
        cornerRadius = head.topLeftCornerRadius,
    )

    // ----- eyes (of the head: top 40 %, 13 % × 22 %, 24 % in from each side) -----
    val eyeW = u * 76f * 0.13f
    val eyeH = u * 58f * 0.22f
    val eyeTop = u * 16f + u * 58f * 0.40f
    val eyeCY = eyeTop + eyeH / 2f
    val eyeCXs = listOf(
        u * 12f + u * 76f * 0.24f + eyeW / 2f,
        u * 12f + u * 76f * 0.63f + eyeW / 2f, // right edge 24 % from the head's right side
    )
    val wide = if (mood == Mood.ALERT) 1.15f else 1f
    val heightFactor = when {
        mood == Mood.CONCERNED -> 0.45f // half closed
        else -> blinkValue.coerceIn(0.08f, 1f)
    }
    for (eyeCX in eyeCXs) {
        when (mood) {
            Mood.HAPPY -> drawArc( // eyes as arcs (∩)
                color = Cyan,
                topLeft = Offset(eyeCX - eyeW / 2f, eyeCY - eyeH * 0.2f),
                size = Size(eyeW, eyeH * 0.9f),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                style = Stroke(width = u * 2.2f, cap = StrokeCap.Round),
            )
            Mood.OFFLINE -> drawLine( // eyes as dashes
                color = Cyan,
                start = Offset(eyeCX - eyeW * 0.55f, eyeCY),
                end = Offset(eyeCX + eyeW * 0.55f, eyeCY),
                strokeWidth = u * 2.2f,
                cap = StrokeCap.Round,
            )
            else -> {
                val h = eyeH * heightFactor * wide
                val w = eyeW * wide
                val eyeCenter = Offset(eyeCX, eyeCY)
                if (mood != Mood.CONCERNED) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Cyan.copy(alpha = if (mood == Mood.SPEAKING) 0.5f else 0.4f), Color.Transparent),
                            eyeCenter,
                            w * 2.4f,
                        ),
                        radius = w * 2.4f,
                        center = eyeCenter,
                    )
                }
                drawOval(
                    color = Cyan,
                    topLeft = Offset(eyeCX - w / 2f, eyeCY - h / 2f),
                    size = Size(w, h),
                )
            }
        }
    }

    // ----- mouth (of the head: left 42 %, bottom 18 %, 16 % × 7 %) -----
    val mouthLeft = u * 12f + u * 76f * 0.42f
    val mouthW = u * 76f * 0.16f
    val mouthBottom = u * 74f - u * 58f * 0.18f
    val mouthH = u * 58f * 0.07f
    val strokePx = (1.5f * u).coerceAtLeast(1.dp.toPx())
    when (mood) {
        Mood.CONCERNED -> drawLine( // flat mouth
            color = MascotMouth,
            start = Offset(mouthLeft, mouthBottom - mouthH / 2f),
            end = Offset(mouthLeft + mouthW, mouthBottom - mouthH / 2f),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
        Mood.HAPPY -> drawArc( // wider smile
            color = MascotMouth,
            topLeft = Offset(mouthLeft - (mouthW * 0.35f) / 2f, mouthBottom - mouthH * 1.4f),
            size = Size(mouthW * 1.35f, mouthH * 1.4f),
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
        else -> drawArc( // smile: bottom half-ellipse; speaking opens/closes it gently
            color = MascotMouth,
            topLeft = Offset(mouthLeft, mouthBottom - mouthH * (if (mood == Mood.SPEAKING) 0.5f + 0.9f * mouthValue else 1f)),
            size = Size(mouthW, mouthH * (if (mood == Mood.SPEAKING) 0.5f + 0.9f * mouthValue else 1f)),
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }

    // ----- body (left 26 %, bottom 2 %, 48 % × 22 %, radii 45/45/30/30 %) -----
    val bodyRect = Rect(u * 26f, u * 76f, u * 74f, u * 98f)
    val body = RoundRect(
        bodyRect,
        topLeft = CornerRadius(u * 48f * 0.45f, u * 22f * 0.45f),
        topRight = CornerRadius(u * 48f * 0.45f, u * 22f * 0.45f),
        bottomRight = CornerRadius(u * 48f * 0.30f, u * 22f * 0.30f),
        bottomLeft = CornerRadius(u * 48f * 0.30f, u * 22f * 0.30f),
    )
    drawPath(
        pathOf(body),
        brush = Brush.verticalGradient(listOf(MascotBodyTop, MascotBodyBottom), startY = bodyRect.top, endY = bodyRect.bottom),
    )
    drawPath(pathOf(body), color = MascotBodyEdge, style = edgeStroke)
}
