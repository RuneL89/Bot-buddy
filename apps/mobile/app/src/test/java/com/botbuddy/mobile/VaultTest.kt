package com.botbuddy.mobile

import com.botbuddy.mobile.data.VaultBodies
import com.botbuddy.mobile.data.VaultCategory
import com.botbuddy.mobile.data.VaultReveal
import com.botbuddy.mobile.data.VaultStore
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.vaultListRoute
import com.botbuddy.mobile.data.vaultMatches
import com.botbuddy.mobile.data.vaultRowLine
import com.botbuddy.mobile.data.vaultRowTitle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Vault manager's pure logic (docs/VAULT_PLAN.md §8, V-15): the six-category map and
 * device routes, the masked list-row builders (AC-1's phone face — rows render ONLY from
 * the host's masked list response), the search filter, the write-body builders (§4.1
 * shapes, blanks omitted on edits, cards always re-collect), and the hold-to-confirm
 * reveal state machine whose single path into Requesting starts at a COMPLETED hold.
 * Every value below is fake; no real secret ever appears in this suite.
 */
class VaultTest {

    // ---- Categories and device routes (V-10) --------------------------------------------

    @Test
    fun `the six tabs exist in contract order`() {
        assertEquals(
            listOf("login", "card", "address", "personal", "note", "id"),
            VaultCategory.entries.map { it.id },
        )
        assertEquals(
            listOf("Logins", "Cards", "Addresses", "Personal", "Notes", "IDs"),
            VaultCategory.entries.map { it.label },
        )
    }

    @Test
    fun `categories read their device-admitted list routes`() {
        assertEquals("/vault/items?kind=login", vaultListRoute(VaultCategory.LOGINS))
        assertEquals("/vault/items?kind=card", vaultListRoute(VaultCategory.CARDS))
        assertEquals("/vault/items?kind=personal", vaultListRoute(VaultCategory.PERSONAL))
        assertEquals("/vault/items?kind=note", vaultListRoute(VaultCategory.NOTES))
        assertEquals("/vault/items?kind=id", vaultListRoute(VaultCategory.IDS))
        // Addresses are not vault rows — D-V12 keeps them on the /addresses CRUD.
        assertEquals("/addresses", vaultListRoute(VaultCategory.ADDRESSES))
    }

    // ---- Masked rows (V-10, AC-1's phone face) ------------------------------------------

    @Test
    fun `login rows show site and username`() {
        val row = JSONObject().put("site", "amazon.com").put("username", "ava@example.com")
        assertEquals("amazon.com", vaultRowTitle(VaultCategory.LOGINS, row))
        assertEquals("ava@example.com", vaultRowLine(VaultCategory.LOGINS, row))
    }

    @Test
    fun `card rows show bullets last4 and expiry - never the number`() {
        val row = JSONObject()
            .put("brand", "visa")
            .put("last4", "4242")
            .put("expMonth", 12)
            .put("expYear", 2027)
        assertEquals("visa", vaultRowTitle(VaultCategory.CARDS, row))
        assertEquals("•••• 4242 · 12/27", vaultRowLine(VaultCategory.CARDS, row))
    }

    @Test
    fun `address rows show label and city`() {
        val row = JSONObject().put("label", "Home").put("city", "Linz")
        assertEquals("Home", vaultRowTitle(VaultCategory.ADDRESSES, row))
        assertEquals("Linz", vaultRowLine(VaultCategory.ADDRESSES, row))
    }

    @Test
    fun `note rows show the label only - no preview`() {
        val row = JSONObject().put("label", "Recovery phrase")
        assertEquals("Recovery phrase", vaultRowTitle(VaultCategory.NOTES, row))
        assertEquals("", vaultRowLine(VaultCategory.NOTES, row))
    }

    @Test
    fun `id rows show label and type with the expiry when present`() {
        val withExpiry = JSONObject().put("label", "Passport").put("idType", "passport").put("expires", "2029-01")
        assertEquals("Passport", vaultRowTitle(VaultCategory.IDS, withExpiry))
        assertEquals("passport · expires 2029-01", vaultRowLine(VaultCategory.IDS, withExpiry))
        assertEquals("passport", vaultRowLine(VaultCategory.IDS, JSONObject().put("label", "P").put("idType", "passport")))
    }

