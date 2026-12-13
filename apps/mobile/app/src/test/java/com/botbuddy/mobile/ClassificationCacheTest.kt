package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.ClassificationState
import com.botbuddy.mobile.data.parseClassification
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CU-10's store-side classification cache (docs/ANSWER_CLASSIFIER_PLAN.md §5.1): per-runId
 * states absent → Loading → Ready/Unavailable, the claim/release dedupe, the pinned retry
 * triggers (run finish / chat open / SSE reconnect — at most one attempt per trigger,
 * never a retry loop), and the RunOutcome.runId capture. Pure JVM — the store runs without
 * Android (null prefs), like the sprint-4/5 chat-store tests.
 */
class ClassificationCacheTest {

    private fun store() = ChatStore()

    private fun readyBody(labels: String = """[{"messageId":"m1","label":"progress"}]""") =
        """{"status":"ready","labels":$labels,"model":"prov-a/m1","cached":false}"""

    // ---- states + dedupe ----

    @Test
    fun `claim is due for an absent run and publishes loading`() {
        val chat = store()
        assertNull(chat.classificationFor("run1"))
        assertTrue(chat.claimClassification("run1"))
        assertTrue(chat.classificationFor("run1") is ClassificationState.Loading)
        // The in-flight dedupe: a second claim while a fetch is out is refused.
        assertFalse(chat.claimClassification("run1"))
        chat.releaseClassification("run1")
    }

    @Test
    fun `blank runIds never claim - nothing attributable to fetch`() {
        assertFalse(store().claimClassification(""))
    }

    @Test
    fun `ready never re-fetches`() {
        val chat = store()
        chat.onClassification("run1", readyBody())
        assertTrue(chat.classificationFor("run1") is ClassificationState.Ready)
        // Ready labels are retained in memory (no persistence — the host cache makes a
        // re-fetch cheap); a later claim in the same process is never due.
        assertFalse(chat.claimClassification("run1"))
    }

    @Test
    fun `ready labels survive chat switches and reloads`() {
        val chat = store()
        chat.onClassification("run1", readyBody())
        chat.loadMessages("s1", """[{"id":"m1","role":"user","content":"hi","pending":false}]""")
        chat.selectSession("s2")
        // The host cache owns durability; the phone keeps its Ready map for the process.
        assertTrue(chat.classificationFor("run1") is ClassificationState.Ready)
    }

    @Test
    fun `release after an interrupted fetch drops loading back to absent`() {
        val chat = store()
        assertTrue(chat.claimClassification("run1"))
        chat.releaseClassification("run1") // no publish happened (chat disposed mid-flight)
        assertNull(chat.classificationFor("run1"))
        // And the run is claimable again — absent states are always due.
        assertTrue(chat.claimClassification("run1"))
    }

    @Test
    fun `a published fetch survives release with its outcome`() {
        val chat = store()
        assertTrue(chat.claimClassification("run1"))
        chat.onClassification("run1", null) // failed fetch → Unavailable
        chat.releaseClassification("run1")
        assertTrue(chat.classificationFor("run1") is ClassificationState.Unavailable)
    }

    // ---- the epoch gate: at most one attempt per pinned trigger ----

