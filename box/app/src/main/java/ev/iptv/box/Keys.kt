package ev.iptv.box

import ev.iptv.box.play.Phase
import ev.iptv.box.play.Status

enum class Key { OK, LEFT, RIGHT, UP, DOWN, BACK }

/**
 * What the remote's few keys mean while something plays. Left and right only move a mark; the film jumps once,
 * when the presses stop, because every jump makes the provider send the film anew.
 */
class Keys(private val hands: Hands, private val later: (Long, () -> Unit) -> (() -> Unit)) {
    interface Hands {
        fun status(): Status
        /** How many things the list being watched holds. */
        fun count(): Int
        fun toggle()
        fun seek(ms: Long)
        fun step(by: Int)
        fun stop()
        /** Shows the title and the time for a moment. */
        fun poke()
        /** Where a jump would land, or null when there is none. */
        fun aim(ms: Long?)
        fun tracks()
        fun episodes()
    }

    private var to: Long? = null
    private var of: String? = null
    private var wait: (() -> Unit)? = null

    /** [repeat] counts up while the key is held. */
    fun press(k: Key, repeat: Int) {
        val s = hands.status(); val i = s.item ?: return
        if (k == Key.LEFT || k == Key.RIGHT) {
            if (i.live || s.dur <= 0 || s.phase == Phase.ENDED) { if (repeat == 0) hands.poke(); return }
            val by = when { repeat < 6 -> 10_000L; repeat < 25 -> 30_000L; else -> 60_000L }
            val from = to.takeIf { of == i.key } ?: s.pos
            to = (from + if (k == Key.LEFT) -by else by).coerceIn(0, maxOf(0, s.dur - 5_000)); of = i.key
            hands.aim(to)
            wait?.invoke(); wait = later(600) { land() }
            return
        }
        if (repeat > 0) return
        val jumping = to != null
        when (k) {
            Key.OK -> if (jumping) land() else if (i.live) hands.poke() else hands.toggle()
            Key.BACK -> if (jumping) drop() else hands.stop()
            Key.UP -> { drop(); if (i.live) hands.step(1) else hands.tracks() }
            else -> { drop(); if (i.live) hands.step(-1) else if (hands.count() > 1) hands.episodes() else hands.poke() }
        }
    }

    private fun land() { val t = to; val same = of == hands.status().item?.key; if (t != null && same) hands.seek(t); drop() }
    private fun drop() { wait?.invoke(); wait = null; of = null; if (to != null) { to = null; hands.aim(null) } }
}