    @Test
    fun `personal rows render their non-secret fields`() {
        val row = JSONObject()
            .put("label", "Owner")
            .put("fields", JSONObject().put("name", "Ava").put("phone", "1234"))
        assertEquals("Owner", vaultRowTitle(VaultCategory.PERSONAL, row))
        assertEquals("name: Ava · phone: 1234", vaultRowLine(VaultCategory.PERSONAL, row))
    }

    @Test
    fun `row builders read only masked fields even if a secret sneaks into the row`() {
        // AC-1 belt-and-braces: the builders' field set is fixed, so even a row carrying
        // secret keys cannot leak them into the rendered line.
        val sneakyLogin = JSONObject()
            .put("site", "amazon.com")
            .put("username", "ava@example.com")
            .put("password", "fake-password-value")
        assertFalse(vaultRowLine(VaultCategory.LOGINS, sneakyLogin).contains("fake-password-value"))
        val sneakyCard = JSONObject()
            .put("brand", "visa")
            .put("last4", "4242")
            .put("expMonth", 1)
            .put("expYear", 2027)
            .put("number", "4111111111111111")
        val line = vaultRowLine(VaultCategory.CARDS, sneakyCard)
        assertFalse(line.contains("4111111111111111"))
        assertFalse(line.contains("4111"))
    }

    // ---- Search (V-10) -------------------------------------------------------------------

    @Test
    fun `empty search matches everything`() {
        val row = JSONObject().put("site", "amazon.com")
        assertTrue(vaultMatches(VaultCategory.LOGINS, row, ""))
        assertTrue(vaultMatches(VaultCategory.LOGINS, row, "   "))
    }

    @Test
    fun `search matches per-tab fields case-insensitively`() {
        assertTrue(
            vaultMatches(
                VaultCategory.LOGINS,
                JSONObject().put("site", "amazon.com").put("username", "ava@example.com"),
                "AMAZON",
            ),
        )
        assertTrue(
            vaultMatches(
                VaultCategory.CARDS,
                JSONObject().put("brand", "visa").put("holder", "Ava Tester").put("last4", "4242"),
                "tester",
            ),
        )
        assertTrue(
            vaultMatches(
                VaultCategory.ADDRESSES,
                JSONObject().put("label", "Home").put("city", "Linz"),
                "linz",
            ),
        )
        assertTrue(
            vaultMatches(
                VaultCategory.PERSONAL,
                JSONObject().put("label", "Owner").put("fields", JSONObject().put("name", "Ava")),
                "ava",
            ),
        )
        assertTrue(
            vaultMatches(VaultCategory.NOTES, JSONObject().put("label", "Recovery phrase"), "recovery"),
        )
        assertTrue(
            vaultMatches(
                VaultCategory.IDS,
                JSONObject().put("label", "Passport").put("idType", "passport"),
                "passport",
            ),
        )
    }

    @Test
    fun `non-matching rows are filtered out`() {
        val row = JSONObject().put("site", "amazon.com").put("username", "ava@example.com")
        assertFalse(vaultMatches(VaultCategory.LOGINS, row, "netflix"))
    }

    // ---- Write bodies (V-11, §4.1 shapes) -------------------------------------------------

    @Test
    fun `login bodies carry kind site username password`() {
        val body = VaultBodies.login("  amazon.com ", " ava@example.com ", "fake-password", editing = false)
        assertEquals("login", body.optText("kind"))
        assertEquals("amazon.com", body.optText("site"))
        assertEquals("ava@example.com", body.optText("username"))
        assertEquals("fake-password", body.optText("password"))
    }

    @Test
    fun `card bodies keep digits only and normalize a two-digit year`() {
        val body = VaultBodies.card("4111 1111 1111 1111", "12", "27", "123", "", "", editing = false)
        assertEquals("4111111111111111", body.optText("number"))
        assertEquals(12, body.optInt("expMonth"))
        assertEquals(2027, body.optInt("expYear"))
        assertEquals("123", body.optText("cvv"))
        assertFalse(body.has("holder"))
        assertFalse(body.has("brand"))
    }