    @Test
    fun `unavailable stays put within its epoch and retries after a run finish`() {
        val chat = store()
        chat.loadMessages("s1", """[{"id":"m1","role":"user","content":"hi","pending":false}]""")
        chat.onClassification("run1", null) // failed at this chat's epoch
        assertTrue(chat.classificationFor("run1") is ClassificationState.Unavailable)
        assertFalse(chat.claimClassification("run1"))
        // Trigger (1): a run finished in THIS chat — one fresh attempt epoch.
        chat.onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "run2"))
        chat.onRunFinished(
            JSONObject().put("sessionId", "s1").put("runId", "run2").put("status", "completed"),
        )
        assertTrue(chat.claimClassification("run1"))
        chat.releaseClassification("run1")
    }

    @Test
    fun `run finished captures the payload runId into the outcome`() {
        val chat = store()
        chat.loadMessages("s1", "[]")
        chat.onRunStarted(JSONObject().put("sessionId", "s1").put("runId", "runX"))
        chat.onRunFinished(
            JSONObject().put("sessionId", "s1").put("runId", "runX").put("status", "completed"),
        )
        assertEquals("runX", chat.outcome.value?.runId)
    }

    @Test
    fun `another chat's run finishing does not open an attempt epoch`() {
        val chat = store()
        chat.loadMessages("s1", "[]")
        chat.onClassification("run1", null)
        // A run finished in a DIFFERENT chat — this chat gets no retry trigger.
        chat.onRunStarted(JSONObject().put("sessionId", "s2").put("runId", "run9"))
        chat.onRunFinished(
            JSONObject().put("sessionId", "s2").put("runId", "run9").put("status", "completed"),
        )
        assertFalse(chat.claimClassification("run1"))
    }

    @Test
    fun `chat open bumps the epoch - one retry per open`() {
        val chat = store()
        chat.selectSession("s1")
        chat.onClassification("run1", null)
        assertFalse(chat.claimClassification("run1"))
        // Trigger (2): landing on a chat (a real switch here) opens one epoch.
        chat.selectSession("s2")
        assertTrue(chat.claimClassification("run1"))
        chat.releaseClassification("run1")
        // …and only one: the failure of that attempt pins the new epoch.
        chat.onClassification("run1", null)
        assertFalse(chat.claimClassification("run1"))
    }

    @Test
    fun `reconnecting to the same session does not bump the epoch`() {
        val chat = store()
        chat.loadMessages("s1", "[]") // selectSession lands on s1 — epoch opens
        chat.onClassification("run1", null)
        // `loadMessages` re-selects the SAME session on every refetch — no new epoch, so a
        // transcript refetch can never retry-storm an Unavailable run (D-AC-8).
        chat.loadMessages("s1", "[]")
        assertFalse(chat.claimClassification("run1"))
    }

    // ---- trigger (3): SSE reconnect ----

    @Test
    fun `reconnect resets unavailable to absent - one retry per reconnect`() {
        val chat = store()
        chat.onClassification("run1", null)
        assertTrue(chat.classificationFor("run1") is ClassificationState.Unavailable)
        chat.onReconnected()
        assertNull(chat.classificationFor("run1"))
        assertTrue(chat.claimClassification("run1"))
        chat.releaseClassification("run1")
    }

    @Test
    fun `reconnect keeps ready labels and clears only unavailable entries`() {
        val chat = store()
        chat.onClassification("runReady", readyBody())
        chat.onClassification("runDead", null)
        chat.onReconnected()
        assertTrue(chat.classificationFor("runReady") is ClassificationState.Ready)
        assertNull(chat.classificationFor("runDead"))
    }

    @Test
    fun `a reconnect retry that fails pins the epoch until the next trigger`() {
        val chat = store()
        chat.onClassification("run1", null)
        chat.onReconnected()
        assertTrue(chat.claimClassification("run1"))
        chat.onClassification("run1", null) // the reconnect attempt failed too
        chat.releaseClassification("run1")
        assertFalse(chat.claimClassification("run1"))
        // …but the next run finish in this chat opens the next epoch.
        chat.loadMessages("s1", "[]")
        chat.onRunFinished(JSONObject().put("sessionId", "s1").put("status", "failed"))
        assertTrue(chat.claimClassification("run1"))
        chat.releaseClassification("run1")
    }

    // ---- non-interference + parser wiring ----

    @Test
    fun `onClassification parses through the same pure parser`() {
        val chat = store()
        chat.onClassification("run1", readyBody("""[{"messageId":"m1","label":"progress"},{"messageId":"m2"}]"""))
        assertEquals(
            mapOf("m1" to "progress", "m2" to "answer"),
            (chat.classificationFor("run1") as ClassificationState.Ready).labels,
        )
        chat.onClassification("run1", null)
        assertTrue(chat.classificationFor("run1") is ClassificationState.Unavailable)
    }

    @Test
    fun `blank runId publishes nothing`() {
        val chat = store()
        chat.onClassification("", readyBody())
        assertTrue(chat.classifications.value.isEmpty())
    }

    @Test
    fun `parser stays consistent with the store's expectations`() {
        // The contract's three §3.2 shapes reduce to exactly two phone states.
        assertTrue(parseClassification(readyBody()) is ClassificationState.Ready)
        assertTrue(parseClassification("""{"status":"unavailable"}""") is ClassificationState.Unavailable)
        assertTrue(parseClassification("""{"error":"run not found"}""") is ClassificationState.Unavailable)
    }
}
