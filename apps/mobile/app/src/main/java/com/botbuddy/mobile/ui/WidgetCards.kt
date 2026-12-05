package com.botbuddy.mobile.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.OrderStepUi
import com.botbuddy.mobile.data.ProductUi
import com.botbuddy.mobile.data.addressBodyFrom
import com.botbuddy.mobile.data.buyConfirmQuestion
import com.botbuddy.mobile.data.inferWidgetType
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.orderMessage
import com.botbuddy.mobile.data.orderSteps
import com.botbuddy.mobile.data.productUiFrom
import com.botbuddy.mobile.data.textAt
import com.botbuddy.mobile.ui.theme.Danger
import com.botbuddy.mobile.ui.theme.Ok
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The widget kit (sprint 5, R1-03): a faithful phone port of the desktop's
 * `widgets.tsx` — all seven types, the product detail sheet with the Buy → confirm →
 * "Order the …" flow, the image lightbox, and tappable links. Field semantics live in
 * `data/WidgetModels.kt` (pure, JVM-tested); this file is layout only. Widgets may use
 * the full bubble width (RICH-08 — the old 300 dp cap is gone).
 */

/** Interactive chat cards from the laptop; dispatches on the ported type inference. */
@Composable
fun WidgetCard(
    json: JSONObject,
    onWidgetSend: (String) -> Unit,
    onToast: (String) -> Unit,
    // F-23: the places widget saves addresses through the laptop's API (device-allowed
    // since sprint 8); null api or an offline link renders the read-only card.
    api: ApiClient? = null,
    online: Boolean = true,
) {
    when (inferWidgetType(json)) {
        "products" -> ProductsWidget(widgetItems(json), onWidgetSend, onToast)
        "places" -> PlacesWidget(json.optText("prompt"), placesFrom(json), api, online, onToast)
        "choice" -> ChoiceWidget(json.optText("prompt"), stringList(json.optJSONArray("options")), onWidgetSend)
        "chips" -> ChipsWidget(chipsFrom(json), onWidgetSend)
        "image" -> ImageWidget(json.optText("url"), json.optText("caption"))
        "link" -> LinkWidget(json.optText("url"), json.optText("title"), json.optText("description"), json.optText("image"))
        "order-status" -> OrderStatusWidget(json.optText("title"), orderSteps(json), json.optText("note"))
        else -> WidgetUnavailableChip()
    }
}