    @Test
    fun `personal bodies carry the fields object verbatim`() {
        val fields = JSONObject().put("name", "Ava")
        val body = VaultBodies.personal(" Owner ", fields)
        assertEquals("personal", body.optText("kind"))
        assertEquals("Owner", body.optText("label"))
        assertEquals(fields.toString(), body.optJSONObject("fields").toString())
    }

    @Test
    fun `id bodies move the number to DPAPI and metadata alongside`() {
        val body = VaultBodies.id("Passport", " passport ", " P1234567 ", "2029-01", "Ava", editing = false)
        assertEquals("id", body.optText("kind"))
        assertEquals("passport", body.optText("idType"))
        assertEquals("P1234567", body.optText("number"))
        assertEquals("2029-01", body.optText("expires"))
        assertEquals("Ava", body.optText("holder"))
    }

    @Test
    fun `edit bodies omit blank secrets so the saved DPAPI blob survives`() {
        assertFalse(VaultBodies.login("amazon.com", "ava", "", editing = true).has("password"))
        assertFalse(VaultBodies.note("Label", "", editing = true).has("text"))
        assertFalse(VaultBodies.id("ID", "passport", "", "", "", editing = true).has("number"))
        // A POST never omits the secret field — the host requires it.
        assertTrue(VaultBodies.login("amazon.com", "ava", "", editing = false).has("password"))
    }

    @Test
    fun `card edits always re-collect the secret four`() {
        // §4.1: masked UIs never hold the full number, so an edit is a re-entry — the
        // body always carries number + expiry + cvv, even when the form sent blanks.
        val body = VaultBodies.card("", "", "", "", "", "", editing = true)
        assertTrue(body.has("number") && body.has("expMonth") && body.has("expYear") && body.has("cvv"))
        assertEquals("card number must be 13–19 digits", VaultBodies.validate(VaultCategory.CARDS, body, editing = true))
    }

    @Test
    fun `edits write cleared optional metadata as empty strings`() {
        // W4 verification fix: a PUT only updates present keys, so a field the user
        // cleared must go out as '' — omitting it would silently keep the stored value.
        val idEdit = VaultBodies.id("Passport", "passport", "", "", "", editing = true)
        assertTrue(idEdit.has("expires") && idEdit.has("holder"))
        assertEquals("", idEdit.optText("expires"))
        assertEquals("", idEdit.optText("holder"))
        val cardEdit = VaultBodies.card("4111111111111111", "12", "2027", "123", "", "", editing = true)
        assertTrue(cardEdit.has("brand") && cardEdit.has("holder"))
        assertEquals("", cardEdit.optText("brand"))
        // An ADD keeps the omit path — the host's 'card' brand default must still apply.
        assertFalse(VaultBodies.card("4111111111111111", "12", "2027", "123", "", "", editing = false).has("brand"))
    }

    @Test
    fun `validation follows the host's per-kind rules`() {
        assertEquals(
            "password required",
            VaultBodies.validate(VaultCategory.LOGINS, VaultBodies.login("s", "u", "", editing = false), false),
        )
        assertNull(
            VaultBodies.validate(VaultCategory.LOGINS, VaultBodies.login("s", "u", "", editing = true), true),
        )
        assertEquals(
            "expiry month must be 1–12",
            VaultBodies.validate(
                VaultCategory.CARDS,
                VaultBodies.card("4111111111111111", "13", "2027", "123", "", "", editing = false),
                false,
            ),
        )
        assertEquals(
            "CVV must be 3–4 digits",
            VaultBodies.validate(
                VaultCategory.CARDS,
                VaultBodies.card("4111111111111111", "12", "2027", "12", "", "", editing = false),
                false,
            ),
        )
        assertEquals(
            "label required",
            VaultBodies.validate(VaultCategory.PERSONAL, VaultBodies.personal("", JSONObject()), false),
        )
        assertEquals(
            "text required",
            VaultBodies.validate(VaultCategory.NOTES, VaultBodies.note("L", "", editing = false), false),
        )
        assertNull(VaultBodies.validate(VaultCategory.NOTES, VaultBodies.note("L", "", editing = true), true))
        assertEquals(
            "number required",
            VaultBodies.validate(VaultCategory.IDS, VaultBodies.id("L", "passport", "", "", "", editing = false), false),
        )
    }

