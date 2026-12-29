package ev.iptv.box

/**
 * The digit keys of a remote that has them. Pressed one after another they are the number of a channel, which is chosen when
 * no other follows. [show] gets what stands on the screen, null when it goes.
 */
class Dial(private val show: (String?) -> Unit, private val choose: (Int) -> Unit, private val later: (Long, () -> Unit) -> (() -> Unit)) {
    private var typed = ""
    private var wait: (() -> Unit)? = null

    fun digit(d: Int) {
        if (typed.length < LONG) { typed += d; show(typed) }
        wait?.invoke(); wait = later(REST_MS) { land() }
    }
    /** True when the key was for the number: OK chooses at once, back takes it off the screen. Any other key does too, and then means what it always does. */
    fun press(k: Key): Boolean {
        if (typed.isEmpty()) return false
        if (k == Key.OK) land() else drop()
        return k == Key.OK || k == Key.BACK
    }
    fun drop() { wait?.invoke(); wait = null; if (typed.isNotEmpty()) { typed = ""; show(null) } }
    private fun land() { val n = typed.toIntOrNull() ?: 0; drop(); if (n > 0) choose(n) }

    private companion object { const val REST_MS = 1500L; const val LONG = 5 }
}
