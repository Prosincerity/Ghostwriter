package com.prosincerity.ghostwriter.dictionary.data

/** Match the SQLite reader by counting the row that stops the scan. */
internal inline fun <T> List<T>.readFixtureRowsWhile(onRow: (T) -> Boolean): Int {
    for ((index, row) in withIndex()) {
        if (!onRow(row)) return index + 1
    }
    return size
}
