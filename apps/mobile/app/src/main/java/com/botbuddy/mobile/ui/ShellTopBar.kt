package com.botbuddy.mobile.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.topBarMoodFor

/**
 * The shared shell header (sprint 8, R3-01 / plan §3.1 "top bar on every screen"): the
 * 20 dp mascot in its planned slot, the screen title, the Needs-you pill, and room for a
 * screen's own trailing controls. Every screen except Chat draws this — Chat's session bar
 * (title ⌄ + pill + Stop + ⋮) IS its top bar and grew the mascot in place.
 *
 * The mascot here is a still frame (plan §5.4: "the top-bar mascot is a still frame that
 * only changes expression" — the one animated mascot per screen lives in the chat/run
 * card), carrying [Mood] via [topBarMoodFor]: offline → offline, decisions pending →
 * alert, otherwise idle.
 */
@Composable
fun ShellTopBar(
    title: String,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        trailing()
    }
}
