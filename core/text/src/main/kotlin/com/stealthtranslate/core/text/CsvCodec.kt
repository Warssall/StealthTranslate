package com.stealthtranslate.core.text

/**
 * RFC 4180 CSV codec: parsing to a grid of cells and writing back with
 * minimal disturbance (quoting only where required).
 */
object CsvCodec {

    data class Table(val rows: List<List<String>>, val delimiter: Char = ',')

    fun parse(content: String, delimiter: Char = ','): Table {
        val text = content.replace("\r\n", "\n").replace('\r', '\n')
        val rows = ArrayList<List<String>>()
        val row = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes && c == '"' -> {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                }
                !inQuotes && c == '"' && cell.isEmpty() -> inQuotes = true
                !inQuotes && c == delimiter -> {
                    row.add(cell.toString())
                    cell.clear()
                }
                !inQuotes && c == '\n' -> {
                    row.add(cell.toString())
                    cell.clear()
                    rows.add(row.toList())
                    row.clear()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row.toList())
        }
        return Table(rows, delimiter)
    }

    fun write(table: Table): String = buildString {
        for ((rowIndex, row) in table.rows.withIndex()) {
            for ((colIndex, cell) in row.withIndex()) {
                append(escape(cell, table.delimiter))
                if (colIndex != row.lastIndex) append(table.delimiter)
            }
            if (rowIndex != table.rows.lastIndex) append('\n')
        }
    }

    private fun escape(cell: String, delimiter: Char): String {
        val needsQuotes = cell.contains(delimiter) || cell.contains('"') ||
            cell.contains('\n') || cell.contains('\r')
        return if (needsQuotes) '"' + cell.replace("\"", "\"\"") + '"' else cell
    }

    /** Cells that contain non-empty translatable content. */
    fun translatableCells(table: Table): List<Pair<Int, Int>> = buildList {
        for ((r, row) in table.rows.withIndex()) {
            for ((c, cell) in row.withIndex()) {
                if (cell.isNotBlank()) add(r to c)
            }
        }
    }

    fun withCell(table: Table, row: Int, col: Int, value: String): Table {
        val rows = table.rows.mapIndexed { r, oldRow ->
            if (r != row) oldRow else oldRow.mapIndexed { c, old -> if (c == col) value else old }
        }
        return table.copy(rows = rows)
    }
}
