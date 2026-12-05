package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.topBarMoodFor

/**
 * F-30: what the shell knows about Buddy's unfinished work across ALL sessions — the
 * count for the "⟳ N" pill, and the jump to Tasks. MainTabs provides it once; the shell
 * top bar (and Chat's session bar) render the pill from it, so the count is visible on
 * Chat, Hub, Settings — every screen that draws the shell.
 */
val LocalRunningRuns = staticCompositionLocalOf { 0 to (null as (() -> Unit)?) }

/** F-30: the "⟳ N" pill — how many runs are unfinished anywhere; a tap opens Tasks. */
@Composable
fun RunningPill(count: Int, onOpenTasks: (() -> Unit)?) {
    if (count <= 0 || onOpenTasks == null) return
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f))
            .clickable(onClick = onOpenTasks)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = "Buddy is working on $count run${if (count == 1) "" else "s"}. Opens Tasks" },
    ) {
        Text(
            "⟳ $count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

/**
 * The shared shell header (sprint 8, R3-01 / plan §3.1 "top bar on every screen"): the
 * 20 dp mascot in its planned slot, the screen title, the Needs-you pill, and room for a
 * screen's own trailing controls. Every screen except Chat draws this — Chat's session bar
 * (title ⌄ + pill + ⋮) IS its top bar and grew the mascot in place.
 *
 * The mascot here is a still frame (plan §5.4: "the top-bar mascot is a still frame that
 * only changes expression" — the one animated mascot per screen lives in the chat/run
 * card), carrying [Mood] via [topBarMoodFor]: offline → offline, decisions pending →
 * alert, otherwise idle.
 *
 * F-26: a sub-screen passes [onBack] and gets a leading Back button — a 48 dp labelled
 * control, so "Back to the Hub" is visible, not only a system-gesture fact.
 * F-30: the running pill sits between the Needs-you pill and the trailing slot.
 */
@Composable
fun ShellTopBar(
    title: String,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val (runningCount, onOpenTasks) = LocalRunningRuns.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "Back" },
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null, // the button itself says "Back"
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        BuddyMascot(mood = topBarMoodFor(linkLive, pendingCount), size = 20.dp, animated = false)
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            // A11Y-02: the screen title is a heading — TalkBack users can jump between
            // screens by heading navigation instead of walking every row.
            modifier = Modifier.weight(1f).semantics { heading() },
            maxLines = 1,
        )
        NeedsYouPill(pendingCount, onOpen = onOpenDecisions)
        RunningPill(runningCount, onOpenTasks)
        trailing()
    }
}
