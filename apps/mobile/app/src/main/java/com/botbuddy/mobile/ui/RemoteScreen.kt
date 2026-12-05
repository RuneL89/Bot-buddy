package com.botbuddy.mobile.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.RemoteTransform
import com.botbuddy.mobile.data.TasksStore
import com.botbuddy.mobile.data.clampZoom
import com.botbuddy.mobile.data.distance
import com.botbuddy.mobile.data.fitRect
import com.botbuddy.mobile.data.framePointAt
import com.botbuddy.mobile.data.isTap
import com.botbuddy.mobile.data.scrollDelta
import com.botbuddy.mobile.data.trackpadDelta
import com.botbuddy.mobile.data.typingDiff
import com.botbuddy.mobile.ui.hapticSendTick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import org.json.JSONObject
import kotlin.math.abs

/**
 * Remote v2 (R4-01): the laptop's live screen with two input modes —
 *  • Direct: tap = left click where you tapped, long-press = right click, pinch zooms
 *    1–4×, drag pans while zoomed, double-tap resets the view. Two-finger drag scrolls.
 *  • Trackpad: drag moves the pointer (relative deltas), tap = left click at the pointer,
 *    long-press = right click, two-finger drag scrolls. The toggle persists in prefs.
 * Frames arrive over one NDJSON stream (HW-5) with polling fallback; a pulse marks where a
 * click was sent (REM-05); the on-screen keyboard row types through the real IME (REM-06).
 */
