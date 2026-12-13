package com.botbuddy.mobile

import com.botbuddy.mobile.data.ApiException
import com.botbuddy.mobile.data.VaultCapture
import com.botbuddy.mobile.data.VaultRequestsStore
import com.botbuddy.mobile.data.needsYouCount
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.parseVaultRequest
import com.botbuddy.mobile.data.vaultKindLabel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V-14 (phone vault capture, docs/VAULT_PLAN.md §8) on the JVM: the requests store's
 * SSE/reconcile lifecycle, the merged Needs-you pill count, the capture sheet's pure
 * machine (submit gate, close-on-409/404, stay-on-error), the required-field rule and
 * fulfill body, the field-NAME vocabulary (values never exist in any row model — AC-1),
 * and the vault-request extra's place in the notification priority chain. The SSE
 * dispatch itself is two direct delegations to these store handlers; everything below
 * uses fake values only.
 */
class VaultCaptureTest {

    private fun requestJson(
        id: String = "wait-1",
        kind: String = "login",
        site: String = "amazon.com",
        title: String = "Log in to Amazon",
        fields: String = "[\"username\",\"password\"]",
        origin: String = "routine",
        expiresAt: String = "2026-12-12T12:30:00Z",
        taskId: String = "task-9",
        runId: String = "run-7",
    ): JSONObject = JSONObject()
        .put("requestId", id)
        .put("taskId", taskId)
        .put("runId", runId)
        .put("kind", kind)
        .put("site", site)
        .put("title", title)
        .put("fields", org.json.JSONArray(fields))
        .put("createdAt", "2026-12-12T12:00:00Z")
        .put("origin", origin)
        .put("expiresAt", expiresAt)

    // ---- Store lifecycle -----------------------------------------------------------------

    @Test
    fun `requested adds newest-first and refreshes duplicates in place`() {
        val store = VaultRequestsStore()
        store.onRequested(requestJson(id = "wait-1"))
        store.onRequested(requestJson(id = "wait-2"))
        assertEquals(listOf("wait-2", "wait-1"), store.pending.value.map { it.requestId })
        // A re-broadcast of the same id refreshes it without duplicating.
        store.onRequested(requestJson(id = "wait-2", title = "Log in to Amazon (retry)"))
        assertEquals(listOf("wait-2", "wait-1"), store.pending.value.map { it.requestId })
        assertEquals("Log in to Amazon (retry)", store.byId("wait-2")?.title)
    }

    @Test
    fun `resolved removes whatever the outcome was - and the local mirror matches`() {
        val store = VaultRequestsStore()
        store.onRequested(requestJson(id = "wait-1"))
        store.onRequested(requestJson(id = "wait-2"))
        store.onResolved(JSONObject().put("requestId", "wait-1").put("outcome", "denied"))
        assertEquals(listOf("wait-2"), store.pending.value.map { it.requestId })
        store.onResolved(JSONObject().put("requestId", "wait-2").put("outcome", "expired"))
        assertTrue(store.pending.value.isEmpty())
        // A fulfill POSTed from this device mirrors the SSE path without waiting for it.
        store.onRequested(requestJson(id = "wait-3"))
        store.onResolvedLocally("wait-3")
        assertTrue(store.pending.value.isEmpty())
    }

    @Test
    fun `load reconciles from the host list and ignores malformed bodies`() {
        val store = VaultRequestsStore()
        store.onRequested(requestJson(id = "wait-old"))
        store.load("""[{"requestId":"wait-1","kind":"note","title":"Recovery","fields":["text"]}]""")
        assertEquals(listOf("wait-1"), store.pending.value.map { it.requestId })
        val row = store.byId("wait-1")!!
        assertEquals("note", row.kind)
        assertEquals(listOf("text"), row.fields)
        // Old payloads without origin/expiresAt (pre-extension hosts) read as chat-origin.
        assertFalse(row.backgroundOrigin)
        assertFalse(row.hasExpiry)
        store.load("not json at all")
        assertEquals(listOf("wait-1"), store.pending.value.map { it.requestId })
    }

    @Test
    fun `a payload without an id is dropped - metadata only by construction`() {
        assertNull(parseVaultRequest(JSONObject().put("title", "no id here")))
        val row = parseVaultRequest(requestJson())!!
        assertEquals("task-9", row.taskId)
        assertEquals("run-7", row.runId)
        assertEquals("amazon.com", row.site)
        // The model carries field NAMES only — no values key can even be read into it.
        assertFalse(row.toString().contains("password="))
    }

