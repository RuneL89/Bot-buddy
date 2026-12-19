package com.botbuddy.mobile.data

/**
 * Pure send-pipeline state machine (R0-05). A send is acknowledged the instant the owner
 * taps (InFlight), survives a lost POST response (Delivered/Queued until the server copy
 * confirms), and a failure keeps the text for a manual retry — nothing is ever silently
 * dropped. No Android or OkHttp imports, so the transitions are unit-testable on the JVM.
 */
sealed class SendState {
    data object Idle : SendState()

    /** The POST is on the wire; the text shows as a pending user bubble. */
    data class InFlight(val text: String) : SendState()

    /** POST succeeded, plain send; waiting for the server copy to confirm. */
    data class Delivered(val text: String) : SendState()

    /** POST succeeded, host said queued behind the active run. */
    data class Queued(val text: String) : SendState()

    /** The POST failed; the text is kept for an explicit tap-to-retry. */
    data class Failed(val text: String, val reason: String) : SendState()
}

/** New send. Allowed from Idle or Failed only — one wire at a time. */
fun SendState.send(text: String): SendState = when (this) {
    is SendState.Idle, is SendState.Failed -> SendState.InFlight(text)
    else -> this
}

/** The POST returned. A queued answer still lands as a message, so both wait for confirmation. */
fun SendState.posted(queued: Boolean): SendState = when (this) {
    is SendState.InFlight -> if (queued) SendState.Queued(text) else SendState.Delivered(text)
    else -> this // stale answer (e.g. resolved during a reconnect) is a no-op
}

/**
 * The server copy was seen in /messages. Confirmation is the dedupe guard: the optimistic
 * bubble (not stored in the transcript) disappears exactly when the server row appears.
 */
fun SendState.confirmed(serverHasText: Boolean): SendState = when {
    serverHasText && (this is SendState.Delivered || this is SendState.Queued) -> SendState.Idle
    else -> this
}

/** The POST threw. Only InFlight can fail — a delivered send can't be un-delivered. */
fun SendState.failed(reason: String): SendState = when (this) {
    is SendState.InFlight -> SendState.Failed(text, reason)
    else -> this
}

/** Manual retry (never automatic): re-enters flight with the same text and attachments. */
fun SendState.retry(): SendState = when (this) {
    is SendState.Failed -> SendState.InFlight(text)
    else -> this
}

/** The composer's one morphing button (run-strip loop): Send, or Stop while a run works. */
enum class ComposerButtonMode { Send, Stop }

/**
 * Stop iff a run is active and the draft is blank; typing morphs the button back to Send
 * (queue semantics), and sending clears the draft so Stop returns. Pure, JVM-tested.
 */
fun composerButtonMode(running: Boolean, draftBlank: Boolean): ComposerButtonMode =
    if (running && draftBlank) ComposerButtonMode.Stop else ComposerButtonMode.Send
