package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Vault manager's model + pure logic (docs/VAULT_PLAN.md §8, V-10…V-13): the six
 * category tabs, the masked list-row builders, the search filter, the write-body
 * builders, and the hold-to-confirm reveal state machine. Everything here is pure Kotlin
 * over org.json — no Android imports — so the JVM suite pins the contract, above all the
 * masking rule: list rows are built ONLY from the host's masked list response, and a
 * secret value can exist in the UI only inside a [VaultReveal] Revealed state that a
 * completed hold produced.
 */
enum class VaultCategory(val id: String, val label: String, val kindParam: String?) {
    LOGINS("login", "Logins", "login"),
    CARDS("card", "Cards", "card"),
    // Addresses are not vault rows — they live in owner_addresses behind the /addresses
    // CRUD (D-V12); the tabs unify them in the UI only. kindParam null selects that route.
    ADDRESSES("address", "Addresses", null),
    PERSONAL("personal", "Personal", "personal"),
    NOTES("note", "Notes", "note"),
    IDS("id", "IDs", "id");

    companion object {
        fun byId(id: String): VaultCategory? = entries.firstOrNull { it.id == id }
    }
}

/** The device-admitted list route a category reads (§4.1 + §5 allowlist). */
fun vaultListRoute(category: VaultCategory): String =
    if (category.kindParam == null) "/addresses" else "/vault/items?kind=${category.kindParam}"

/**
 * The row's primary line (plan §5.2 headline role): site for logins, brand for cards,
 * label for everything else — always from the masked list response, never a secret.
 */
fun vaultRowTitle(category: VaultCategory, row: JSONObject): String = when (category) {
    VaultCategory.LOGINS -> row.optText("site").ifBlank { "Login" }
    VaultCategory.CARDS -> row.optText("brand").ifBlank { "Card" }
    VaultCategory.ADDRESSES -> row.optText("label").ifBlank { "Address" }
    VaultCategory.PERSONAL -> row.optText("label").ifBlank { "Personal" }
    VaultCategory.NOTES -> row.optText("label").ifBlank { "Note" }
    VaultCategory.IDS -> row.optText("label").ifBlank { "ID" }
}

/**
 * The row's masked secondary line (§8): login → username; card → •••• last4 · MM/YY;
 * address → city; note → label only (no preview, §3.3); id → type (+ expires);
 * personal → its fields, which carry no DPAPI secret and may render in full (§3.3).
 */