    @Test
    fun `background origins are the expiry-carrying family - chat and phone never expire`() {
        assertTrue(parseVaultRequest(requestJson(origin = "routine"))!!.backgroundOrigin)
        assertTrue(parseVaultRequest(requestJson(origin = "trigger"))!!.backgroundOrigin)
        assertTrue(parseVaultRequest(requestJson(origin = "background"))!!.backgroundOrigin)
        assertFalse(parseVaultRequest(requestJson(origin = "chat"))!!.backgroundOrigin)
        assertFalse(parseVaultRequest(requestJson(origin = "phone"))!!.backgroundOrigin)
        // D-V3 wording: the expiry clock rides only background-origin requests.
        assertTrue(parseVaultRequest(requestJson(origin = "routine"))!!.hasExpiry)
        assertFalse(parseVaultRequest(requestJson(origin = "chat", expiresAt = ""))!!.hasExpiry)
        // The REAL chat-origin SSE shape carries expiresAt as JSON null (the broadcast
        // always writes the key). org.json's optString would read the literal "null"
        // here and make every capture look expiring — the LiveService notification gate
        // rides optText for exactly this (Phase-5 emulator E2E finding).
        val chatSse = parseVaultRequest(
            JSONObject()
                .put("requestId", "wait-null-exp")
                .put("kind", "login")
                .put("title", "Log in")
                .put("fields", JSONArray().put("username"))
                .put("origin", "chat")
                .put("expiresAt", JSONObject.NULL),
        )!!
        assertFalse(chatSse.hasExpiry)
        assertFalse(chatSse.backgroundOrigin)
        assertEquals("", JSONObject("""{"expiresAt":null}""").optText("expiresAt"))
    }

    // ---- Pill count merge ------------------------------------------------------------------

    @Test
    fun `the needs-you pill merges approvals with vault captures`() {
        assertEquals(0, needsYouCount(0, 0))
        assertEquals(3, needsYouCount(2, 1))
        assertEquals(1, needsYouCount(0, 1))
        assertEquals(2, needsYouCount(2, 0))
    }

    @Test
    fun `the merged count feeds hub laptop and approvals top bars - the round-4 fail case`() {
        // Verification round 4: Hub/Laptop/Approvals were fed the raw approvals count, so
        // 0 approvals + 1 pending capture rendered NO pill on those three surfaces. The
        // merge each top bar now runs is the same needsYouCount arithmetic:
        assertEquals(1, needsYouCount(approvalsPending = 0, vaultRequestsPending = 1))
        assertEquals(2, needsYouCount(approvalsPending = 1, vaultRequestsPending = 1))
        assertEquals(5, needsYouCount(approvalsPending = 2, vaultRequestsPending = 3))
        // Zero vault requests leave the approvals-only behaviour untouched.
        assertEquals(3, needsYouCount(approvalsPending = 3, vaultRequestsPending = 0))
    }

    // ---- Capture sheet machine ---------------------------------------------------------------

    private fun submitting(): VaultCapture.Phase = VaultCapture.onSubmit(VaultCapture.Phase.EDITING)

    @Test
    fun `only a non-submitting sheet can start a submit`() {
        assertEquals(VaultCapture.Phase.SUBMITTING, VaultCapture.onSubmit(VaultCapture.Phase.EDITING))
        assertEquals(VaultCapture.Phase.SUBMITTING, VaultCapture.onSubmit(VaultCapture.Phase.FAILED))
        // A double submit is a no-op — one request in flight at a time.
        assertEquals(VaultCapture.Phase.SUBMITTING, VaultCapture.onSubmit(submitting()))
        assertEquals(VaultCapture.Phase.SUBMITTING, VaultCapture.onDeny(VaultCapture.Phase.EDITING))
    }

    @Test
    fun `success closes the sheet`() {
        val outcome = VaultCapture.onResult(submitting(), error = null, code = 200)
        assertTrue(outcome is VaultCapture.Outcome.Close)
        assertNull((outcome as VaultCapture.Outcome.Close).toast)
    }

    @Test
    fun `409 and 404 close the sheet gracefully instead of blocking on a gone request`() {
        val conflict = VaultCapture.onResult(submitting(), error = "already resolved", code = 409)
        assertEquals("Already resolved", (conflict as VaultCapture.Outcome.Close).toast)
        val unknown = VaultCapture.onResult(submitting(), error = "not found", code = 404)
        assertEquals("No longer waiting", (unknown as VaultCapture.Outcome.Close).toast)
    }

    @Test
    fun `other errors stay open with the message inline`() {
        val outcome = VaultCapture.onResult(submitting(), error = "validation failed", code = 400)
        assertEquals(VaultCapture.Outcome.Stay("validation failed"), outcome)
        // And a result cannot land when nothing was in flight.
        assertEquals(
            VaultCapture.Outcome.Stay("nothing in flight"),
            VaultCapture.onResult(VaultCapture.Phase.EDITING, null, null),
        )
    }