/** Unknown or malformed shape: a collapsed chip — never raw JSON, never missing (plan §4.5). */
@Composable
private fun WidgetUnavailableChip() {
    Text(
        "Widget unavailable",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * Widget images are external shop/photo URLs: Coil loads them plain (no device-token
 * headers — they are not laptop files). Only https loads (audit CHAT-09 hygiene: mixed
 * content on the phone is a tracking beacon risk); anything else fails loudly to the
 * red box, matching the markdown image failure style.
 */
@Composable
private fun WidgetImage(url: String, contentDescription: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    if (url.startsWith("https://")) {
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            contentScale = contentScale,
            error = ColorPainter(Danger),
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Text("⌘", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------- products ----------

/**
 * Stacked product cards (plan §4.5): image, two-line title, coral price, tag and shop
 * chips; a tap opens the detail sheet. The desktop scrolls these sideways; on a phone
 * the stack keeps every option visible at once (sprint demo: "the sweater options as
 * stacked cards").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductsWidget(items: List<ProductUi>, onWidgetSend: (String) -> Unit, onToast: (String) -> Unit) {
    var selected by remember { mutableStateOf<ProductUi?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for (item in items) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selected = item }
                    .semantics { contentDescription = "Product: ${item.title}. Tap for details" },
            ) {
                Column {
                    WidgetImage(
                        url = item.image,
                        contentDescription = item.title,
                        modifier = Modifier.fillMaxWidth().height(140.dp),
                    )
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.price.isNotBlank()) {
                            // Coral price, matching the desktop's w-product-price accent.
                            Text(item.price, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (item.tag.isNotBlank() || item.shop.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                                if (item.tag.isNotBlank()) MetaChip(item.tag, primary = true)
                                // Long shop names must truncate, not wrap one character per line.
                                if (item.shop.isNotBlank()) MetaChip(item.shop, modifier = Modifier.widthIn(max = 150.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    // The detail sheet (RICH-06): large image, About, Details rows, Buy now → inline
    // confirm → the desktop's exact order phrasing through the composer's send path.
    selected?.let { item ->
        ModalBottomSheet(onDismissRequest = { selected = null }) {
            ProductDetail(item, onWidgetSend, onToast, onClose = { selected = null })
        }
    }
}

@Composable
private fun ProductDetail(item: ProductUi, onWidgetSend: (String) -> Unit, onToast: (String) -> Unit, onClose: () -> Unit) {
    // The Buy flow's second stage: the button turns into the inline confirm question —
    // the desktop's ProductModal confirming state, laid out for a phone column.
    var confirming by remember { mutableStateOf(false) }
    // F-15: the sheet's bottom rows (Buy now, links) must clear the system navigation bar.
    // F-16: a long description/Details list must SCROLL — the end of the sheet (and the
    // buy actions that sit above it) is reachable, never cut off.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        WidgetImage(
            url = item.image,
            contentDescription = item.title,
            modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)),
        )
        if (item.shop.isNotBlank()) {
            Text(item.shop, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 10.dp))
        }
        Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 2.dp))
        if (item.price.isNotBlank()) {
            Text(item.price, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (item.tag.isNotBlank()) {
            MetaChip(item.tag, primary = true, modifier = Modifier.padding(top = 4.dp))
        }
        if (confirming) {
            // Inline confirm (RICH-06): the question names the product and the price, so
            // a stray tap can never start a purchase by accident.
            Column(modifier = Modifier.padding(top = 12.dp)) {
                Text(buyConfirmQuestion(item), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Buddy shops in its own browser and asks before paying.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = { confirming = false }) { Text("Cancel") }
                    Button(onClick = {
                        onWidgetSend(orderMessage(item))
                        // Desktop parity (ProductModal.startOrder).
                        onToast("Order started — Buddy asks before any payment")
                        onClose()
                    }) { Text("Start order") }
                }
            }
        } else {
            Button(onClick = { confirming = true }, modifier = Modifier.padding(top = 12.dp)) {
                Text("Buy now")
            }
        }
        if (item.about.isNotBlank()) {
            DetailSectionTitle("About", modifier = Modifier.padding(top = 14.dp))
            Text(item.about, style = MaterialTheme.typography.bodySmall)
        }
        if (item.details.isNotEmpty()) {
            DetailSectionTitle("Details", modifier = Modifier.padding(top = 14.dp))
            for ((key, value) in item.details) {
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(key, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
                    Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
            }
        }
        if (item.url.isNotBlank()) {
            DetailSectionTitle("Links", modifier = Modifier.padding(top = 14.dp))
            LinkPill(url = item.url, label = "Product page ↗")
        }
    }
}

// ---------- places ----------

/**
 * Place cards (RICH-03): label, address, notes, an Open-in-Maps link — and, since the
 * HW-4 device allowlist admits POST /addresses, a F-23 "Save address" button per card:
 * it posts the place fields to the laptop (audited there), toasts the outcome, and
 * disables offline. Saving needs an [api]; without one the card stays read-only.
 */
@Composable
private fun PlacesWidget(
    prompt: String,
    places: List<PlaceCardUi>,
    api: ApiClient?,
    online: Boolean,
    onToast: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (prompt.isNotBlank()) WidgetPrompt(prompt)
        for (place in places) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(place.label, style = MaterialTheme.typography.titleSmall)
                    if (place.address.isNotBlank()) {
                        Text(place.address, style = MaterialTheme.typography.bodySmall)
                    }
                    if (place.notes.isNotBlank()) {
                        Text(
                            place.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (place.mapsUrl.isNotBlank()) {
                        LinkPill(url = place.mapsUrl, label = "Google Maps ↗", modifier = Modifier.padding(top = 4.dp))
                    }
                    if (api != null && place.label.isNotBlank()) {
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        var saving by remember(place.label) { mutableStateOf(false) }
                        OutlinedButton(
                            onClick = {
                                if (saving) return@OutlinedButton
                                saving = true
                                scope.launch {
                                    val body = addressBodyFrom(place.label, place.address, place.notes)
                                    runCatching {
                                        withContext(Dispatchers.IO) { api.request("/addresses", "POST", body) }
                                    }.onSuccess {
                                        onToast("Address saved on the laptop")
                                    }.onFailure {
                                        onToast(it.message ?: "couldn't save the address")
                                    }
                                    saving = false
                                }
                            },
                            enabled = online && !saving,
                            modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                        ) {
                            Text(if (saving) "Saving…" else "Save address")
                        }
                    }
                }
            }
        }
    }
}

// ---------- choice / chips ----------

/** Choice card (RICH-07): the prompt is the question — it renders above the options. */
@Composable
private fun ChoiceWidget(prompt: String, options: List<String>, onWidgetSend: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (prompt.isNotBlank()) WidgetPrompt(prompt)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = if (prompt.isNotBlank()) 6.dp else 0.dp)) {
            for (option in options) {
                // Full-width rows (plan §4.5); a tap sends the option, interrupting Buddy
                // on purpose — same semantics as the desktop's w-choice buttons.
                OutlinedButton(onClick = { onWidgetSend(option) }, modifier = Modifier.fillMaxWidth()) {
                    Text(option, maxLines = 2)
                }
            }
        }
    }
}

/** Wrapped chips (plan §4.5): tap sends the chip's text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipsWidget(items: List<String>, onWidgetSend: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        for (item in items) {
            Text(
                item,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 2,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { onWidgetSend(item) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics { contentDescription = "Send: $item" },
            )
        }
    }
}

// ---------- image / link / order-status ----------

/**
 * Image widget (RICH-03): rounded image with its caption; a tap opens the same
 * full-screen dialog the markdown images use ([CoilImageTransformer.fullscreen] — one
 * lightbox in the app, hosted once in ChatScreen so polls can't flicker it shut).
 */
