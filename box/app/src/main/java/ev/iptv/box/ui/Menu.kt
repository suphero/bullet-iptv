package ev.iptv.box.ui

import ev.iptv.box.Key

/** Columns of rows, one of them chosen. A new menu made [from] an older one stays at the same place. */
class Menu(val columns: List<Column>, from: Menu? = null) {
    class Row(val text: String, val on: Boolean = false, val act: () -> Unit)
    class Column(val name: String, val rows: List<Row>)

    private val rows: IntArray = IntArray(columns.size) { c ->
        val all = columns[c].rows
        (from?.rows?.getOrNull(c) ?: all.indexOfFirst { it.on }).coerceIn(0, maxOf(0, all.size - 1))
    }
    var column: Int = (from?.column ?: 0).let { c -> if (columns.getOrNull(c)?.rows?.isNotEmpty() == true) c else maxOf(0, columns.indexOfFirst { it.rows.isNotEmpty() }) }; private set
    val row: Int get() = rows[column]
    fun rowOf(c: Int) = rows[c]

    fun press(k: Key) {
        when (k) {
            Key.UP -> if (rows[column] > 0) rows[column]--
            Key.DOWN -> if (rows[column] < columns[column].rows.size - 1) rows[column]++
            Key.LEFT -> aside(-1)
            Key.RIGHT -> aside(1)
            Key.OK -> columns[column].rows.getOrNull(row)?.act?.invoke()
            Key.BACK -> {}
        }
    }
    private fun aside(by: Int) { var c = column + by; while (c in columns.indices && columns[c].rows.isEmpty()) c += by; if (c in columns.indices) column = c }

    companion object {
        /** The first row to show of [n], [fit] at a time, so that [row] and one beyond it are in sight; it moves only when it must. */
        fun top(was: Int, row: Int, n: Int, fit: Int): Int {
            val low = minOf(row + 1, n - 1) - fit + 1
            return was.coerceAtMost(maxOf(0, row - 1)).coerceAtLeast(low).coerceIn(0, maxOf(0, n - fit))
        }
    }
}