    @Test
    fun `address bodies use the server's camelCase fields and demand a label`() {
        val body = VaultBodies.address(" Home ", "Main Street", "1", "4020", "Linz", "Austria")
        assertEquals("Home", body.optText("label"))
        assertEquals("Main Street", body.optText("street"))
        assertEquals("1", body.optText("number"))
        assertEquals("4020", body.optText("postalCode"))
        assertEquals("Linz", body.optText("city"))
        assertEquals("Austria", body.optText("country"))
        assertNull(VaultBodies.validateAddress(body))
        assertEquals("label required", VaultBodies.validateAddress(VaultBodies.address("", "", "", "", "", "")))
    }

    // ---- Reveal state machine (V-12) -------------------------------------------------------

    private fun revealPayload(): JSONObject = JSONObject()
        .put("username", "ava@example.com")
        .put("password", "fake-password-value")

    @Test
    fun `only secret-bearing kinds offer a reveal`() {
        assertTrue(VaultReveal.canReveal("login"))
        assertTrue(VaultReveal.canReveal("card"))
        assertTrue(VaultReveal.canReveal("note"))
        assertTrue(VaultReveal.canReveal("id"))
        // personal has nothing encrypted (§4.1 → 400); addresses are not vault rows.
        assertFalse(VaultReveal.canReveal("personal"))
        assertFalse(VaultReveal.canReveal("address"))
    }

    @Test
    fun `the only path to Requesting is a completed hold from Confirming`() {
        val closed = VaultReveal.onHoldCompleted(VaultReveal.State.Closed)
        assertEquals(VaultReveal.State.Closed, closed)
        var state: VaultReveal.State = VaultReveal.open("vlt-1", "login", "amazon.com")
        // A result cannot land while merely Confirming — no tap shortcut to values.
        state = VaultReveal.onResult(state, revealPayload(), null, nowMs = 1_000)
        assertTrue(state is VaultReveal.State.Confirming)
        state = VaultReveal.onHoldCompleted(state)
        assertTrue(state is VaultReveal.State.Requesting)
    }

    @Test
    fun `a completed hold then the response reveals the login values`() {
        var state: VaultReveal.State = VaultReveal.open("vlt-1", "login", "amazon.com")
        state = VaultReveal.onHoldCompleted(state)
        state = VaultReveal.onResult(state, revealPayload(), null, nowMs = 5_000)
        val revealed = state as VaultReveal.State.Revealed
        assertEquals(
            listOf("Username" to "ava@example.com", "Password" to "fake-password-value"),
            revealed.rows,
        )
    }

    @Test
    fun `failed reveals never show values`() {
        var state: VaultReveal.State = VaultReveal.open("vlt-1", "note", "Recovery")
        state = VaultReveal.onHoldCompleted(state)
        state = VaultReveal.onResult(state, null, "nothing to reveal", nowMs = 5_000)
        val failed = state as VaultReveal.State.Failed
        assertEquals("nothing to reveal", failed.message)
        // And a late answer cannot conjure values out of a Failed state.
        assertEquals(failed, VaultReveal.onResult(failed, revealPayload(), null, nowMs = 6_000))
    }

    @Test
    fun `revealed values auto-mask after 30 s and not before`() {
        var state: VaultReveal.State = VaultReveal.open("vlt-1", "login", "amazon.com")
        state = VaultReveal.onHoldCompleted(state)
        state = VaultReveal.onResult(state, revealPayload(), null, nowMs = 1_000)
        assertEquals(state, VaultReveal.onTick(state, nowMs = 30_999))
        assertEquals(VaultReveal.State.Closed, VaultReveal.onTick(state, nowMs = 31_000))
    }

    @Test
    fun `hide - or anything that dismisses - re-masks immediately`() {
        var state: VaultReveal.State = VaultReveal.open("vlt-1", "login", "amazon.com")
        state = VaultReveal.onHoldCompleted(state)
        state = VaultReveal.onResult(state, revealPayload(), null, nowMs = 1_000)
        assertEquals(VaultReveal.State.Closed, VaultReveal.onHide(state))
    }