@Composable
fun RemoteScreen(
    api: ApiClient,
    tasks: TasksStore,
    onToast: (String) -> Unit,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    var frameBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var frameDims by remember { mutableStateOf(0 to 0) }
    var error by remember { mutableStateOf("") }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var transform by remember { mutableStateOf(RemoteTransform()) }
    var keyboardOpen by remember { mutableStateOf(false) }
    var keyboardText by remember { mutableStateOf("") }
    var qualityMenu by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(FrameQuality.MEDIUM) }
    // Click acknowledgement (plan §4.10): while one click is in flight the next tap is
    // ignored — the owner used to double-tap without knowing the first landed.
    var clickBusy by remember { mutableStateOf(false) }
    var pulse by remember { mutableStateOf<Offset?>(null) }
    var pulseKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val prefs = remember { context.getSharedPreferences("botbuddy_ui", Context.MODE_PRIVATE) }
    var trackpad by remember { mutableStateOf(prefs.getBoolean(PREF_TRACKPAD, false)) }

    // TASK-03, the round trip's far side: a task card sent the owner here. The banner
    // says WHICH task while control lasts; leaving this screen (Back → Hub → Tasks) is
    // the hand-back — the store records "You took control" on that task's timeline.
    val handoff by tasks.handoff.collectAsState()
    DisposableEffect(Unit) {
        onDispose { tasks.handbackFromRemote() }
    }

    // ---- frame feed (HW-5): one NDJSON stream, polling fallback, reused bitmaps ----
    // F-12: the stream state is honest — WHEN a frame last arrived ([lastFrameAt]) and
    // whether that is stale ([frameStale], >3 s silent after having played). A frozen
    // frame must never sit under a "live" label, and the effect keys on the connection
    // so the stream RESTARTS when the link returns instead of dying with the first drop.
    var everPlayed by remember { mutableStateOf(false) }
    var lastFrameAt by remember { mutableLongStateOf(0L) }
    var frameStale by remember { mutableStateOf(false) }
    var errorExpanded by remember { mutableStateOf(false) }
    var streamRetry by remember { mutableIntStateOf(0) }
    DisposableEffect(quality, linkLive, streamRetry) {
        val call: Call = api.streamCall("/remote/stream${quality.query}")
        val reuse = arrayOfNulls<android.graphics.Bitmap>(1)
        fun show(line: String) {
            runCatching {
                val payload = JSONObject(line)
                val jpeg = Base64.decode(payload.optString("jpeg"), Base64.DEFAULT)
                val w = payload.optInt("w")
                val h = payload.optInt("h")
                val bitmap = decodeFrameBitmap(jpeg, w, h, reuse[0])
                if (bitmap != null) {
                    // ENG-04: reuse[0] IS the previous frame's bitmap — no new allocation.
                    reuse[0] = bitmap
                    frameBitmap = bitmap
                    frameDims = w to h
                    error = ""
                    everPlayed = true
                    lastFrameAt = System.currentTimeMillis()
                    frameStale = false
                }
            }
        }
        val job = scope.launch(Dispatchers.IO) {
            var streamed = false
            runCatching {
                call.execute().use { response ->
                    if (!response.isSuccessful) return@use
                    streamed = true
                    val source = response.body?.source() ?: return@use
                    while (isActive) {
                        val line = source.readUtf8Line() ?: break
                        show(line)
                    }
                }
            }
            if (isActive && !streamed) {
                // Older host (no HW-5 route yet) or a transient refusal: poll instead.
                while (isActive) {
                    val started = System.currentTimeMillis()
                    runCatching { JSONObject(api.request("/remote/screen${quality.query}")) }
                        .onSuccess { payload -> show(payload.toString()) }
                        .onFailure { error = it.message ?: "stream unavailable" }
                    val elapsed = System.currentTimeMillis() - started
                    kotlinx.coroutines.delay(maxOf(150, 500 - elapsed))
                }
            }
        }
        onDispose {
            // A blocking read only unblocks through the call being cancelled.
            call.cancel()
            job.cancel()
        }
    }
    // F-12: the staleness clock — 1 Hz while a stream has played, so the label flips to
    // "Not live — stream paused" within seconds of frames stopping.
    LaunchedEffect(everPlayed) {
        while (everPlayed) {
            kotlinx.coroutines.delay(1_000)
            frameStale = lastFrameAt > 0L && System.currentTimeMillis() - lastFrameAt > STALE_AFTER_MS
        }
    }

    // ---- click pulse (REM-05): a short expanding ring where the tap landed ----
    val pulseProgress = remember { Animatable(1f) }
    LaunchedEffect(pulseKey) {
        if (pulseKey == 0) return@LaunchedEffect
        pulseProgress.snapTo(0f)
        pulseProgress.animateTo(1f, tween(400))
        pulse = null
    }

    fun postInput(path: String, body: JSONObject) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { JSONObject(api.request(path, "POST", body)) } }
                .onFailure { onToast(it.message ?: "failed") }
        }
    }

    /** A click with the in-flight pause; [at] is the box position for the pulse overlay. */
    fun postClick(body: JSONObject, at: Offset?) {
        if (clickBusy) return
        clickBusy = true
        if (at != null) {
            pulse = at
            pulseKey++
        }
        view.hapticSendTick()
        scope.launch {
            // Hardened (sprint-11 verifier): a hung POST must never wedge clickBusy —
            // every tap afterwards would be silently dropped. Timeout, then always release.
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    kotlinx.coroutines.withTimeout(5_000) {
                        JSONObject(api.request("/remote/click", "POST", body))
                    }
                }
            }
            clickBusy = false
            result.onFailure { onToast(it.message ?: "click failed") }
        }
    }

    fun clickAt(xPct: Float, yPct: Float, right: Boolean, at: Offset) {
        postClick(
            JSONObject()
                .put("xPct", xPct.toDouble())
                .put("yPct", yPct.toDouble())
                .put("button", if (right) "right" else "left"),
            at,
        )
    }

    /** Trackpad tap: no fractions, the host clicks where the pointer already is. */
    fun clickAtCursor(right: Boolean, at: Offset) {
        postClick(JSONObject().put("button", if (right) "right" else "left"), at)
    }

    fun moveBy(dxPct: Float, dyPct: Float) {
        postInput("/remote/move", JSONObject().put("dxPct", dxPct.toDouble()).put("dyPct", dyPct.toDouble()))
    }

    fun scrollBy(delta: Int) {
        postInput("/remote/scroll", JSONObject().put("delta", delta))
    }

    fun sendKey(name: String) {
        postInput("/remote/key", JSONObject().put("key", name))
    }

    Column(modifier = Modifier.fillMaxSize().padding(if (landscape) 4.dp else 8.dp)) {
        // Shared shell header (sprint 8): mascot + title + pill; the stream state rides along.
        ShellTopBar(
            title = "Remote",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        ) {
            // F-12: the status word tells the truth — "live" only while frames arrive.
            Text(
                when {
                    error.isNotEmpty() -> "stream error"
                    frameStale -> "paused"
                    everPlayed -> "live"
                    else -> "connecting"
                },
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    error.isNotEmpty() || frameStale -> MaterialTheme.colorScheme.error
                    everPlayed -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        // F-12: the WHOLE error, one tap to expand, with the Retry that restarts the stream —
        // the top bar's 40-character slice said nothing an owner could act on.
        if (error.isNotEmpty() || frameStale) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (frameStale) {
                        Text(
                            "Not live — stream paused",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (error.isNotEmpty()) {
                        Text(
                            error,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = if (errorExpanded) 8 else 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clickable { errorExpanded = !errorExpanded }
                                .semantics {
                                    contentDescription =
                                        "Stream error. Tap to ${if (errorExpanded) "collapse" else "expand"}"
                                },
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { streamRetry++; frameStale = false }) { Text("Retry") }
            }
        }
        // In landscape the hint line would eat frame height (REM-04/REM-06) — hide it there.
        if (!landscape) {
            Text(
                if (trackpad) {
                    "Trackpad: drag = move · tap = click · long-press = right click · two fingers = scroll."
                } else {
                    "Direct: tap = click · long-press = right click · pinch zooms, double-tap resets. Works while the Windows session is unlocked."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        handoff?.let { active ->
            Spacer(Modifier.height(6.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Taking control of ${active.title}" },
            ) {
                Text(
                    "Taking control of: ${active.title}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
        Spacer(Modifier.height(if (landscape) 2.dp else 6.dp))

        val bitmap = frameBitmap
        if (bitmap != null) {
            val pulseColor = MaterialTheme.colorScheme.secondary
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { boxSize = it }
                        // Restarting the gesture parser on mode or zoomed-state change only
                        // ever drops an in-flight gesture; all state lives in snapshot vars.
                        .pointerInput(trackpad, transform.isZoomed) {
                            // Double-tap state must survive ACROSS gestures to be a double tap.
                            var lastTapUpAt = 0L
                            var lastTapX = 0f
                            var lastTapY = 0f
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val start = down.position
                                val startTime = down.uptimeMillis
                                var lastEventTime = startTime
                                var movedPx = 0f
                                var multiTouch = false
                                var longPressSent = false
                                var moveAccX = 0f
                                var moveAccY = 0f
                                var lastMovePost = 0L
                                var scrollAccumY = 0f
                                var lastScrollPost = 0L
                                var gestureEnded = false
                                val slop = viewConfiguration.touchSlop

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    lastEventTime = event.changes.maxOf { it.uptimeMillis }
                                    if (pressed.isEmpty()) {
                                        gestureEnded = true
                                        break
                                    }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        if (trackpad) {
                                            // REM-04: two-finger drag scrolls the laptop. Drag
                                            // down = Windows wheel down (negative delta).
                                            scrollAccumY += pressed[1].positionChange().y
                                            val now = lastEventTime
                                            if (abs(scrollAccumY) > 2f && now - lastScrollPost >= 60L) {
                                                scrollBy(scrollDelta(-scrollAccumY))
                                                scrollAccumY = 0f
                                                lastScrollPost = now
                                            }
                                        } else {
                                            // Direct mode: pinch zoom + pan around the centroid.
                                            val zoomChange = event.calculateZoom()
                                            val pan = event.calculatePan()
                                            if (zoomChange != 1f || pan != Offset.Zero) {
                                                val newZoom = clampZoom(transform.zoom * zoomChange)
                                                transform = if (newZoom <= 1.0001f) {
                                                    RemoteTransform() // back to fit: offsets are meaningless
                                                } else {
                                                    RemoteTransform(
                                                        zoom = newZoom,
                                                        offsetX = transform.offsetX + pan.x,
                                                        offsetY = transform.offsetY + pan.y,
                                                    )
                                                }
                                            }
                                        }
                                        pressed.forEach { it.consume() }
                                        continue
                                    }
                                    val change = pressed[0]
                                    val delta = change.positionChange()
                                    movedPx += abs(delta.x) + abs(delta.y)
                                    if (trackpad) {
                                        // One-finger drag = relative pointer move, throttled to
                                        // ~25 posts/s so the laptop's input queue is not flooded.
                                        moveAccX += delta.x
                                        moveAccY += delta.y
                                        val base = fitRect(frameDims.first, frameDims.second, boxSize.width, boxSize.height)
                                        if (base != null && (moveAccX != 0f || moveAccY != 0f) &&
                                            lastEventTime - lastMovePost >= 40L
                                        ) {
                                            val (dxPct, dyPct) = trackpadDelta(
                                                moveAccX, moveAccY, base.width, base.height, streamScale = quality.s,
                                            )
                                            moveBy(dxPct, dyPct)
                                            moveAccX = 0f
                                            moveAccY = 0f
                                            lastMovePost = lastEventTime
                                        }
                                        change.consume()
                                    } else if (transform.isZoomed) {
                                        // Direct + zoomed: one finger pans the magnified picture.
                                        transform = RemoteTransform(
                                            zoom = transform.zoom,
                                            offsetX = transform.offsetX + delta.x,
                                            offsetY = transform.offsetY + delta.y,
                                        )
                                        change.consume()
                                    }
                                    // Long-press → right click: at the pointer (trackpad) or at
                                    // the pressed point (direct).
                                    if (!longPressSent && lastEventTime - startTime >= viewConfiguration.longPressTimeoutMillis &&
                                        movedPx <= slop
                                    ) {
                                        longPressSent = true
                                        if (trackpad) {
                                            clickAtCursor(right = true, at = start)
                                        } else {
                                            val point = framePointAt(
                                                change.position.x, change.position.y,
                                                frameDims.first, frameDims.second, boxSize.width, boxSize.height, transform,
                                            )
                                            if (point != null) {
                                                clickAt(point.first, point.second, right = true, at = change.position)
                                            }
                                        }
                                        change.consume()
                                    }
                                }
                                // Gesture over. Flush the pending trackpad deltas first.
                                if (trackpad) {
                                    if (moveAccX != 0f || moveAccY != 0f) {
                                        val base = fitRect(frameDims.first, frameDims.second, boxSize.width, boxSize.height)
                                        if (base != null) {
                                            val (dxPct, dyPct) = trackpadDelta(
                                                moveAccX, moveAccY, base.width, base.height, streamScale = quality.s,
                                            )
                                            moveBy(dxPct, dyPct)
                                        }
                                    }
                                    if (abs(scrollAccumY) > 2f) scrollBy(scrollDelta(-scrollAccumY))
                                }
                                // A quick, unmoved, single-finger press is a tap — unless the
                                // long-press already fired or the gesture became a pinch.
                                if (gestureEnded && !longPressSent && !multiTouch &&
                                    isTap(movedPx, lastEventTime - startTime, slop, viewConfiguration.longPressTimeoutMillis)
                                ) {
                                    val nowMs = lastEventTime
                                    val secondTap = lastTapUpAt != 0L &&
                                        nowMs - lastTapUpAt <= viewConfiguration.doubleTapTimeoutMillis &&
                                        distance(start.x, start.y, lastTapX, lastTapY) <= 48f
                                    if (secondTap) {
                                        // Double-tap resets the zoomed view (direct mode only) —
                                        // the FIRST tap already clicked; the reset is the point.
                                        if (!trackpad) transform = RemoteTransform()
                                        lastTapUpAt = 0L
                                    } else {
                                        lastTapUpAt = nowMs
                                        lastTapX = start.x
                                        lastTapY = start.y
                                        if (trackpad) {
                                            clickAtCursor(right = false, at = start)
                                        } else {
                                            val point = framePointAt(
                                                start.x, start.y, frameDims.first, frameDims.second, boxSize.width, boxSize.height, transform,
                                            )
                                            if (point != null) {
                                                clickAt(point.first, point.second, right = false, at = start)
                                            }
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    // graphicsLayer zooms about the BOX center — exactly the picture center,
                    // because the letter-boxed picture is centered (see zoomedRect's math).
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Laptop screen",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = transform.zoom
                                scaleY = transform.zoom
                                translationX = transform.offsetX
                                translationY = transform.offsetY
                                transformOrigin = TransformOrigin(0.5f, 0.5f)
                            },
                    )
                    // REM-05: a brief expanding ring marks exactly where a click was sent.
                    pulse?.let { center ->
                        val t = pulseProgress.value
                        Canvas(Modifier.fillMaxSize()) {
                            val radiusPx = (6.dp + 20.dp * t).toPx()
                            drawCircle(
                                color = pulseColor.copy(alpha = (1f - t) * 0.7f),
                                radius = radiusPx,
                                center = center,
                            )
                            drawCircle(
                                color = pulseColor.copy(alpha = 1f - t),
                                radius = radiusPx,
                                center = center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                            )
                        }
                    }
                }
            }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (error.isEmpty()) "Connecting to the laptop's screen…" else error,
                        color = if (error.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // One horizontally-scrolling toolbar (REM-05: nothing clips at 320 dp anymore):
        // mode, quality, keyboard, then the special keys and scroll buttons.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = trackpad,
                onClick = {
                    trackpad = !trackpad
                    prefs.edit().putBoolean(PREF_TRACKPAD, trackpad).apply()
                    view.hapticSendTick()
                },
                label = { Text(if (trackpad) "Trackpad ✓" else "Trackpad") },
            )
            Box {
                OutlinedButton(onClick = { qualityMenu = true }) { Text("Quality: ${quality.label}") }
                DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                    FrameQuality.entries.forEach { candidate ->
                        DropdownMenuItem(
                            text = { Text(candidate.label) },
                            onClick = {
                                quality = candidate
                                qualityMenu = false
                            },
                        )
                    }
                }
            }
            // A11Y-02: the key buttons are glyphs (⌫ ← ↑ ↓ → ▲ ▼) that TalkBack cannot
            // speak meaningfully — each carries its plain-words action on the button.
            OutlinedButton(onClick = { keyboardOpen = !keyboardOpen }, modifier = Modifier.semantics {
                contentDescription = if (keyboardOpen) "Hide the keyboard" else "Type on the laptop keyboard"
            }) { Text(if (keyboardOpen) "⌨ ✕" else "⌨ Keyboard") }
            OutlinedButton(onClick = { sendKey("esc") }) { Text("Esc") }
            OutlinedButton(onClick = { sendKey("tab") }) { Text("Tab") }
            RemoteGlyphButton("⌫", "Backspace") { sendKey("backspace") }
            OutlinedButton(onClick = { sendKey("enter") }) { Text("Enter") }
            RemoteGlyphButton("←", "Arrow left") { sendKey("left") }
            RemoteGlyphButton("↑", "Arrow up") { sendKey("up") }
            RemoteGlyphButton("↓", "Arrow down") { sendKey("down") }
            RemoteGlyphButton("→", "Arrow right") { sendKey("right") }
            RemoteGlyphButton("▲", "Scroll up") { scrollBy(-360) }
            RemoteGlyphButton("▼", "Scroll down") { scrollBy(360) }
        }

        // REM-06: typing happens through the real keyboard now, not a dialog — the field's
        // diffs go to /remote/type, the IME's Send action presses Enter on the laptop.
        if (keyboardOpen) {
            val focusRequester = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            OutlinedTextField(
                value = keyboardText,
                onValueChange = { new ->
                    typingDiff(keyboardText, new).forEach { edit ->
                        if (edit == "\b") sendKey("backspace") else postInput("/remote/type", JSONObject().put("text", edit))
                    }
                    keyboardText = new
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .imePadding()
                    .focusRequester(focusRequester),
                placeholder = { Text("Type on the laptop…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { sendKey("enter") }),
                trailingIcon = {
                    TextButton(onClick = {
                        keyboardOpen = false
                        keyboard?.hide()
                    }) { Text("✕") }
                },
            )
            LaunchedEffect(Unit) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }
}

/**
 * A Remote toolbar button whose visible label is a glyph (backspace, arrows, scroll).
 * A11Y-02: the glyph alone reads as nothing (or a math symbol) in TalkBack, so the
 * plain-words action is the button's content description.
 */
@Composable
private fun RemoteGlyphButton(glyph: String, description: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        Text(glyph)
    }
}

/** Frame quality presets for the HW-5 stream/poll — [q] JPEG quality, [s] scale, [f] fps. */
enum class FrameQuality(val label: String, val q: Int, val s: Float, val f: Int) {
    LOW("Low", 40, 0.6f, 2),
    MEDIUM("Medium", 55, 1f, 2),
    HIGH("High", 85, 1f, 3),
}

private val FrameQuality.query: String
    get() = "?q=$q&s=$s&f=$f"

private const val PREF_TRACKPAD = "remote_trackpad"

/** F-12: frames silent longer than this after having played read as "Not live — stream paused". */
private const val STALE_AFTER_MS = 3_000L

/**
 * ENG-04: decode a JPEG frame INTO the previous frame's bitmap when the dimensions match,
 * instead of allocating a fresh bitmap per frame. The host's stream reports w×h before the
 * pixels, so the reuse decision is exact; a rejected reuse decodes fresh as a fallback.
 */
private fun decodeFrameBitmap(
    jpeg: ByteArray,
    w: Int,
    h: Int,
    reuse: android.graphics.Bitmap?,
): android.graphics.Bitmap? {
    if (jpeg.isEmpty()) return null
    val options = BitmapFactory.Options().apply {
        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        if (reuse != null && reuse.width == w && reuse.height == h && reuse.isMutable) inBitmap = reuse
    }
    val decoded = try {
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
    } catch (error: IllegalArgumentException) {
        null
    }
    return decoded
}
