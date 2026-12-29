package io.github.legendaryredfox.foxhg.core.data.csv

import io.github.legendaryredfox.foxhg.core.FoxErrorCode
import io.github.legendaryredfox.foxhg.core.FoxResult
import io.github.legendaryredfox.foxhg.core.foxErr

/** Minimal RFC 4180 CSV: comma separated, double-quote quoting with `""` escapes, quoted fields may hold newlines. */
object Csv {
    fun format(rows: List<List<String>>): String =
        rows.joinToString("") { row -> row.joinToString(",") { quote(it) } + "\r\n" }

    private fun quote(field: String): String =
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + field.replace("\"", "\"\"") + "\"" else field

    fun parse(text: String): FoxResult<List<List<String>>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var fieldStarted = false
        var i = 0
        val s = text.removePrefix("﻿")
        fun endField() { row.add(field.toString()); field.setLength(0); fieldStarted = false }
        fun endRow() {
            endField()
            if (!(row.size == 1 && row[0].isEmpty())) rows.add(row) // blank lines are skipped
            row = ArrayList()
        }
        while (i < s.length) {
            val c = s[i]
            when {
                quoted -> when {
                    c == '"' && s.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                    c == '"' -> quoted = false
                    else -> field.append(c)
                }
                c == '"' && !fieldStarted -> { quoted = true; fieldStarted = true }
                c == ',' -> endField()
                c == '\r' -> { if (s.getOrNull(i + 1) == '\n') i++; endRow() }
                c == '\n' -> endRow()
                else -> { field.append(c); fieldStarted = true }
            }
            i++
        }
        if (quoted) return foxErr(FoxErrorCode.CSV_OPEN_QUOTE)
        if (fieldStarted || field.isNotEmpty() || row.isNotEmpty()) endRow()
        return FoxResult.Ok(rows)
    }
}

/** One integer column of a record type: its CSV header, accepted range, and how to read and write it. */
class CsvColumn<T>(val name: String, val range: IntRange, val get: (T) -> Int, val set: (T, Int) -> T)

/**
 * CSV import/export of a table of records. Layout: `id`, `name` (for reading only, ignored on import), then one column
 * per [columns] entry. Import matches rows by `id`; records without a row, and columns missing from the header, stay as
 * they are. Any bad id, unknown column, non-integer or out-of-range value rejects the whole file.
 */
class RecordCsv<T>(private val columns: List<CsvColumn<T>>) {
    fun export(records: List<T>, nameOf: (Int) -> String): String =
        Csv.format(
            listOf(listOf("id", "name") + columns.map { it.name }) +
                records.mapIndexed { i, r -> listOf(i.toString(), nameOf(i)) + columns.map { it.get(r).toString() } },
        )

    /**
     * Read-only dump of several lists in one table, for the lists of a whole ROM (the objects of every map). Layout:
     * `group`, `group_name`, `index` (the position in its own list), then one column per [columns] entry.
     */
    fun exportAll(groups: List<List<T>>, groupName: (Int) -> String): String =
        Csv.format(
            listOf(listOf("group", "group_name", "index") + columns.map { it.name }) +
                groups.flatMapIndexed { g, records ->
                    records.mapIndexed { i, r -> listOf(g.toString(), groupName(g), i.toString()) + columns.map { it.get(r).toString() } }
                },
        )

    fun import(text: String, records: List<T>): FoxResult<List<T>> {
        val rows = when (val parsed = Csv.parse(text)) {
            is FoxResult.Ok -> parsed.value
            is FoxResult.Err -> return parsed
        }
        val header = rows.firstOrNull() ?: return foxErr(FoxErrorCode.CSV_EMPTY)
        val idCol = header.indexOf("id")
        if (idCol < 0) return foxErr(FoxErrorCode.CSV_NO_COLUMN, "id")
        val byName = columns.associateBy { it.name }
        val bound = ArrayList<Pair<Int, CsvColumn<T>>>()
        for ((c, h) in header.withIndex()) {
            if (c == idCol || h == "name") continue
            bound += c to (byName[h] ?: return foxErr(FoxErrorCode.CSV_UNKNOWN_COLUMN, h))
        }
        val out = records.toMutableList()
        for ((n, row) in rows.drop(1).withIndex()) {
            val line = n + 2
            if (row.size != header.size) return foxErr(FoxErrorCode.CSV_FIELD_COUNT, line, row.size, header.size)
            val id = row[idCol].trim().toIntOrNull() ?: return foxErr(FoxErrorCode.CSV_BAD_VALUE, line, "id", row[idCol])
            if (id !in out.indices) return foxErr(FoxErrorCode.CSV_OUTSIDE, line, "id", id, 0, out.lastIndex)
            var record = out[id]
            for ((c, col) in bound) {
                val cell = row[c].trim()
                val v = cell.toIntOrNull() ?: return foxErr(FoxErrorCode.CSV_CELL_NOT_NUMBER, line, col.name, cell)
                if (v !in col.range) return foxErr(FoxErrorCode.CSV_CELL_OUTSIDE, line, col.name, v, col.range.first, col.range.last)
                record = col.set(record, v)
            }
            out[id] = record
        }
        return FoxResult.Ok(out)
    }
}