@Composable
private fun ImageWidget(url: String, caption: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        WidgetImage(
            url = url,
            contentDescription = caption.ifBlank { "image" },
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = url.startsWith("https://")) { CoilImageTransformer.fullscreen.value = url },
        )
        if (caption.isNotBlank()) {
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Link preview (RICH-05): site host, title, description, optional image — and the whole
 * card opens the URL on the phone (the "Open on the laptop" split is an R3 concern).
 */
@Composable
private fun LinkWidget(url: String, title: String, description: String, image: String) {
    // The desktop strips a leading www. for the host line and keeps the raw URL as
    // fallback title; an unparseable url stays raw (widgets.tsx LinkPreview).
    val host = remember(url) {
        runCatching {
            java.net.URI(url).host?.removePrefix("www.").orEmpty()
        }.getOrNull().orEmpty().ifBlank { url }
    }
    val browser = LocalUriHandler.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { runCatching { browser.openUri(url) } }
            .semantics { contentDescription = "Open link: ${title.ifBlank { url }}" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (image.isNotBlank()) {
                WidgetImage(
                    url = image,
                    contentDescription = "",
                    modifier = Modifier.width(72.dp).height(72.dp),
                )
            }
            Column(modifier = Modifier.padding(10.dp).weight(1f)) {
                Text(host, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                Text(
                    title.ifBlank { url },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (description.isNotBlank()) {
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Order status (RICH-03): a vertical stepper — ✓ done (green), pulsing dot active,
 * ○ to-do — with the title as prompt and the note underneath.
 */
@Composable
private fun OrderStatusWidget(title: String, steps: List<OrderStepUi>, note: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (title.isNotBlank()) WidgetPrompt(title)
        for (step in steps) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                StepDot(step.state)
                Spacer(Modifier.width(8.dp))
                Text(
                    step.label,
                    style = if (step.state == "active") MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                    color = when (step.state) {
                        "done" -> MaterialTheme.colorScheme.onSurfaceVariant
                        "active" -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (note.isNotBlank()) {
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** The stepper's state dot: green ✓, pulsing coral ●, hollow ○ (desktop w-step-dot). */
@Composable
private fun StepDot(state: String) {
    val transition = rememberInfiniteTransition(label = "order-step")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "order-step-pulse",
    )
    Box(
        modifier = Modifier
            .size(18.dp)
            .semantics {
                contentDescription = when (state) {
                    "done" -> "step done"
                    "active" -> "step in progress"
                    else -> "step to do"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (state) {
            "done" -> Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Ok),
                contentAlignment = Alignment.Center,
            ) {
                Text("✓", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.surface)
            }
            "active" -> Box(
                Modifier
                    .size(12.dp)
                    .alpha(pulse)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
            else -> Box(
                Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
            )
        }
    }
}

// ---------- shared bits ----------

/** The muted question line above choice/places/order content (desktop w-prompt). */
@Composable
private fun WidgetPrompt(prompt: String) {
    Text(
        prompt,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun MetaChip(label: String, primary: Boolean = false, modifier: Modifier = Modifier) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun DetailSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(bottom = 4.dp))
}

/** Tappable http(s) link inside a widget card (maps links, product pages). */
@Composable
private fun LinkPill(url: String, label: String, modifier: Modifier = Modifier) {
    val browser = LocalUriHandler.current
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.secondary,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { runCatching { browser.openUri(url) } }
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .semantics { contentDescription = "Open $label" },
    )
}

// ---------- array readers (desktop field names, lenient like widgets.tsx) ----------

/** Product rows: the desktop contract's `items`, with the `products` key kept as fallback. */
private fun widgetItems(json: JSONObject): List<ProductUi> {
    val array = json.optJSONArray("items") ?: json.optJSONArray("products") ?: return emptyList()
    return (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(::productUiFrom) }
}

/** Place rows: label/address/notes/mapsUrl per the desktop PlaceItem. */
private data class PlaceCardUi(val label: String, val address: String, val notes: String, val mapsUrl: String)

private fun placesFrom(json: JSONObject): List<PlaceCardUi> {
    val array = json.optJSONArray("items") ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val place = array.optJSONObject(index) ?: return@mapNotNull null
        PlaceCardUi(
            label = place.optText("label").ifBlank { place.optText("title") },
            address = place.optText("address"),
            notes = place.optText("notes"),
            mapsUrl = place.optText("mapsUrl"),
        )
    }
}

/** Chip texts: the desktop contract's `items` strings, with the `chips` key as fallback. */
private fun chipsFrom(json: JSONObject): List<String> {
    val array = json.optJSONArray("items") ?: json.optJSONArray("chips") ?: return emptyList()
    return stringList(array)
}

private fun stringList(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    return (0 until array.length()).map { index -> array.textAt(index) }.filter { it.isNotBlank() }
}
