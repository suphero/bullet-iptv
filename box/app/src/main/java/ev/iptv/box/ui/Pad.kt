package ev.iptv.box.ui

import ev.iptv.box.Key

/** Keys on the screen for a PIN: 1 to 9 in three lines, below them the one that takes a digit back, and 0. It begins on the 5, which is near to all. */
class Pad {
    private val grid = Grid(KEYS.length, 3, 4)
    val at get() = grid.at
    var typed = ""; private set
    val full get() = typed.length == LONG

    /** False when the key leads out. */
    fun press(k: Key): Boolean {
        if (k == Key.BACK) return false
        if (k != Key.OK) grid.press(k) else if (at == BACK) typed = typed.dropLast(1) else digit(KEYS[at] - '0')
        return true
    }
    /** From a remote that has digits. */
    fun digit(d: Int) { if (!full) typed += d }
    fun clear() { typed = "" }

    companion object { const val LONG = 4; const val KEYS = "123456789<0"; const val BACK = 9 }
}
