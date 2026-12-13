package com.botbuddy.mobile

import com.botbuddy.mobile.data.buildTableData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * CU-01's pure table mapper (docs/CHAT_UX_PLAN.md §3.2, D-CU-4): the AST walk happens in
 * the composable; this suite pins the plain-value half — well-formed tables, ragged rows
 * that must never drop a cell, blank cells that pass through, the malformed-table fallback
 * signal, and the single-column shape.
 */
class TableDataTest {

    @Test
    fun `well formed table maps headers and rows verbatim`() {
        val table = buildTableData(
            headerCells = listOf("Product", "Status", "Total"),
            rowCells = listOf(
                listOf("Keyboard", "shipped", "€49"),
                listOf("Mouse", "in cart", "€19"),
            ),
        )!!
        assertEquals(listOf("Product", "Status", "Total"), table.headers)
        assertEquals(
            listOf(
                listOf("Keyboard", "shipped", "€49"),
                listOf("Mouse", "in cart", "€19"),
            ),
            table.rows,
        )
        assertEquals(3, table.columnCount)
    }

    @Test
    fun `ragged rows are padded and long rows keep their extra cells`() {
        val table = buildTableData(
            headerCells = listOf("A", "B"),
            rowCells = listOf(
                listOf("short"),               // padded to the column count
                listOf("x", "y", "z"),         // one cell beyond the header count
            ),
        )!!
        assertEquals(3, table.columnCount)
        assertEquals(listOf("A", "B", ""), table.headers) // headers padded with ""
        assertEquals(listOf("short", "", ""), table.rows[0])
        assertEquals(listOf("x", "y", "z"), table.rows[1]) // nothing dropped
    }

    @Test
    fun `blank header cells and blank values pass through as empty strings`() {
        // The mapper passes "" through untouched; the "—" presentation is the renderer's call.
        val table = buildTableData(
            headerCells = listOf("Item", "", "Note"),
            rowCells = listOf(listOf("", "42", "")),
        )!!
        assertEquals(listOf("Item", "", "Note"), table.headers)
        assertEquals(listOf("", "42", ""), table.rows[0])
    }

    @Test
    fun `no usable header is the fallback signal for the library renderer`() {
        // The composable maps a missing HEADER child (bare separator row) to empty cells.
        assertNull(buildTableData(headerCells = emptyList(), rowCells = listOf(listOf("1", "2"))))
        assertNull(buildTableData(headerCells = emptyList(), rowCells = emptyList()))
    }

    @Test
    fun `single column table keeps one pair per card`() {
        val table = buildTableData(
            headerCells = listOf("Step"),
            rowCells = listOf(listOf("one"), listOf("two")),
        )!!
        assertEquals(1, table.columnCount)
        assertEquals(1, table.headers.size)
        table.rows.forEach { row -> assertEquals(1, row.size) }
    }

    @Test
    fun `many columns all survive the mapping`() {
        val headers = (1..8).map { "Col $it" }
        val row = (1..8).map { "v$it" }
        val table = buildTableData(headers, listOf(row))!!
        assertEquals(8, table.columnCount)
        assertEquals(headers, table.headers)
        assertEquals(listOf(row), table.rows)
    }
}
