package com.botbuddy.mobile.data

import org.json.JSONObject

/**
 * The capture sheet's pure logic (V-14, docs/VAULT_PLAN.md §8): the submit/deny phase
 * gate, the POST-outcome contract (close on success AND on 409/404 — a stale sheet must
 * never block on a request that resolved elsewhere), the required-field rule, and the
 * field-name vocabulary. Pure Kotlin so the JVM suite pins it; the values themselves live
 * only in the sheet's local text-field state and never enter this machine.
 */
object VaultCapture {

    /** One sheet's lifecycle: edit → submit (fulfill or deny) → close, or retry on error. */
    enum class Phase { EDITING, SUBMITTING, FAILED }

    sealed interface Outcome {
        /** Leave the sheet — success, or the request resolved elsewhere (409/404). */
        data class Close(val toast: String?) : Outcome

        /** Stay open with an inline error. */
        data class Stay(val message: String) : Outcome
    }

    /** Only a non-submitting sheet can start a submit; a double submit is a no-op. */
    fun onSubmit(phase: Phase): Phase =
        if (phase == Phase.EDITING || phase == Phase.FAILED) Phase.SUBMITTING else phase

    /** Deny shares the submit gate — one request in flight at a time. */
    fun onDeny(phase: Phase): Phase = onSubmit(phase)

    /**
     * The POST answered. Success closes; 409 (already resolved) and 404 (unknown id)
     * ALSO close — the sheet dismisses on any `vault.resolved` for its id, and landing
     * gracefully beats an error for a race the host already settled. Everything else
     * stays open with the error inline.
     */
    fun onResult(phase: Phase, error: String?, code: Int?): Outcome = when {
        phase != Phase.SUBMITTING -> Outcome.Stay("nothing in flight")
        error == null -> Outcome.Close(null)
        code == 409 -> Outcome.Close("Already resolved")
        code == 404 -> Outcome.Close("No longer waiting")
        else -> Outcome.Stay(error)
    }

    /** The requested field names the form cannot send without (the host 400s on gaps). */
    fun missingFields(fields: List<String>, values: Map<String, String>): List<String> =
        fields.filter { values[it].isNullOrBlank() }

    /** The fulfill body: `{ values: { <requested name>: value } }`, trimmed. */
    fun valuesBody(fields: List<String>, values: Map<String, String>): JSONObject {
        val inner = JSONObject()
        fields.forEach { name -> inner.put(name, values[name].orEmpty().trim()) }
        return JSONObject().put("values", inner)
    }

    /**
     * Which inputs render with dots (masked-by-default, §8): passwords, CVVs, note text
     * and — for card and ID kinds — the number. An address `number` (street number) is
     * NOT a secret and stays plain.
     */
    fun isSecretField(kind: String, name: String): Boolean = when (name) {
        "password", "cvv", "text" -> true
        "number" -> kind == "card" || kind == "id"
        else -> false
    }

    /** Numeric keyboard for the card metadata inputs. */
    fun isNumericField(name: String): Boolean =
        name == "number" || name == "expMonth" || name == "expYear" || name == "cvv"

    /** Field name → the sheet's label; unknown names degrade to a capitalised word. */
    fun fieldLabel(name: String): String = when (name) {
        "username" -> "Username"
        "password" -> "Password"
        "number" -> "Number"
        "expMonth" -> "Expiry month (MM)"
        "expYear" -> "Expiry year"
        "cvv" -> "CVV"
        "holder" -> "Holder"
        "brand" -> "Brand"
        "label" -> "Label"
        "text" -> "Text"
        "idType" -> "Type"
        "expires" -> "Expires"
        "site" -> "Site"
        "street" -> "Street"
        "postalCode" -> "Postal code"
        "city" -> "City"
        "country" -> "Country"
        else -> name.replaceFirstChar { it.uppercase() }
    }
}
