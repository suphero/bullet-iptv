package ev.iptv.box.ui

import ev.iptv.box.Key
import ev.iptv.box.list.Slot

/**
 * The arithmetic of the guide: [n] channels below each other, time from left to right, all in Unix seconds. The arrows go from
 * programme to programme; [at] is the moment they are at, so up and down stay in one column. [left] is the first second in sight.
 * [known] gives what [tiled] made of a channel, null while it is not there yet.
 */
class Hours(val n: Int, now: Long, private val known: (Int) -> List<Slot>?) {
    var now = now; private set
    var row = 0; private set
    var at = now; private set
    var left = half(now); private set
    /** Nothing is known before the first and after the second. */
    val begin = half(now); val end = begin + AHEAD

    /** What channel [r] shows at the moment [t]; without a title when that is not known. */
    fun cell(r: Int = row, t: Long = at): Slot = known(r)?.let { all -> all.firstOrNull { t < it.to } ?: all.lastOrNull() } ?: Slot(begin, end, "", "")
    /** Whether the arrows are on what is on now. */
    val live get() = cell().let { now >= it.from && now < it.to }

    /** Time goes on while the guide is open: what is over cannot be reached any more. */
    fun tick(to: Long) { now = to; at = maxOf(at, to); move(left) }

    /** False when the key leads out of the guide. */
    fun press(k: Key): Boolean {
        if (n == 0) return false
        val c = cell()
        when (k) {
            Key.UP -> if (row == 0) return false else row--
            Key.DOWN -> if (row < n - 1) row++
            // What goes on beyond the edge is first followed there, an hour at a time.
            Key.RIGHT -> if (c.to > left + SPAN) { move(left + HOUR); at = maxOf(at, left) }
                else if (c.to < end) { at = c.to; val to = cell().to; show(at, minOf(to, at + SPAN / 2)) }
            Key.LEFT -> if (c.from < left && left > half(now)) { move(left - HOUR); at = maxOf(c.from, left, now) }
                else if (c.from <= now) return false
                else { val p = cell(t = c.from - 1); show(maxOf(p.from, p.to - SPAN / 2), p.to); at = maxOf(p.from, left, now) }
            else -> return false
        }
        return true
    }

    /** Moves the window only as far as it must. */
    private fun show(from: Long, to: Long) {
        if (to > left + SPAN) move(half(to - SPAN + HALF - 1))
        if (from < left) move(half(from))
    }
    private fun move(to: Long) { left = to.coerceAtMost(end - SPAN).coerceAtLeast(half(now)) }

    companion object {
        const val HALF = 1800L; const val HOUR = 3600L
        /** How much time is in sight, and how far ahead the guide knows anything. */
        const val SPAN = 2 * HOUR; const val AHEAD = 48 * HOUR
        private fun half(t: Long) = t - t % HALF

        /** The programmes of a channel without holes and without overlaps, so that every moment has one. */
        fun tiled(all: List<Slot>, begin: Long, end: Long): List<Slot> {
            val out = ArrayList<Slot>(all.size + 4); var t = begin
            for (s in all) {
                if (s.from >= end) break
                if (s.to <= t) continue
                if (s.from > t) out += Slot(t, s.from, "", "")
                out += if (s.from < t && out.isNotEmpty()) Slot(t, s.to, s.title, s.about) else s
                t = s.to
            }
            if (t < end) out += Slot(t, end, "", "")
            return out
        }
    }
}