    // ---- Required fields + fulfill body -------------------------------------------------------

    @Test
    fun `missing fields are exactly the requested names without values`() {
        val fields = listOf("username", "password")
        assertTrue(VaultCapture.missingFields(fields, emptyMap()).containsAll(fields))
        assertEquals(listOf("password"), VaultCapture.missingFields(fields, mapOf("username" to "ava")))
        assertTrue(VaultCapture.missingFields(fields, mapOf("username" to "ava", "password" to "  ")).isNotEmpty())
        assertTrue(VaultCapture.missingFields(fields, mapOf("username" to "ava", "password" to "x")).isEmpty())
    }

    @Test
    fun `the fulfill body is values keyed by the requested names - trimmed`() {
        val body = VaultCapture.valuesBody(listOf("username", "password"), mapOf("username" to " ava ", "password" to "fake-pass"))
        assertEquals(" ava ".trim(), body.optJSONObject("values")?.optText("username"))
        assertEquals("fake-pass", body.optJSONObject("values")?.optText("password"))
        // Extra typed values for fields the host did not ask for are NOT sent.
        assertFalse(body.optJSONObject("values")!!.has("cvv"))
    }

    @Test
    fun `an api exception carries the code the machine closes on`() {
        assertEquals(409, ApiException("already resolved", 409).code)
        assertEquals(404, ApiException("not found", 404).code)
    }

    // ---- Field-name vocabulary (names rendered; values never in a row model) -------------------

    @Test
    fun `secrets render with dots - and an address number is not one`() {
        assertTrue(VaultCapture.isSecretField("login", "password"))
        assertTrue(VaultCapture.isSecretField("card", "cvv"))
        assertTrue(VaultCapture.isSecretField("card", "number"))
        assertTrue(VaultCapture.isSecretField("id", "number"))
        assertTrue(VaultCapture.isSecretField("note", "text"))
        assertFalse(VaultCapture.isSecretField("address", "number"))
        assertFalse(VaultCapture.isSecretField("login", "username"))
        assertFalse(VaultCapture.isSecretField("personal", "phone"))
    }

    @Test
    fun `every known field name has a human label and unknown ones degrade safely`() {
        assertEquals("Username", VaultCapture.fieldLabel("username"))
        assertEquals("Expiry month (MM)", VaultCapture.fieldLabel("expMonth"))
        assertEquals("Postal code", VaultCapture.fieldLabel("postalCode"))
        assertEquals("Type", VaultCapture.fieldLabel("idType"))
        // Unknown agent-invented names never crash the sheet — they render as data.
        assertEquals("Vin", VaultCapture.fieldLabel("vin"))
    }

    @Test
    fun `card metadata fields get the numeric keyboard`() {
        assertTrue(VaultCapture.isNumericField("expMonth"))
        assertTrue(VaultCapture.isNumericField("cvv"))
        assertTrue(VaultCapture.isNumericField("number"))
        assertFalse(VaultCapture.isNumericField("username"))
    }

    @Test
    fun `kinds read as their singular words`() {
        assertEquals("Login", vaultKindLabel("login"))
        assertEquals("Personal info", vaultKindLabel("personal"))
        assertEquals("ID", vaultKindLabel("id"))
        assertEquals("Widget", vaultKindLabel("widget"))
    }

    // ---- Notification extra + deep-link focus mapping --------------------------------------------

    @Test
    fun `a vault-request notification extra parses to the vault-item target`() {
        assertEquals(
            "vault:wait-9",
            NavTargets.parseNavTarget(
                action = null,
                session = null,
                tab = "vault",
                task = null,
                routine = null,
                approval = null,
                vaultRequest = "wait-9",
            ),
        )
    }

    @Test
    fun `the vault extra sits below the decision in priority but above the task`() {
        assertEquals(
            "approval:a-1",
            NavTargets.parseNavTarget(null, null, null, "t-1", null, approval = "a-1", vaultRequest = "w-1"),
        )
        assertEquals(
            "vault:w-1",
            NavTargets.parseNavTarget(null, null, null, "t-1", null, approval = null, vaultRequest = "w-1"),
        )
        assertEquals("task:t-1", NavTargets.parseNavTarget(null, null, null, "t-1", "r-1", vaultRequest = null))
    }

    @Test
    fun `literal null extra text stays absent like every other field`() {
        assertNull(
            NavTargets.parseNavTarget(
                action = null,
                session = null,
                tab = null,
                task = null,
                routine = null,
                approval = null,
                vaultRequest = "null",
            ),
        )
    }
}
