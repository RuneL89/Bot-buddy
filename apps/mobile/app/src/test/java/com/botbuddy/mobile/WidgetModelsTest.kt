package com.botbuddy.mobile

import com.botbuddy.mobile.data.buyConfirmQuestion
import com.botbuddy.mobile.data.inferWidgetType
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.orderMessage
import com.botbuddy.mobile.data.orderSteps
import com.botbuddy.mobile.data.productUiFrom
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Sprint 5 widget contract (R1-03): the `inferWidget` type port, the product mapper's
 * field handling and order phrasing, and the order-status step states — all pinned on
 * the JVM against the desktop's widgets.tsx behavior.
 */
class WidgetModelsTest {

    // ---------- inferWidgetType (widgets.tsx inferWidget) ----------

    @Test
    fun `declared types win when known`() {
        assertEquals("products", inferWidgetType(JSONObject("""{"type":"products","items":[]}""")))
        assertEquals("chips", inferWidgetType(JSONObject("""{"type":"chips","items":["a"]}""")))
    }

    @Test
    fun `shape inference covers the desktop fallbacks`() {
        assertEquals("order-status", inferWidgetType(JSONObject("""{"steps":[{"label":"Ordered"}]}""")))
        assertEquals("choice", inferWidgetType(JSONObject("""{"options":["Blue","Black"]}""")))
        assertEquals("products", inferWidgetType(JSONObject("""{"items":[{"title":"Sweater","price":"49,90 €"}]}""")))
        assertEquals("places", inferWidgetType(JSONObject("""{"items":[{"label":"Home","address":"Mannerheimintie 1"}]}""")))
        assertEquals("places", inferWidgetType(JSONObject("""{"items":[{"label":"Home","addressFields":{"city":"Helsinki"}}]}""")))
        // An object row WITH a price is a product, not a place.
        assertEquals("products", inferWidgetType(JSONObject("""{"items":[{"label":"Sweater","price":"49 €"}]}""")))
        assertEquals("chips", inferWidgetType(JSONObject("""{"items":["more like this","cheaper"]}""")))
        assertEquals("image", inferWidgetType(JSONObject("""{"url":"https://x/img.jpg","caption":"view"}""")))
        assertEquals("image", inferWidgetType(JSONObject("""{"url":"https://x/img.jpg"}""")))
        assertEquals("link", inferWidgetType(JSONObject("""{"url":"https://x/page","title":"A page"}""")))
    }

    @Test
    fun `long strings and unknown shapes are rejected`() {
        assertNull(inferWidgetType(JSONObject("""{"items":["${"x".repeat(90)}"]}""")))
        assertNull(inferWidgetType(JSONObject("""{"title":"nothing usable"}""")))
        assertNull(inferWidgetType(JSONObject("""{"type":"mystery","items":[]}""")))
    }

    // ---------- product mapper (widgets.tsx ProductItem) ----------

    @Test
    fun `product fields map with name fallback and null-safe details`() {
        val product = productUiFrom(
            JSONObject(
                """
                {"name":"Merino sweater","price":"45,90 €","tag":"Good match","shop":"Zalando",
                 "url":"https://zalando/p","image":"https://img/p.jpg","about":"100% merino wool.",
                 "details":{"Material":"Merino wool","Fit":null,"Colors":["Blue","Black"]}}
                """.trimIndent(),
            ),
        )
        assertEquals("Merino sweater", product.title)
        assertEquals("45,90 €", product.price) // shown verbatim — no reformatting
        assertEquals("Good match", product.tag)
        assertEquals("Zalando", product.shop)
        assertEquals("100% merino wool.", product.about)
        // null reads as "", arrays join — never the literal text "null" (ENG-02). Rows are
        // compared as a map: Android's org.json (production) preserves the JSON's key order
        // like the desktop, but the JVM test lib's org.json reorders keys.
        assertEquals(
            mapOf("Material" to "Merino wool", "Fit" to "", "Colors" to "Blue, Black"),
            product.details.toMap(),
        )
    }

    @Test
    fun `missing details read as empty`() {
        val product = productUiFrom(JSONObject("""{"title":"Thing"}"""))
        assertEquals("Thing", product.title)
        assertEquals("", product.price)
        assertEquals(emptyList<Pair<String, String>>(), product.details)
    }

    @Test
    fun `order message matches the desktop phrasing exactly`() {
        // Desktop: "Order the ${title} from ${shop | the shop} (${price}) — ${url}".
        assertEquals(
            "Order the Merino sweater from Zalando (45,90 €) — https://zalando/p",
            orderMessage(productUiFrom(JSONObject("""{"title":"Merino sweater","price":"45,90 €","shop":"Zalando","url":"https://zalando/p"}"""))),
        )
        assertEquals(
            "Order the Blue socks from the shop",
            orderMessage(productUiFrom(JSONObject("""{"title":"Blue socks"}"""))),
        )
        // A blank-string shop falls back to "the shop" too.
        assertEquals(
            "Order the Blue socks from the shop",
            orderMessage(productUiFrom(JSONObject("""{"title":"Blue socks","shop":""}"""))),
        )
    }

    @Test
    fun `buy confirm question names product and price`() {
        assertEquals(
            "Buy Merino sweater for 45,90 €?",
            buyConfirmQuestion(productUiFrom(JSONObject("""{"title":"Merino sweater","price":"45,90 €"}"""))),
        )
        assertEquals("Buy Blue socks?", buyConfirmQuestion(productUiFrom(JSONObject("""{"title":"Blue socks"}"""))))
    }

    // ---------- order-status steps ----------

    @Test
    fun `steps keep labels and default missing states to todo`() {
        val steps = orderSteps(
            JSONObject(
                """{"steps":[{"label":"Ordered","state":"done"},{"label":"Packed","state":"active"},{"label":"Shipped"}]}""",
            ),
        )
        assertEquals(listOf("Ordered" to "done", "Packed" to "active", "Shipped" to "todo"), steps.map { it.label to it.state })
        assertEquals(0, orderSteps(JSONObject("{}")).size)
        // An unknown state value falls back to todo rather than leaking through.
        assertEquals("todo", orderSteps(JSONObject("""{"steps":[{"label":"X","state":"weird"}]}"""))[0].state)
    }

    @Test
    fun `save address posts the place fields`() {
        // F-23: the places widget's Save address → POST /addresses, field names exactly
        // as the host route reads them (label required; street/number/postalCode/city/country).
        val body = com.botbuddy.mobile.data.addressBodyFrom(
            label = "Home",
            address = "12 Marina Way",
            notes = "blue door",
        )
        assertEquals("Home", body.optText("label"))
        assertEquals("12 Marina Way", body.optText("street"))
        assertEquals("blue door", body.optText("notes"))
        assertEquals("", body.optText("number"))
        assertEquals("", body.optText("postalCode"))
        assertEquals("", body.optText("city"))
        assertEquals("", body.optText("country"))
    }
}
