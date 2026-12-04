package com.botbuddy.mobile

import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.textAt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression for ENG-02: org.json's optString hands back the literal text "null" for JSON
 * null values, which used to reach chat and session titles as the word "null". The helpers
 * must read missing keys and nulls as "".
 */
class JsonTextTest {

    @Test
    fun `missing key reads as empty`() {
        val row = JSONObject("""{"id": "s1"}""")
        assertEquals("", row.optText("title"))
    }

    @Test
    fun `json null reads as empty`() {
        val row = JSONObject("""{"id": "s1", "title": null}""")
        assertEquals("", row.optText("title"))
    }

    @Test
    fun `real values pass through`() {
        val row = JSONObject("""{"id": "s1", "title": "Sweater search", "last_active_at": "2026-12-04T10:00:00Z"}""")
        assertEquals("s1", row.optText("id"))
        assertEquals("Sweater search", row.optText("title"))
        assertEquals("2026-12-04T10:00:00Z", row.optText("last_active_at"))
    }

    @Test
    fun `a message row with null content reads as empty`() {
        // The shape GET /messages returns; a null content must not render as "null".
        val row = JSONObject("""{"id": "m1", "role": "user", "content": null}""")
        assertEquals("user", row.optText("role"))
        assertEquals("", row.optText("content"))
    }

    @Test
    fun `array entries - null and out of range read as empty`() {
        val options = JSONArray("""["Buy now", null]""")
        assertEquals("Buy now", options.textAt(0))
        assertEquals("", options.textAt(1))
        assertEquals("", options.textAt(9))
    }

    @Test
    fun `a widget with null fields renders no literal null`() {
        val widget = JSONObject(
            """{"title": null, "subtitle": null, "url": null,
                "products": [{"title": null, "name": null, "price": null}]}""",
        )
        assertEquals("", widget.optText("title"))
        assertEquals("", widget.optText("subtitle"))
        assertEquals("", widget.optText("url"))
        val product = widget.optJSONArray("products")!!.optJSONObject(0)!!
        assertEquals("", product.optText("title").ifBlank { product.optText("name") })
        assertEquals("", product.optText("price"))
    }

    @Test
    fun `null numeric and boolean fields also read as empty strings`() {
        val row = JSONObject("""{"versionCode": null, "queued": null}""")
        assertEquals("", row.optText("versionCode"))
        assertEquals("", row.optText("queued"))
    }
}
