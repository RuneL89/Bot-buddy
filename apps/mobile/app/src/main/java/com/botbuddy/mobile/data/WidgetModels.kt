package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure widget contract (sprint 5, R1-03) — a faithful port of the desktop's
 * `widgets.tsx` type inference and field handling, kept free of Android classes so the
 * JVM tests pin it exactly. Layout lives in `ui/WidgetCards.kt`; this file decides WHAT
 * a widget is, not how it looks.
 */

/** The seven desktop widget types (widgets.tsx `WIDGET_TYPES`). */
val WIDGET_TYPES: Set<String> =
    setOf("products", "places", "choice", "image", "link", "order-status", "chips")

/**
 * Type resolution ported from `inferWidget` (widgets.tsx:46-69): the declared `type`
 * wins when it is a known one; otherwise the shape decides — models often omit "type".
 * Returns null for shapes the desktop also rejects; the caller renders a collapsed
 * "Widget unavailable" chip (plan §4.5: never raw JSON, never silently missing).
 */
fun inferWidgetType(json: JSONObject): String? {
    val declared = json.optText("type")
    if (declared in WIDGET_TYPES) return declared
    val steps = json.optJSONArray("steps")
    if (steps != null) return "order-status"
    val options = json.optJSONArray("options")
    if (options != null) return "choice"
    val items = json.optJSONArray("items")
    if (items != null && items.length() > 0) {
        val first = items.opt(0)
        if (first is JSONObject) {
            // A place has a label but no price (or explicit address fields); anything
            // else object-shaped is a product (widgets.tsx lines 57-60).
            val hasPrice = first.has("price") && !first.isNull("price")
            val isPlace = first.has("addressFields") || (first.has("label") && !hasPrice)
            return if (isPlace) "places" else "products"
        }
        if (first is String && first.length < 80) return "chips"
        return null
    }
    val hasUrl = json.optText("url").isNotEmpty()
    if (hasUrl) {
        // A bare url with a caption — or without a title — is an image; a url with a
        // title is a link preview (widgets.tsx lines 63-66).
        return if (json.has("caption") && !json.isNull("caption") || json.optText("title").isEmpty()) {
            "image"
        } else {
            "link"
        }
    }
    return null
}

/** One product row of a `products` widget, mapped from the desktop contract. */
data class ProductUi(
    val title: String,
    /** Shown as-is (the model formats currency; the desktop never re-formats it). */
    val price: String,
    val tag: String,
    val shop: String,
    val url: String,
    /** Image URL; the UI loads only https (widget images come from shop CDNs). */
    val image: String,
    val about: String,
    /** Details rows in the model's own order (desktop: Record<string, string>). */
    val details: List<Pair<String, String>>,
)

/**
 * Field mapping ported from widgets.tsx ProductItem rendering: `title` (with the
 * phone's `name` fallback for older models), `price` verbatim, `tag`, `shop`, `url`,
 * `image`, `about`, and `details` as ordered key/value rows. Missing/null fields read
 * as "" — never the literal text "null" (the [optText] rule).
 */
fun productUiFrom(product: JSONObject): ProductUi {
    val detailsJson = product.optJSONObject("details")
    val details = if (detailsJson != null) {
        detailsJson.keys().asSequence().map { key ->
            val value = detailsJson.opt(key)
            key to when (value) {
                null -> ""
                JSONObject.NULL -> ""
                is JSONArray -> (0 until value.length()).joinToString(", ") { value.textAt(it) }
                else -> value.toString()
            }
        }.toList()
    } else {
        emptyList()
    }
    return ProductUi(
        title = product.optText("title").ifBlank { product.optText("name") },
        price = product.optText("price"),
        tag = product.optText("tag"),
        shop = product.optText("shop"),
        url = product.optText("url"),
        image = product.optText("image"),
        about = product.optText("about"),
        details = details,
    )
}

/**
 * The desktop's exact order phrasing (widgets.tsx `startOrder`): "Order the {title}
 * from {shop | the shop} ({price}) — {url}". The host's shopping flow and the payment
 * policy both key on this pattern, so it must stay byte-identical. One deliberate
 * difference: a blank-string shop reads as "the shop" (the desktop's `??` only catches
 * null/undefined, and an empty shop name would read "from (45,90 €)").
 */
fun orderMessage(item: ProductUi): String {
    val shop = item.shop.ifBlank { "the shop" }
    val price = if (item.price.isBlank()) "" else " (${item.price})"
    val url = if (item.url.isBlank()) "" else " — ${item.url}"
    return "Order the ${item.title} from $shop$price$url"
}

/** The inline confirm question on the Buy flow (sprint contract): "Buy {title} for {price}?" */
fun buyConfirmQuestion(item: ProductUi): String =
    if (item.price.isBlank()) "Buy ${item.title}?" else "Buy ${item.title} for ${item.price}?"

// ---------- F-23: the places widget's Save address ----------

/**
 * The POST /addresses body for one place card, field names read from the host route
 * (label required; street/number/postalCode/city/country). The widget's single address
 * string goes into `street` — the laptop's address list stores it verbatim.
 */
fun addressBodyFrom(label: String, address: String, notes: String): JSONObject = JSONObject()
    .put("label", label.trim())
    .put("street", address.trim())
    .put("number", "")
    .put("postalCode", "")
    .put("city", "")
    .put("country", "")
    .let { body -> if (notes.isBlank()) body else body.put("notes", notes.trim()) }

/** One step of an `order-status` widget. */
data class OrderStepUi(val label: String, val state: String)

/** Steps port from widgets.tsx OrderStatus; a missing state reads as "todo". */
fun orderSteps(json: JSONObject): List<OrderStepUi> {
    val steps = json.optJSONArray("steps") ?: return emptyList()
    return (0 until steps.length()).mapNotNull { index ->
        val step = steps.optJSONObject(index) ?: return@mapNotNull null
        val state = step.optText("state")
        OrderStepUi(
            label = step.optText("label"),
            state = if (state in setOf("done", "active", "todo")) state else "todo",
        )
    }
}
