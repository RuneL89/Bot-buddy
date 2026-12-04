package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownDivider
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import com.mikepenz.markdown.model.PlaceholderConfig
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

/** Blocks longer than this many rendered lines start collapsed (desktop parity: 12). */
private const val CODE_COLLAPSE_LINES = 12

/** Minimum rendered width of one table cell — narrower tables stay inside the bubble. */
private val TABLE_MIN_CELL_WIDTH = 96.dp

/**
 * GFM markdown for chat bubbles — bold, lists, tables, code — matching the desktop's
 * rendering (MemoMarkdown). The library API lives here so it stays a one-file concern.
 * Colours come from theme roles (VIS-04): cyan accents are `secondary`, code backgrounds
 * `surfaceVariant`.
 *
 * Sprint 4 (R1-02): the library's default block renderers are swapped for the ones below —
 * code fences gain a language label + copy + collapse (CHAT-07), tables scroll sideways
 * instead of crushing (CHAT-08), and markdown images render via Coil instead of alt text
 * (CHAT-09). The caller-provided [onToast] carries the "Copied" confirmation.
 */
@Composable
fun MarkdownText(content: String, modifier: Modifier = Modifier, onToast: (String) -> Unit = {}) {
    val body = MaterialTheme.typography.bodyLarge // plan §5.2: chat body 16/24 (VIS-06)
    // One component set per onToast identity: rebuilding it per recomposition is cheap but
    // pointless, and MarkdownText must stay skippable so the parser only re-runs when the
    // content actually changes (CHAT-06 — the library parses on every recomposition).
    val components = remember(onToast) {
        markdownComponents(
            codeFence = { model ->
                MarkdownCodeFence(model.content, model.node) { code, language ->
                    CodeBlockShell(code = code, language = language.orEmpty(), onToast = onToast)
                }
            },
            codeBlock = { model ->
                // Indented code blocks (no fence, no language): same shell, generic label.
                MarkdownCodeBlock(model.content, model.node) { code, _ ->
                    CodeBlockShell(code = code, language = "", onToast = onToast)
                }
            },
            table = { model -> BuddyMarkdownTable(model) },
            image = { model -> BuddyMarkdownImage(model) },
        )
    }
    Markdown(
        content,
        colors = markdownColor(
            text = MaterialTheme.colorScheme.onSurface,
            codeText = MaterialTheme.colorScheme.secondary,
            inlineCodeText = MaterialTheme.colorScheme.secondary,
            linkText = MaterialTheme.colorScheme.secondary,
            codeBackground = MaterialTheme.colorScheme.surfaceVariant,
            inlineCodeBackground = MaterialTheme.colorScheme.surfaceVariant,
            dividerColor = MaterialTheme.colorScheme.outlineVariant,
            tableText = MaterialTheme.colorScheme.onSurface,
            tableBackground = MaterialTheme.colorScheme.surfaceVariant,
        ),
        typography = markdownTypography(
            h1 = MaterialTheme.typography.titleLarge,
            h2 = MaterialTheme.typography.titleMedium,
            h3 = MaterialTheme.typography.titleSmall,
            h4 = MaterialTheme.typography.titleSmall,
            h5 = body,
            h6 = body,
            text = body,
            code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            inlineCode = body.copy(fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.secondary),
            quote = body.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            paragraph = body,
            ordered = body,
            bullet = body,
            list = body,
        ),
        components = components,
        imageTransformer = CoilImageTransformer,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * The library renders markdown images through [ImageTransformer] in paragraph context —
 * and its default is a NO-OP, which is exactly why CHAT-09 showed nothing: the
 * components.image slot above only covers block-level dispatch. This transformer loads
 * http(s) images via Coil's painter (error state painted loud red so a broken image is
 * never mistaken for a missing one); data URIs and laptop paths keep the library's no-op.
 */
// internal: ChatScreen hosts the full-screen dialog at a stable composition point and
// observes the transformer's `fullscreen` state (ISSUE-4).
internal object CoilImageTransformer : ImageTransformer {
    private val fallback = NoOpImageTransformerImpl()

    // The tap target only records WHICH image was opened; the full-screen dialog itself
    // renders once at a stable composition point (ChatScreen root). Hosting the dialog in
    // transform() made it flicker shut: the library calls transform from unstable positions,
    // so remembered state died on poll/refetch recompositions (sprint-4 ISSUE-4).
    val fullscreen = mutableStateOf<String?>(null)

    @Composable
    override fun transform(link: String): ImageData {
        if (!link.startsWith("http://") && !link.startsWith("https://")) {
            // No painter for data URIs or laptop paths: an invisible placeholder keeps the
            // interface's non-null contract while rendering nothing (the NoOp behaviour).
            return ImageData(
                painter = ColorPainter(Color.Transparent),
                modifier = Modifier,
                contentDescription = null,
                alignment = Alignment.Center,
                contentScale = ContentScale.Fit,
                alpha = 0f,
            )
        }
        val painter = rememberAsyncImagePainter(
            model = link,
            onState = { state ->
                if (state is AsyncImagePainter.State.Error) {
                    android.util.Log.e("BuddyImage", "load failed for $link: ${state.result.throwable.message}")
                }
            },
        )
        val state = painter.state
        val modifier = (if (state is AsyncImagePainter.State.Error) {
            Modifier.background(androidx.compose.ui.graphics.Color(0xFFFF5F6D))
        } else {
            Modifier
        })
            .heightIn(min = 40.dp)
            .clickable { fullscreen.value = link }
        return ImageData(
            painter = painter,
            modifier = modifier,
            contentDescription = "image",
            alignment = Alignment.Center,
            contentScale = ContentScale.Fit,
            alpha = 1f,
        )
    }

    @Composable
    override fun intrinsicSize(painter: Painter): Size = fallback.intrinsicSize(painter)

    override fun placeholderConfig(density: Density, intrinsicSize: Size, painterSize: Size): PlaceholderConfig =
        fallback.placeholderConfig(density, intrinsicSize, painterSize)
}

/**
 * Code block shell (CHAT-07, mirrors desktop `Markdown.tsx` CodeShell): header row with the
 * fence language and a copy button, sideways scrolling code, and blocks over
 * [CODE_COLLAPSE_LINES] lines start collapsed. Collapse state is remembered by content hash,
 * so it survives recompositions of the same block but resets if the block's text changes.
 */
@Composable
private fun CodeBlockShell(code: String, language: String, onToast: (String) -> Unit) {
    val clipboard = LocalClipboardManager.current
    val collapsible = remember(code) { code.split('\n').size > CODE_COLLAPSE_LINES }
    var collapsed by remember(code.hashCode()) { mutableStateOf(collapsible) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                language.ifBlank { "code" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.weight(1f))
            if (collapsible) {
                Text(
                    if (collapsed) "Show more ▾" else "Show less ▴",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .clickable { collapsed = !collapsed }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .semantics {
                            contentDescription = if (collapsed) "Expand code block" else "Collapse code block"
                        },
                )
            }
            Text(
                "⧉ Copy",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .clickable {
                        clipboard.setText(AnnotatedString(code.trimEnd('\n')))
                        onToast("Copied")
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .semantics { contentDescription = "Copy code" },
            )
        }
        Text(
            code.trimEnd('\n'),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            // Collapsed shows the first [CODE_COLLAPSE_LINES] lines; the block scrolls
            // sideways so long lines never wrap into mush (CHAT-07).
            maxLines = if (collapsed) CODE_COLLAPSE_LINES else Int.MAX_VALUE,
            overflow = TextOverflow.Clip,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/**
 * Tables (CHAT-08): the whole table scrolls sideways as one unit instead of crushing cells;
 * cells keep a [TABLE_MIN_CELL_WIDTH] floor and wrap their text, the header row is bold on
 * a emphasised background. Cell content renders as plain text — replies carry simple cells,
 * and inline markup inside a cell is rare enough to accept literally on the phone.
 */
@Composable
private fun BuddyMarkdownTable(model: MarkdownComponentModel) {
    val header = model.node.children.firstOrNull { it.type == GFMElementTypes.HEADER }
    val rows = model.node.children.filter { it.type == GFMElementTypes.ROW }
    if (header == null) {
        // Not the table shape we parse (e.g. a bare separator row) — let the library decide.
        MarkdownTable(model.content, model.node, style = model.typography.text)
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState()),
    ) {
        Row(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
            header.children
                .filter { it.type == GFMTokenTypes.CELL }
                .forEach { cell -> TableCell(cell, model, emphasised = true) }
        }
        MarkdownDivider()
        for (row in rows) {
            Row(modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
                row.children
                    .filter { it.type == GFMTokenTypes.CELL }
                    .forEach { cell -> TableCell(cell, model, emphasised = false) }
            }
        }
    }
}

@Composable
private fun TableCell(cell: ASTNode, model: MarkdownComponentModel, emphasised: Boolean) {
    Text(
        cell.getUnescapedTextInNode(model.content).trim(),
        style = if (emphasised) {
            MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
        } else {
            MaterialTheme.typography.bodyMedium
        },
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .widthIn(min = TABLE_MIN_CELL_WIDTH)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/**
 * Markdown images (CHAT-09): http(s) URLs render through Coil inside a clipped container
 * (max 200 dp tall) and open full-screen on tap; data URIs and laptop paths are skipped —
 * there is no painter for them and the alt text branch below keeps the words visible.
 */
@Composable
private fun BuddyMarkdownImage(model: MarkdownComponentModel) {
    // LINK_DESTINATION/LINK_TEXT are direct children of an inline image node (same lookup the
    // library's linkDefinition component uses; its recursive variant is internal in 0.31.0).
    val url = model.node
        .findChildOfType(MarkdownElementTypes.LINK_DESTINATION)
        ?.getUnescapedTextInNode(model.content)
        ?.trim()
        .orEmpty()
    if (!url.startsWith("http://") && !url.startsWith("https://")) return
    val alt = model.node
        .findChildOfType(MarkdownElementTypes.LINK_TEXT)
        ?.getUnescapedTextInNode(model.content)
        ?.trim()
        .orEmpty()
    var fullScreen by remember(url) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // Failures must be loud: a silent Coil error shows as an empty dark box (the sprint-4
    // verification bug) — log it and paint a red box so a broken image is never mistaken
    // for a missing one.
    val request = remember(url) {
        coil.request.ImageRequest.Builder(context)
            .data(url)
            .listener(
                onStart = { android.util.Log.d("BuddyImage", "start: $url") },
                onSuccess = { _, _ -> android.util.Log.d("BuddyImage", "success: $url") },
                onError = { _, result ->
                    android.util.Log.e("BuddyImage", "load failed for $url: ${result.throwable.message}")
                },
            )
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = alt.ifBlank { "image" },
        contentScale = ContentScale.Fit,
        error = androidx.compose.ui.graphics.painter.ColorPainter(
            androidx.compose.ui.graphics.Color(0xFFFF5F6D),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp, max = 200.dp)
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { fullScreen = true },
    )
    if (fullScreen) {
        // Plain full-screen view (no pinch zoom); any tap dismisses it.
        Dialog(
            onDismissRequest = { fullScreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            AsyncImage(
                model = request,
                contentDescription = alt.ifBlank { "image" },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { fullScreen = false },
            )
        }
    }
}
