package com.botbuddy.mobile.data

/**
 * A GFM table reduced to its plain text (CU-01, docs/CHAT_UX_PLAN.md §3.2): the headers
 * and every data row's cells, unescaped and trimmed. Free of Android and markdown-library
 * imports so the JVM tests pin the mapping exactly (D-CU-4); the renderer decides how a
 * blank cell presents itself ("—").
 */
data class TableData(
    val headers: List<String>,
    val rows: List<List<String>>,
) {
    /** Headers padded to this count; a cell beyond it renders with an empty label. */
    val columnCount: Int = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
}

/**
 * The pure half of the card-stack table (CHAT_UX_PLAN.md §3.2): the composable walks the
 * AST (HEADER/ROW children, CELL tokens via `getUnescapedTextInNode`) exactly as before and
 * hands the extracted strings here. A table without the expected shape (no HEADER child —
 * e.g. a bare separator row, so no header cells at all) maps to null, which sends the
 * renderer back to the library's own table branch unchanged (D-CU-3).
 *
 * Ragged input never drops a cell (D-CU-4): columns = max(headers, widest row); headers are
 * padded with "" and short rows padded with "", so a row longer than the header keeps its
 * extra cells (they render with an empty label).
 */
fun buildTableData(headerCells: List<String>, rowCells: List<List<String>>): TableData? {
    if (headerCells.isEmpty()) return null
    val columns = maxOf(headerCells.size, rowCells.maxOfOrNull { it.size } ?: 0)
    val headers = List(columns) { index -> headerCells.getOrElse(index) { "" } }
    val rows = rowCells.map { row -> List(columns) { index -> row.getOrElse(index) { "" } } }
    return TableData(headers = headers, rows = rows)
}
