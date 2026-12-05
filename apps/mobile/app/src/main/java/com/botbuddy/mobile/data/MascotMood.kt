package com.botbuddy.mobile.data

/**
 * Buddy's seven expressions (plan §5.4, owner requirement REQ-01). The mascot drawing
 * switches on this; every mood is also stated in words beside the live mascot, and the
 * image itself carries no TalkBack label.
 */
enum class Mood { IDLE, LISTENING, SPEAKING, ALERT, HAPPY, CONCERNED, OFFLINE }

/** A completed run keeps the happy face briefly, then back to idle (plan §5.4). */
const val HAPPY_HOLD_MS = 1500L

/**
 * The mood mapping, kept pure so the full matrix is JVM-testable. Priority, highest first:
 * the link state wins (offline is honest above all), then a waiting decision (ALERT beats
 * any activity — the run is stopped on the owner), then streaming (SPEAKING), then a run
 * in flight before the first token (LISTENING), and finally the last outcome: HAPPY for
 * [HAPPY_HOLD_MS] after a completion, CONCERNED after a failure or stop until the next
 * message clears it, IDLE otherwise.
 */
fun mascotMoodFor(
    running: Boolean,
    streaming: Boolean,
    pendingDecisions: Int,
    linkLive: Boolean,
    lastOutcome: RunOutcome?,
    outcomeShownAtMs: Long?,
    nowMs: Long = System.currentTimeMillis(),
): Mood = when {
    !linkLive -> Mood.OFFLINE
    pendingDecisions > 0 -> Mood.ALERT
    streaming -> Mood.SPEAKING
    running -> Mood.LISTENING
    lastOutcome != null && outcomeShownAtMs != null -> when (lastOutcome.status) {
        OutcomeStatus.COMPLETED ->
            if (nowMs - outcomeShownAtMs in 0..HAPPY_HOLD_MS) Mood.HAPPY else Mood.IDLE
        OutcomeStatus.FAILED, OutcomeStatus.STOPPED -> Mood.CONCERNED
    }
    else -> Mood.IDLE
}

/**
 * The top-bar mascot's mood on every screen except Chat (plan §3.3 global status; sprint 8
 * R3-01). Chat keeps the full [mascotMoodFor] — it knows about streaming and outcomes —
 * while the other screens reflect exactly what the shell knows: the link state and the
 * pending decisions. Still frame (plan §5.4: only the chat's live mascot animates).
 */
fun topBarMoodFor(linkLive: Boolean, pendingDecisions: Int): Mood = when {
    !linkLive -> Mood.OFFLINE
    pendingDecisions > 0 -> Mood.ALERT
    else -> Mood.IDLE
}
