package ev.iptv.box.ui

import ev.iptv.box.Key
import ev.iptv.box.list.Slot

/**
 * The arithmetic of the guide: [n] channels below each other, time from left to right, all in Unix seconds. The arrows go from
 * programme to programme; [at] is the moment they are at, so up and down stay in one column. [left] is the first second in sight.
 * [known] gives what [tiled] made of a channel, null while it is not there yet; [days] how long what is over can be played again
 * there. Only in such a channel one can go left of now, a day at most.
 */
class Hours(val n: Int, now: Long, private val days: (Int) -> Int = { 0 }, private val known: (Int) -> List<Slot>?) {
    var now = now; private set
    var row = 0; private set
    var at = now; private set
    var left = half(now); private set
    /** Where the guide was opened, and the end of what it knows. */
    val begin = half(now); val end = begin + AHEAD

    /** What channel [r] shows at the moment [t]; without a title when that is not known. */
    fun cell(r: Int = row, t: Long = at): Slot = known(r)?.let { all -> all.firstOrNull { t < it.to } ?: all.lastOrNull() } ?: Slot(if (t < begin) begin - DAY else begin, end, "", "")
    /** Whether the arrows are on what is on now. */
    val live get() = on(cell()) && (at >= now || known(row) != null)
    private fun on(s: Slot) = now >= s.from && now < s.to
    /** Whether a programme of channel [r] is over and can be played again. */
    fun again(r: Int, s: Slot) = s.title.isNotEmpty() && s.to <= now && days(r).let { it > 0 && s.from >= now - it * DAY }
    /** The first moment that can be reached in the channel. One that is not there yet leaves the arrows where they are. */
    private fun first(): Long { val a = known(row) ?: return if (at < now) now - DAY else now; return if (days(row) == 0) now else minOf(now, maxOf(a[0].from, now - DAY)) }
    /** What a channel shows arrived. */
    fun settle() { at = maxOf(at, first()); move(left) }

    /** Time goes on while the guide is open: what is over can be reached only where it can be played again. */
    fun tick(to: Long) { val was = now; now = to; if (at >= was) at = maxOf(at, to); settle() }

    /** False when the key leads out of the guide. */
    fun press(k: Key): Boolean {
        if (n == 0) return false
        val c = cell()
        when (k) {
            Key.UP -> if (row == 0) return false else { row--; settle() }
            Key.DOWN -> if (row < n - 1) { row++; settle() }
            // What goes on beyond the edge is first followed there, an hour at a time.
            Key.RIGHT -> if (c.to > left + SPAN) { move(left + HOUR); stand(maxOf(at, left)) }
                else if (c.to < end) { at = c.to; val to = cell().to; show(at, minOf(to, at + SPAN / 2)); stand(at) }
            Key.LEFT -> if (c.from < left && left > half(first())) { move(left - HOUR); stand(maxOf(c.from, left, first())) }
                else if (c.from <= first()) return false
                else { val p = cell(t = c.from - 1); show(maxOf(p.from, p.to - SPAN / 2), p.to); stand(maxOf(p.from, left, first())) }
            else -> return false
        }
        return true
    }

    /** On what is on now the arrows are at now, so that up and down find what is on elsewhere. */
    private fun stand(t: Long) { at = t; if (t < now && now < left + SPAN && on(cell())) at = now }
    /** Moves the window only as far as it must. */
    private fun show(from: Long, to: Long) {
        if (to > left + SPAN) move(half(to - SPAN + HALF - 1))
        if (from < left) move(half(from))
    }
    private fun move(to: Long) { left = to.coerceAtMost(end - SPAN).coerceAtLeast(half(first())) }

    companion object {
        const val HALF = 1800L; const val HOUR = 3600L; const val DAY = 86_400L
        /** How much time is in sight, and how far ahead the guide knows anything. */
        const val SPAN = 2 * HOUR; const val AHEAD = 48 * HOUR
        private fun half(t: Long) = t - t % HALF

        /** The programmes of a channel without holes and without overlaps, so that every moment has one. With [days] those of the
         *  day before [begin] too, from the first that is known. */
        fun tiled(all: List<Slot>, begin: Long, end: Long, days: Int): List<Slot> {
            if (days == 0) return tiled(all, begin, end)
            val out = tiled(all, begin - DAY, end); val f = out[0]
            return if (f.title.isNotEmpty()) out else if (f.to <= begin) out.drop(1) else listOf(Slot(begin, f.to, "", "")) + out.drop(1)
        }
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