    @Test
    fun `reveal rows follow the per-kind response shapes`() {
        val login = VaultReveal.revealRows(
            "login",
            revealPayload(),
        )
        assertEquals(listOf("Username" to "ava@example.com", "Password" to "fake-password-value"), login)
        val card = VaultReveal.revealRows(
            "card",
            JSONObject()
                .put("number", "4111111111111111")
                .put("expMonth", 12)
                .put("expYear", 2027)
                .put("cvv", "123")
                .put("holder", "Ava Tester"),
        )
        assertEquals(
            listOf(
                "Number" to "4111 1111 1111 1111",
                "Expiry" to "12/27",
                "CVV" to "123",
                "Holder" to "Ava Tester",
            ),
            card,
        )
        assertEquals(listOf("Text" to "fake note body"), VaultReveal.revealRows("note", JSONObject().put("text", "fake note body")))
        assertEquals(listOf("Number" to "P1234567"), VaultReveal.revealRows("id", JSONObject().put("number", "P1234567")))
    }

    @Test
    fun `card numbers group in blocks of four and expiry formats MM-slash-YY`() {
        assertEquals("4111 1111 1111 1111", VaultReveal.groupCardNumber("4111111111111111"))
        assertEquals("3782 8224 6310 005", VaultReveal.groupCardNumber("378282246310005"))
        assertEquals("12/27", VaultReveal.cardExpiry(12, 2027))
        assertEquals("01/27", VaultReveal.cardExpiry(1, 27))
        assertEquals("", VaultReveal.cardExpiry(0, 2027))
        assertEquals("", VaultReveal.cardExpiry(12, 0))
    }

    // ---- Store cache ------------------------------------------------------------------------

    @Test
    fun `the store keeps masked rows per category and removes locally`() {
        val store = VaultStore()
        store.load("login", """[{"id":"vlt-1","kind":"login","site":"amazon.com","username":"ava"}]""")
        store.load("note", """[{"id":"vlt-2","kind":"note","label":"Recovery"}]""")
        assertEquals(1, store.rows("login").size)
        assertEquals(VaultCategory.NOTES, store.categoryOf("vlt-2"))
        store.remove("note", "vlt-2")
        assertEquals(0, store.rows("note").size)
        assertNull(store.categoryOf("vlt-2"))
        // The other category's cache survives a delete in this one.
        assertEquals(1, store.rows("login").size)
    }

    @Test
    fun `a malformed list body never corrupts the cache`() {
        val store = VaultStore()
        store.load("login", """[{"id":"vlt-1","site":"amazon.com"}]""")
        store.load("login", "not json at all")
        assertEquals(1, store.rows("login").size)
    }

    // ---- Deep link + destination (V-09) ------------------------------------------------------

    @Test
    fun `botbuddy vault deep links parse to vault targets`() {
        assertEquals("vault", NavTargets.parseDeepLink("botbuddy://vault"))
        assertEquals("vault:vlt-9", NavTargets.parseDeepLink("botbuddy://vault/vlt-9"))
        assertNull(NavTargets.parseDeepLink("botbuddy://vault/"))
        assertNull(NavTargets.parseDeepLink("botbuddy://vaultfoo"))
        assertNull(NavTargets.parseDeepLink("botbuddy://vault/not-an-id path"))
    }

    @Test
    fun `the approval deep link still parses beside the vault one`() {
        assertEquals("approval:apr_9", NavTargets.parseDeepLink("botbuddy://approval/apr_9"))
        assertNull(NavTargets.parseDeepLink(null))
        assertNull(NavTargets.parseDeepLink("https://example.com/vault/x"))
    }

    @Test
    fun `the vault destination is a hub sub-screen backing out to hub`() {
        assertEquals(18, Destinations.VAULT)
        assertTrue(Destinations.isHubSubScreen(Destinations.VAULT))
        assertEquals(Destinations.HUB, Destinations.backTarget(Destinations.VAULT))
        assertEquals(Destinations.VAULT, Destinations.resolveTarget("vault"))
    }
}
