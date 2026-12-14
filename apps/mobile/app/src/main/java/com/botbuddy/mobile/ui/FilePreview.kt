package com.botbuddy.mobile.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.OfficeKind
import com.botbuddy.mobile.data.docxPlainText
import com.botbuddy.mobile.data.officeKind
import com.botbuddy.mobile.data.optText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun isPdf(path: String) = path.lowercase().endsWith(".pdf")
private fun isImage(path: String) = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp").any { path.lowercase().endsWith(it) }

private fun mimeFor(path: String): String = when (path.substringAfterLast('.').lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "pdf" -> "application/pdf"
    "txt", "md" -> "text/plain"
    "csv" -> "text/csv"
    "zip" -> "application/zip"
    "mp4" -> "video/mp4"
    else -> "application/octet-stream"
}

/** Full-screen preview for a laptop file: images inline, PDFs lazily paged, Word as text, everything savable. */
@Composable
fun FilePreviewDialog(path: String, api: ApiClient, onDismiss: () -> Unit, botId: String = "") {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var error by remember { mutableStateOf("") }
    var savedTo by remember { mutableStateOf("") }

    LaunchedEffect(path, botId) {
        withContext(Dispatchers.IO) {
            runCatching { api.readBytes(path, botId) }
                .onSuccess { bytes = it }
                .onFailure { error = it.message ?: "fetch failed" }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    path.substringAfterLast('\\').ifBlank { path },
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                OutlinedButton(onClick = { onDismiss() }) { Text("Close") }
            }
            Text(path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Spacer(Modifier.height(8.dp))
            when {
                error.isNotEmpty() -> Text(error, color = MaterialTheme.colorScheme.error)
                bytes == null -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> {
                    val data = bytes!!
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            isImage(path) -> {
                                val bitmap = remember(data) {
                                    BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
                                }
                                if (bitmap != null) {
                                    Image(
                                        bitmap = bitmap,
                                        contentDescription = path,
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Text("Image could not be decoded", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            // FILE-01: the PDF renders lazily — the first page is quick, later
                            // pages render as the owner flips to them, never all up front.
                            isPdf(path) -> PdfPager(data)
                            // FILE-03: Word previews as plain text; Excel/PowerPoint say so
                            // instead of pretending.
                            officeKind(path) == OfficeKind.DOCX -> DocxTextPreview(data)
                            officeKind(path) != OfficeKind.OTHER -> OfficeNeedsLaptopCard(path, data.size)
                            else -> Column {
                                Text(
                                    "${"%.1f".format(data.size / 1_000_000f)} MB · ${path.substringAfterLast('.')}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "No phone preview for this type; download to view it.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    // F-15: the action row clears the system navigation bar (the 36 px
                    // buttons used to sit under it) and both buttons are 48 dp targets.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .padding(top = 10.dp)
                            .windowInsetsPadding(WindowInsets.navigationBars),
                    ) {
                        Button(
                            onClick = {
                                // MediaStore insert + write are disk I/O — keep them off the main thread.
                                scope.launch {
                                    val uri = withContext(Dispatchers.IO) {
                                        saveToDownloads(context, path.substringAfterLast('\\'), data, mimeFor(path))
                                    }
                                    savedTo = if (uri != null) "Saved to Downloads" else "Save failed"
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(if (savedTo.isEmpty()) "Download" else savedTo) }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val file = File(context.cacheDir, path.substringAfterLast('\\'))
                                    withContext(Dispatchers.IO) { file.writeBytes(data) }
                                    shareFile(context, file, mimeFor(path))
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Share") }
                    }
                }
            }
        }
    }
}

/**
 * Paged PDF preview rendered on-device via PdfRenderer — LAZILY (FILE-01). The renderer
 * stays open for the dialog's lifetime; only the current page (+1 ahead) is rendered, so
 * a 200-page document costs a handful of bitmaps instead of all of them. Cancellation is
 * per render batch: flipping pages fast never queues a backlog.
 */
@Composable
fun PdfPager(data: ByteArray) {
    val context = LocalContext.current
    val pages = remember { mutableStateMapOf<Int, android.graphics.Bitmap>() }
    var pageCount by remember { mutableStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }

    DisposableEffect(data) {
        onDispose { runCatching { renderer?.close() } }
    }

    LaunchedEffect(data) {
        withContext(Dispatchers.IO) {
            runCatching {
                val temp = File(context.cacheDir, "preview-${System.currentTimeMillis()}.pdf")
                temp.writeBytes(data)
                val descriptor = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
                val opened = PdfRenderer(descriptor)
                temp.delete() // unlink while open is fine — the fd keeps the bytes
                opened
            }.onSuccess { opened ->
                renderer = opened
                pageCount = opened.pageCount
                ready = true
            }.onFailure { failed = true }
        }
    }

    when {
        failed -> Text("PDF could not be rendered", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
        !ready -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> {
            val pagerState = rememberPagerState { pageCount }
            // Render on demand: the page being looked at, one ahead as prefetch. PdfRenderer
            // allows one open page at a time, so renders are sequential — and each batch is
            // cancellable between pages (the effect stops with the composable or key change).
            LaunchedEffect(pagerState.currentPage, ready) {
                val current = pagerState.currentPage
                val wanted = buildList {
                    add(current)
                    if (current + 1 < pageCount) add(current + 1)
                }.filter { !pages.containsKey(it) }
                if (wanted.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        val open = renderer ?: return@withContext
                        for (index in wanted) {
                            if (!isActive) return@withContext
                            runCatching {
                                open.openPage(index).use { page ->
                                    val bitmap = android.graphics.Bitmap.createBitmap(
                                        page.width * 2,
                                        page.height * 2,
                                        android.graphics.Bitmap.Config.ARGB_8888,
                                    )
                                    bitmap.eraseColor(android.graphics.Color.WHITE)
                                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    pages[index] = bitmap
                                }
                            }
                        }
                    }
                }
                // Memory bound: keep a small sliding window around the current page.
                pages.keys.filter { it < current - 1 || it > current + 2 }.forEach { page ->
                    pages.remove(page)?.recycle()
                }
            }
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { index ->
                val bitmap = pages[index]
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "PDF page ${index + 1}",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Page ${index + 1} of $pageCount — flip here to load it",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** FILE-03: a .docx preview shows the document's TEXT (see [docxPlainText]); scrollable. */
@Composable
fun DocxTextPreview(data: ByteArray) {
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(data) {
        withContext(Dispatchers.IO) { docxPlainText(data) }.let { text = it }
    }
    when (val extracted = text) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (extracted.isEmpty()) {
                Text("This document has no readable text.", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    extracted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Plain text of the Word file — formatting, tables and images show on the laptop.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** FILE-03: Excel/PowerPoint say plainly that the phone cannot render them — no dead end. */
@Composable
fun OfficeNeedsLaptopCard(path: String, sizeBytes: Int) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth().padding(8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "Preview not available on the phone",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Spreadsheets and slides open on the laptop — the file is already there:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(path, style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                "${"%.1f".format(sizeBytes / 1_000_000f)} MB · ${path.substringAfterLast('.')}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** MediaStore Downloads — no storage permission needed on Android 10+. */
fun saveToDownloads(context: Context, name: String, bytes: ByteArray, mime: String): Uri? {
    return runCatching {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        uri
    }.getOrNull()
}

/** Share via FileProvider so receiving apps can read the cached copy. */
fun shareFile(context: Context, file: File, mime: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share file"))
    }
}

/** File-type glyph for a laptop path (the chips' visual language since sprint 2). */
private fun fileGlyph(path: String): String = when (path.substringAfterLast('.').lowercase()) {
    "pdf" -> "📕"
    "docx", "doc" -> "📝"
    "xlsx", "csv" -> "📊"
    "pptx" -> "📽️"
    "png", "jpg", "jpeg", "gif", "webp" -> "🖼️"
    "zip" -> "🗜️"
    "mp4", "mov", "avi" -> "🎬"
    "txt", "md" -> "📄"
    else -> "📄"
}

/**
 * FILE-04: files Buddy produced render as ONE grouped card in the transcript — type glyph,
 * name, path, Open (full preview) and Share — instead of a scatter of bare chips.
 */
@Composable
fun DeliverablesCard(
    paths: List<String>,
    api: ApiClient,
    onOpen: (String) -> Unit,
    onToast: (String) -> Unit,
    botId: String = "",
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf<String?>(null) }
    // F-09: one POST /files/sizes for the whole card — a row reads "12 KB" next to its
    // name. Sizes are presentation: a failed/unknown lookup just omits the size.
    var sizes by remember(paths, botId) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(paths, botId) {
        withContext(Dispatchers.IO) {
            runCatching {
                val body = org.json.JSONObject()
                    .put("paths", org.json.JSONArray(paths.take(20)))
                if (botId.isNotBlank()) body.put("botId", botId)
                val response = org.json.JSONObject(api.request("/files/sizes", "POST", body))
                val array = response.optJSONArray("sizes") ?: return@runCatching
                val parsed = mutableMapOf<String, Long>()
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    val size = row.optLong("size", 0L)
                    if (size > 0) parsed[row.optText("path")] = size
                }
                sizes = parsed
            }
        }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .semantics {
                contentDescription = if (paths.size == 1) {
                    "File produced: ${paths.first().substringAfterLast('\\').substringAfterLast('/')}"
                } else {
                    "${paths.size} files produced"
                }
            },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                if (paths.size == 1) "File Buddy produced" else "Files Buddy produced · ${paths.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            paths.forEach { path ->
                val name = path.substringAfterLast('\\').substringAfterLast('/')
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) {
                    Text(fileGlyph(path), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // F-09: the file's size beside the name ("12 KB") when the laptop
                            // reported one.
                            com.botbuddy.mobile.data.formatFileSize(sizes[path] ?: 0L).takeIf { it.isNotEmpty() }?.let { size ->
                                Text(
                                    size,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            }
                            Text(
                                path.substringBeforeLast(name).ifBlank { path },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TextButton(onClick = { onOpen(path) }, enabled = sharing == null) { Text("Open") }
                    TextButton(
                        enabled = sharing == null,
                        onClick = {
                            // Share = fetch → cache copy → chooser (same route the preview uses).
                            sharing = path
                            scope.launch {
                                runCatching {
                                    val bytes = withContext(Dispatchers.IO) { api.readBytes(path) }
                                    val file = File(context.cacheDir, name)
                                    withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                                    shareFile(context, file, mimeFor(path))
                                }.onFailure { onToast(it.message ?: "share failed") }
                                sharing = null
                            }
                        },
                    ) { Text(if (sharing == path) "…" else "Share") }
                }
            }
        }
    }
}

/** Chip shown under assistant messages for laptop file paths the bot mentioned. */
@Composable
fun FileChip(path: String, onOpen: (String) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        onClick = { onOpen(path) },
        modifier = Modifier.padding(vertical = 2.dp),
    ) {
        Text(
            "📄 ${path.substringAfterLast('\\').substringAfterLast('/')}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
