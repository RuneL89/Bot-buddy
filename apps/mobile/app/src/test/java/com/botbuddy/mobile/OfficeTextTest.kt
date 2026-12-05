package com.botbuddy.mobile

import com.botbuddy.mobile.data.OfficeKind
import com.botbuddy.mobile.data.docxPlainText
import com.botbuddy.mobile.data.officeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sprint 11 (R4-02 / FILE-03): the minimal OOXML reader that lets .docx previews show
 * their text on the phone. The fixtures are REAL zips built in-process — a Word file is
 * just a zip with word/document.xml inside.
 */
class OfficeTextTest {

    /** Builds a minimal .docx (zip with one document.xml) exactly like the test needs. */
    private fun docx(documentXml: String): ByteArray {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { out ->
            out.putNextEntry(ZipEntry("word/document.xml"))
            out.write(documentXml.toByteArray(Charsets.UTF_8))
            out.closeEntry()
        }
        return zip.toByteArray()
    }

    @Test
    fun `extracts paragraphs tabs breaks and entities`() {
        // Word writes document.xml MINIFIED — one line, no pretty-printing — so the fixture
        // mirrors that exactly; whitespace between tags would otherwise read as text.
        val xml = ("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:body>" +
            "<w:p><w:r><w:t>Hello</w:t><w:t xml:space=\"preserve\"> &amp; welcome</w:t></w:r></w:p>" +
            "<w:p><w:r><w:tab/><w:t>col&#8212;break</w:t><w:br/><w:t>after break</w:t></w:r></w:p>" +
            "<w:p><w:pPr><w:rPr/></w:pPr><w:r><w:t>&lt;final&gt;</w:t></w:r></w:p>" +
            "</w:body></w:document>")
        val text = docxPlainText(docx(xml))!!
        val lines = text.split('\n')
        assertEquals(4, lines.size)
        assertEquals("Hello & welcome", lines[0])
        assertEquals("\tcol\u2014break", lines[1])
        assertEquals("after break", lines[2])
        assertEquals("<final>", lines[3])
    }

    @Test
    fun `an empty document yields an empty string`() {
        val xml = "<w:document><w:body><w:p/></w:body></w:document>"
        assertEquals("", docxPlainText(docx(xml)))
    }

    @Test
    fun `not a docx returns null, not a crash`() {
        assertNull(docxPlainText("not a zip at all".toByteArray()))
        assertNull(docxPlainText(ByteArray(0)))
        // A zip WITHOUT word/document.xml (e.g. a renamed .docx that is really something else).
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { out ->
            out.putNextEntry(ZipEntry("unrelated.txt"))
            out.write("x".toByteArray())
            out.closeEntry()
        }
        assertNull(docxPlainText(zip.toByteArray()))
    }

    @Test
    fun `office kind routing for previews`() {
        assertEquals(OfficeKind.DOCX, officeKind("C:\\docs\\Report.DOCX"))
        assertEquals(OfficeKind.XLSX, officeKind("downloads/budget.xlsx"))
        assertEquals(OfficeKind.PPTX, officeKind("office/deck.pptx"))
        assertEquals(OfficeKind.OTHER, officeKind("files/readme.pdf"))
    }
}