fun vaultRowLine(category: VaultCategory, row: JSONObject): String = when (category) {
    VaultCategory.LOGINS -> row.optText("username")
    VaultCategory.CARDS -> listOf(
        row.optText("last4").takeIf { it.isNotBlank() }?.let { "•••• $it" },
        VaultReveal.cardExpiry(row.optInt("expMonth"), row.optInt("expYear")),
    ).filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
    VaultCategory.ADDRESSES -> row.optText("city")
    VaultCategory.PERSONAL -> personalFieldsSummary(row.optJSONObject("fields"))
    VaultCategory.NOTES -> ""
    VaultCategory.IDS -> listOf(
        row.optText("idType"),
        row.optText("expires").takeIf { it.isNotBlank() }?.let { "expires $it" },
    ).filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * Up to three "key: value" pairs from a personal item's fields object. Keys sort
 * alphabetically — org.json's map does not preserve order, and a stable row line keeps
 * the list deterministic (and the JVM suite honest).
 */
fun personalFieldsSummary(fields: JSONObject?): String {
    if (fields == null) return ""
    return fields.keys().asSequence().toList().sorted().take(3).mapNotNull { key ->
        val value = fields.optText(key)
        if (value.isBlank()) null else "$key: $value"
    }.joinToString(" · ")
}

/** The search box filter (§7.1 field set: label / site / username / holder, per tab). */
fun vaultMatches(category: VaultCategory, row: JSONObject, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    fun hit(vararg fields: String): Boolean = fields.any { it.contains(q, ignoreCase = true) }
    return when (category) {
        VaultCategory.LOGINS -> hit(row.optText("site"), row.optText("username"), row.optText("label"))
        VaultCategory.CARDS -> hit(row.optText("brand"), row.optText("holder"), row.optText("last4"), row.optText("label"))
        VaultCategory.ADDRESSES -> hit(
            row.optText("label"), row.optText("city"), row.optText("street"),
            row.optText("number"), row.optText("postalCode"), row.optText("country"),
        )
        VaultCategory.PERSONAL -> {
            if (hit(row.optText("label"))) return true
            val fields = row.optJSONObject("fields") ?: return false
            fields.keys().asSequence().any { key -> hit(key, fields.optText(key)) }
        }
        VaultCategory.NOTES -> hit(row.optText("label"))
        VaultCategory.IDS -> hit(row.optText("label"), row.optText("idType"), row.optText("holder"))
    }
}

/**
 * Write-body builders for POST /vault/items, PUT /vault/items/:id and the /addresses CRUD
 * (§4.1 shapes). List reads are GETs — there is no "list body"; these builders only ever
 * feed writes the user explicitly saved. Blank secret fields are OMITTED on edits (the
 * host keeps the existing DPAPI blob) — except cards, which always re-collect all four
 * secret fields (§4.1 card re-collect rule).
 */
object VaultBodies {

    fun login(site: String, username: String, password: String, editing: Boolean): JSONObject {
        val body = JSONObject()
            .put("kind", "login")
            .put("site", site.trim())
            .put("username", username.trim())
        if (password.isNotBlank() || !editing) body.put("password", password)
        return body
    }

    fun card(
        number: String,
        expMonth: String,
        expYear: String,
        cvv: String,
        holder: String,
        brand: String,
        editing: Boolean,
    ): JSONObject {
        val body = JSONObject()
            .put("kind", "card")
            .put("number", digitsOnly(number))
            .put("expMonth", parseMonth(expMonth))
            .put("expYear", parseYear(expYear))
            .put("cvv", digitsOnly(cvv))
        // Optional metadata: blank is OMITTED on an add (the host defaults brand to
        // 'card', holder to ''), but ALWAYS written on an edit — a PUT updates only the
        // keys present in the body, so a field the user cleared must go out as '' or the
        // stored value silently survives (W4 verification fix).
        if (holder.isNotBlank() || editing) body.put("holder", holder.trim())
        if (brand.isNotBlank() || editing) body.put("brand", brand.trim())
        return body
    }

    fun personal(label: String, fields: JSONObject): JSONObject = JSONObject()
        .put("kind", "personal")
        .put("label", label.trim())
        .put("fields", fields)

    fun note(label: String, text: String, editing: Boolean): JSONObject {
        val body = JSONObject().put("kind", "note").put("label", label.trim())
        if (text.isNotBlank() || !editing) body.put("text", text)
        return body
    }

    fun id(
        label: String,
        idType: String,
        number: String,
        expires: String,
        holder: String,
        editing: Boolean,
    ): JSONObject {
        val body = JSONObject()
            .put("kind", "id")
            .put("label", label.trim())
            .put("idType", idType.trim())
        if (number.isNotBlank() || !editing) body.put("number", number.trim())
        // Same clear-to-'' rule as card: on an edit a cleared expires/holder must be
        // written explicitly, or the PUT leaves the stored value untouched.
        if (expires.isNotBlank() || editing) body.put("expires", expires.trim())
        if (holder.isNotBlank() || editing) body.put("holder", holder.trim())
        return body
    }

    /** The /addresses POST/PUT body (server.ts camelCase fields, label required). */
    fun address(
        label: String,
        street: String,
        number: String,
        postalCode: String,
        city: String,
        country: String,
    ): JSONObject = JSONObject()
        .put("label", label.trim())
        .put("street", street.trim())
        .put("number", number.trim())
        .put("postalCode", postalCode.trim())
        .put("city", city.trim())
        .put("country", country.trim())

    /** Returns an error message, or null when the body satisfies the §4.1 rules. */
    fun validate(category: VaultCategory, body: JSONObject, editing: Boolean): String? =
        when (category) {
            VaultCategory.LOGINS -> {
                if (body.optText("site").isBlank()) "site required"
                else if (body.optText("username").isBlank()) "username required"
                // On an edit a BLANK password field is omitted from the body (keep the
                // saved DPAPI blob); only a POST, or a body that somehow carries an
                // empty secret, fails.
                else if ((body.has("password") || !editing) && body.optText("password").isBlank()) "password required"
                else null
            }
            VaultCategory.CARDS -> {
                val number = body.optText("number")
                if (number.length < 13 || number.length > 19) "card number must be 13–19 digits"
                else if (body.optInt("expMonth") !in 1..12) "expiry month must be 1–12"
                else if (body.optInt("expYear") < 2000) "expiry year required"
                else if (body.optText("cvv").length !in 3..4) "CVV must be 3–4 digits"
                else null
            }
            VaultCategory.PERSONAL ->
                if (body.optText("label").isBlank()) "label required" else null
            VaultCategory.NOTES -> {
                if (body.optText("label").isBlank()) "label required"
                else if ((body.has("text") || !editing) && body.optText("text").isBlank()) "text required"
                else null
            }
            VaultCategory.IDS -> {
                if (body.optText("label").isBlank()) "label required"
                else if (body.optText("idType").isBlank()) "type required"
                else if ((body.has("number") || !editing) && body.optText("number").isBlank()) "number required"
                else null
            }
            // Unreachable for writes (addresses validate separately) — kept total.
            VaultCategory.ADDRESSES -> validateAddress(body)
        }

    /** /addresses rule: label required (server.ts rejects an empty one too). */
    fun validateAddress(body: JSONObject): String? =
        if (body.optText("label").isBlank()) "label required" else null

    fun digitsOnly(value: String): String = value.filter { it.isDigit() }

    /** "7" → 7, "07" → 7, garbage → 0 (which validate rejects). */
    fun parseMonth(value: String): Int = digitsOnly(value).takeWhile { it.isDigit() }.toIntOrNull() ?: 0

    /** "27" → 2027, "2027" → 2027, garbage → 0 (which validate rejects). */
    fun parseYear(value: String): Int {
        val year = parseMonth(value)
        return if (year in 1..99) 2000 + year else year
    }
}

/**
 * The reveal flow's pure state machine (V-12): Closed → (Reveal tap) → Confirming →
 * (hold COMPLETES — the gate) → Requesting → (POST /vault/items/:id/reveal answers) →
 * Revealed → (Hide tap, dialog dismiss, or 30 s auto-mask) → Closed; failures land in
 * Failed and never show values. There is exactly one transition into Requesting and it
 * originates from a completed hold — a plain tap or a released-early hold never reaches
 * the network, mirroring the always-allow gate (APPR-04).
 */
object VaultReveal {

    /** §8: a revealed value re-masks itself after 30 s. */
    const val AUTO_MASK_MS = 30_000L

    /** Kinds whose DPAPI secret exists — the only ones with a Reveal affordance. */
    private val REVEALABLE = setOf("login", "card", "note", "id")

    fun canReveal(kind: String): Boolean = kind in REVEALABLE

    sealed interface State {
        data object Closed : State
        data class Confirming(val itemId: String, val kind: String, val title: String) : State
        data class Requesting(val itemId: String, val kind: String, val title: String) : State
        data class Revealed(
            val itemId: String,
            val kind: String,
            val title: String,
            val rows: List<Pair<String, String>>,
            val revealedAtMs: Long,
        ) : State
        data class Failed(val itemId: String, val kind: String, val title: String, val message: String) : State
    }

    fun open(itemId: String, kind: String, title: String): State =
        State.Confirming(itemId, kind, title)

    /** THE GATE: only a completed hold from Confirming opens the request. */
    fun onHoldCompleted(state: State): State {
        val confirming = state as? State.Confirming ?: return state
        return State.Requesting(confirming.itemId, confirming.kind, confirming.title)
    }

    fun onResult(state: State, payload: JSONObject?, error: String?, nowMs: Long): State {
        val requesting = state as? State.Requesting ?: return state
        if (error != null) return State.Failed(requesting.itemId, requesting.kind, requesting.title, error)
        return State.Revealed(
            requesting.itemId,
            requesting.kind,
            requesting.title,
            revealRows(requesting.kind, payload ?: JSONObject()),
            nowMs,
        )
    }

    /** Hide — explicit or via dismiss — always clears whatever the dialog was showing. */
    fun onHide(state: State): State = State.Closed

    /** The auto-mask tick: a Revealed state older than 30 s falls back to Closed. */
    fun onTick(state: State, nowMs: Long): State {
        val revealed = state as? State.Revealed ?: return state
        return if (nowMs - revealed.revealedAtMs >= AUTO_MASK_MS) State.Closed else state
    }

    /** Seconds left before the auto-mask, for the dialog's caption. */
    fun secondsLeft(state: State, nowMs: Long): Long {
        val revealed = state as? State.Revealed ?: return 0
        return ((revealed.revealedAtMs + AUTO_MASK_MS - nowMs) / 1_000L).coerceAtLeast(0)
    }

    /** The (label, value) rows a reveal shows, per §4.1's response shapes. */
    fun revealRows(kind: String, payload: JSONObject): List<Pair<String, String>> = when (kind) {
        "login" -> listOf(
            "Username" to payload.optText("username"),
            "Password" to payload.optText("password"),
        )
        "card" -> buildList {
            add("Number" to groupCardNumber(payload.optText("number")))
            add("Expiry" to cardExpiry(payload.optInt("expMonth"), payload.optInt("expYear")))
            add("CVV" to payload.optText("cvv"))
            payload.optText("holder").takeIf { it.isNotBlank() }?.let { add("Holder" to it) }
        }
        "note" -> listOf("Text" to payload.optText("text"))
        "id" -> listOf("Number" to payload.optText("number"))
        else -> emptyList()
    }

    /** Card numbers display in the standard blocks of four (reveal only, never lists). */
    fun groupCardNumber(number: String): String =
        VaultBodies.digitsOnly(number).chunked(4).joinToString(" ")

    /** MM/YY from the host's expMonth/expYear; a 4-digit year reads as its last two. */
    fun cardExpiry(expMonth: Int, expYear: Int): String {
        if (expMonth <= 0 || expYear <= 0) return ""
        val mm = expMonth.toString().padStart(2, '0')
        val yy = if (expYear > 99) (expYear % 100).toString().padStart(2, '0') else expYear.toString().padStart(2, '0')
        return "$mm/$yy"
    }
}

/**
 * The screen's per-category cache of masked rows (the AppGraph pattern — the connection
 * and the activity share stores; nothing persists here: the laptop is the vault). The
 * REST refresh is the source of truth; the cache just keeps tab switches flicker-free.
 */
class VaultStore {

    private val _items = MutableStateFlow<Map<String, List<JSONObject>>>(emptyMap())
    val items: StateFlow<Map<String, List<JSONObject>>> = _items

    /** Replace one category's masked rows from its list route body (a bare JSON array). */
    fun load(categoryId: String, body: String) {
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return
        val rows = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        _items.value = _items.value + (categoryId to rows)
    }

    /** Local removal after a confirmed delete — the refresh that follows re-syncs. */
    fun remove(categoryId: String, id: String) {
        val remaining = (_items.value[categoryId] ?: emptyList()).filterNot { it.optText("id") == id }
        _items.value = _items.value + (categoryId to remaining)
    }

    fun rows(categoryId: String): List<JSONObject> = _items.value[categoryId] ?: emptyList()

    /** Which category holds a given item id (the vault/<id> deep link's focus lookup). */
    fun categoryOf(id: String): VaultCategory? =
        VaultCategory.entries.firstOrNull { category -> rows(category.id).any { it.optText("id") == id } }
}
