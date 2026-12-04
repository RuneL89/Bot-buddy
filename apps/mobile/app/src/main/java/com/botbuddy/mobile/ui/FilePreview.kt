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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.ui.theme.Bg
import kotlinx.coroutines.Dispatchers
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

/** Full-screen preview for a laptop file: images inline, PDFs paged, everything savable. */
@Composable
fun FilePreviewDialog(path: String, api: ApiClient, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var error by remember { mutableStateOf("") }
    var savedTo by remember { mutableStateOf("") }

    LaunchedEffect(path) {
        withContext(Dispatchers.IO) {
            runCatching { api.readBytes(path) }
                .onSuccess { bytes = it }
                .onFailure { error = it.message ?: "fetch failed" }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(Bg).padding(12.dp)) {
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
                            isPdf(path) -> PdfPager(data)
                            else -> Column {
                                Text(
                                    "${"%.1f".format(data.size / 1_000_000f)} MB · ${path.substringAfterLast('.')}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "Office files are previewed on the laptop; download to view on the phone.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                        Button(onClick = {
                            // MediaStore insert + write are disk I/O — keep them off the main thread.
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) {
                                    saveToDownloads(context, path.substringAfterLast('\\'), data, mimeFor(path))
                                }
                                savedTo = if (uri != null) "Saved to Downloads" else "Save failed"
                            }
                        }) { Text(if (savedTo.isEmpty()) "Download" else savedTo) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val file = File(context.cacheDir, path.substringAfterLast('\\'))
                                withContext(Dispatchers.IO) { file.writeBytes(data) }
                                shareFile(context, file, mimeFor(path))
                            }
                        }) { Text("Share") }
                    }
                }
            }
        }
    }
}

/** Paged PDF preview rendered on-device via PdfRenderer. */
@Composable
fun PdfPager(data: ByteArray) {
    val context = LocalContext.current
    var pages by remember { mutableStateOf<List<android.graphics.Bitmap>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(data) {
        withContext(Dispatchers.IO) {
            runCatching {
                val temp = File(context.cacheDir, "preview-${System.currentTimeMillis()}.pdf")
                temp.writeBytes(data)
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    val renderer = PdfRenderer(descriptor)
                    val bitmaps = (0 until renderer.pageCount).map { index ->
                        renderer.openPage(index).use { page ->
                            val bitmap = android.graphics.Bitmap.createBitmap(
                                page.width * 2,
                                page.height * 2,
                                android.graphics.Bitmap.Config.ARGB_8888,
                            )
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmap
                        }
                    }
                    renderer.close()
                    temp.delete()
                    bitmaps
                }
            }.onSuccess { bitmaps -> pages = bitmaps }
                .onFailure { failed = true }
        }
    }
    when {
        failed -> Text("PDF could not be rendered", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
        pages.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> HorizontalPager(
            state = rememberPagerState { pages.size },
            modifier = Modifier.fillMaxSize(),
        ) { index ->
            Image(
                bitmap = pages[index].asImageBitmap(),
                contentDescription = "PDF page ${index + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth(),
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

/** Chip shown under assistant messages for laptop file paths the bot mentioned. */
@Composable
fun FileChip(path: String, onOpen: (String) -> Unit) {
    Card(
        colors = androidx.compose.material3.CardDefaults.cardColors(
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
