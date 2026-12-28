package ev.iptv.box.ui

import ev.iptv.box.Key

/** [n] things, [wide] on a line. [press] is false when the key leads out of it: up from the first line, left from the first place. */
class Grid(val n: Int, val wide: Int, at: Int = 0) {
    var at = at.coerceIn(0, maxOf(0, n - 1)); private set
    val lines get() = (n + wide - 1) / wide

    fun press(k: Key): Boolean {
        if (n == 0) return false
        when (k) {
            Key.LEFT -> if (at % wide == 0) return false else at--
            Key.RIGHT -> if (at % wide < wide - 1 && at < n - 1) at++
            Key.UP -> if (at < wide) return false else at -= wide
            Key.DOWN -> if (at / wide < lines - 1) at = minOf(at + wide, n - 1)
            else -> return false
        }
        return true
    }
}

/** Rows of [sizes] things that each remember their place. Rows made [from] older ones take over the places of those with the same name. */
class Rows(val sizes: List<Int>, private val names: List<String> = emptyList(), from: Rows? = null) {
    private val places: IntArray = IntArray(sizes.size) { r -> old(from, r).coerceIn(0, maxOf(0, sizes[r] - 1)) }
    var row: Int = maxOf(0, from?.names?.getOrNull(from.row)?.let(names::indexOf) ?: 0); private set
    val at: Int get() = places.getOrElse(row) { 0 }
    fun placeIn(r: Int) = places[r]
    private fun old(from: Rows?, r: Int): Int = names.getOrNull(r)?.let { from?.names?.indexOf(it) }?.takeIf { it >= 0 }?.let { from?.places?.get(it) } ?: 0

    fun press(k: Key): Boolean {
        if (sizes.isEmpty()) return false
        when (k) {
            Key.LEFT -> if (places[row] > 0) places[row]--
            Key.RIGHT -> if (places[row] < sizes[row] - 1) places[row]++
            Key.UP -> if (row == 0) return false else row--
            Key.DOWN -> if (row < sizes.size - 1) row++
            else -> return false
        }
        return true
    }
}

/** How far a page of height [all] is scrolled in a window of height [seen], so that what is from [top] to [bottom] has as much above it as below. */
fun scroll(top: Float, bottom: Float, all: Float, seen: Float) = ((top + bottom - seen) / 2).coerceIn(0f, maxOf(0f, all - seen))
