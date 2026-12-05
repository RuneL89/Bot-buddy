package com.botbuddy.mobile.data

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** What kind of office file a path names (R4-02 / FILE-03 preview routing). */
enum class OfficeKind { DOCX, XLSX, PPTX, OTHER }

fun officeKind(path: String): OfficeKind = when (path.substringAfterLast('.').lowercase()) {
    "docx" -> OfficeKind.DOCX
    "xlsx" -> OfficeKind.XLSX
    "pptx" -> OfficeKind.PPTX
    else -> OfficeKind.OTHER
}

/**
 * Minimal OOXML text reader for Word previews on the phone (R4-02 / FILE-03): opens the
 * .docx zip, reads word/document.xml and extracts the PARAGRAPHS' text — nothing else.
 * Pure JVM (no Android types) so the unit tests build a real .docx in-process and pin the
 * extraction exactly. Deliberately not a Word renderer: the phone shows the words; the
 * laptop shows the formatting.
 *
 * Returns null when the bytes are not a zip / have no word/document.xml (the UI then says
 * the file needs the laptop), and may return "" for a legitimately empty document.
 */
fun docxPlainText(bytes: ByteArray): String? {
    val xml = zipEntry(bytes, "word/document.xml") ?: return null
    val out = StringBuilder()
    var i = 0
    while (i < xml.length) {
        val lt = xml.indexOf('<', i)
        if (lt < 0) {
            out.append(xmlUnescape(xml.substring(i)))
            break
        }
        if (lt > i) out.append(xmlUnescape(xml.substring(i, lt)))
        val gt = xml.indexOf('>', lt)
        if (gt < 0) break
        val tag = xml.substring(lt, gt + 1)
        when {
            // Word's run-level whitespace: tabs are real tabs, breaks are new lines.
            tag.startsWith("<w:tab") -> out.append('\t')
            tag.startsWith("<w:br") || tag.startsWith("<w:cr") -> out.append('\n')
            // A paragraph's END closes a line. The exact match matters: `</w:pPr>` (paragraph
            // properties) shares the prefix and must NOT produce a line break.
            tag.startsWith("</w:p>") || tag.startsWith("</w:p ") || tag == "<w:p/>" -> out.append('\n')
        }
        i = gt + 1
    }
    return out.toString().trimEnd('\n')
}

/** Reads one entry from an in-memory zip; null when the archive or the entry is missing. */
private fun zipEntry(bytes: ByteArray, name: String): String? {
    if (bytes.isEmpty()) return null
    return runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == name) {
                    return@use zip.readBytes().toString(Charsets.UTF_8)
                }
                entry = zip.nextEntry
            }
            null
        }
    }.getOrNull()
}

/** The five XML entities a Word document actually uses, plus numeric character refs. */
private fun xmlUnescape(text: String): String {
    if (!text.contains('&')) return text
    return text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { match -> match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value }
        .replace("&amp;", "&") // LAST: the escape that introduces the others
}
