package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.RunCardStatus
import com.botbuddy.mobile.data.RunState
import com.botbuddy.mobile.data.displayStatus
import com.botbuddy.mobile.data.stripLine
import kotlinx.coroutines.delay

/** The visible status band height (the headroom sits above it, inside the strip). */
private const val STRIP_BAND_DP = 38

/** Transparent space above the band reserved in the strip's layout for the mascot's head. */
private const val STRIP_HEADROOM_DP = 10

/** The strip's mascot — the one live, animated mascot while a run is active. */
private const val STRIP_MASCOT_DP = 30

/**
 * The composer's live run strip (run-strip loop, owner-directed 2026-12-19) — it REPLACED
 * the live run card (sprint 6, R2-01; plan §4.2). The Details/Summary chips, the step
 * list, the reasoning peek, the 15 s screenshot poll and the card's own Stop pill are
 * gone; the transcript keeps only the streamed live rows (thinking bubble, reply
 * streaming, tool chips). This slim band renders INSIDE the composer card, above the
 * input row, and narrates the active run in one line.
 *
 * DISPLAY ONLY: no click handlers, no ripples, no semantics click actions. [stripLine]
 * (pure, JVM-tested in `data/`) owns the wording and the reassurance timing. Stop lives
 * on the composer's morphing Send↔Stop button now (F-05 amended 2026-12-19, superseding
 * the sprint-6 rule that kept Stop out of the composer).
 *
 * Layout ("sitting behind it"): a surfaceVariant band with transparent headroom above it
 * that is INSIDE the strip's measured height, so the mascot's head can be offset up over
 * the band's top edge without overlapping the pinned approval/vault cards above the
 * composer (AC-CU-3). Nothing is clipped. The strip rides the shell's `imePadding`.
 *
 * Timing: a 1 Hz tick recomposes only this composable — the transcript's throttled
 * streaming keeps its own rhythm, so the strip never rides on delta publishes.
 */
@Composable
fun RunStrip(
    state: RunState,
    pendingDecisions: Int,
    linkLive: Boolean,
    // Retained for BotAvatar (its required param) — the /activity screenshot poll that
    // used `api` on the old card is gone with the card.
    api: ApiClient,
    activeBot: BotSummaryUi? = null,
) {
    val status = displayStatus(state, pendingDecisions, linkLive)
    // The one-second heart of the strip: elapsed and the reassurance line derive from it.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.sessionId, state.runId) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }

    // The outer Box owns the layout height: band + transparent headroom. The band is
    // bottom-aligned inside it; the Row uses `.background(color, shape)` (NOT clip) so the
    // up-offset mascot can draw into the reserved headroom without being cut off.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height((STRIP_BAND_DP + STRIP_HEADROOM_DP).dp),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(STRIP_BAND_DP.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The strip's mascot is THE live one while a run is active — the reply
            // group's avatar holds still (sprint-3 single-animated-mascot rule). Offset
            // up over the band's top edge so it sits "behind" the strip.
            BotAvatar(
                api = api,
                bot = activeBot,
                mood = when {
                    !linkLive -> Mood.OFFLINE
                    status == RunCardStatus.WAITING_DECISION -> Mood.ALERT
                    else -> Mood.LISTENING
                },
                size = STRIP_MASCOT_DP.dp,
                animated = linkLive,
                modifier = Modifier.offset(y = (-STRIP_HEADROOM_DP).dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stripLine(state, nowMs, status),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // A11Y-02: the status line is the run's narration — mark it polite-live
                // so TalkBack speaks each phase change without stealing focus.
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
