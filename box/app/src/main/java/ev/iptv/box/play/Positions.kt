package ev.iptv.box.play

/** Where a film was left, and when. [rev] orders the changes, so that a phone can ask for what it has not heard yet. */
data class Entry(val key: String, val pos: Long, val dur: Long, val at: Long, val rev: Long) { val watched get() = dur > 0 && pos * 100 >= dur * 95 }

interface Shelf { fun load(): List<Entry>; fun put(e: Entry) }

/** Remembers how far each film and episode was watched. */
class Positions(private val shelf: Shelf, private val clock: () -> Long) {
    private val all = HashMap<String, Entry>()
    private var newest = 0L

    init { for (e in shelf.load()) { all[e.key] = e; newest = maxOf(newest, e.rev) } }

    fun save(key: String, pos: Long, dur: Long) {
        newest = maxOf(newest + 1, clock()) // the clock may have jumped back
        put(Entry(key, pos, dur, maxOf(clock(), (all[key]?.at ?: 0) + 1), newest))
    }

    /** A place that a phone kept while it played by itself; false when a later one is known. */
    fun given(key: String, pos: Long, dur: Long, at: Long): Boolean {
        require(key.isNotEmpty() && key.length <= 1000 && pos >= 0 && dur >= 0 && at >= 0)
        val t = minOf(at, clock()) // a phone's clock may be ahead
        if (all[key].let { it != null && it.at >= t }) return false
        newest = maxOf(newest + 1, clock())
        put(Entry(key, pos, dur, t, newest))
        return true
    }
    /** Says that the entry is off the row of what was begun, the way the phones do: a place under "-" and its key, later than any other. */
    fun off(key: String) { newest = maxOf(newest + 1, clock()); put(Entry("-$key", 0, 0, maxOf(clock(), (all[key]?.at ?: 0) + 1), newest)) }
    /** How every device of the household shows episodes, kept as a place like [off]: 1 for the newest first. */
    fun order(newest: Boolean) { this.newest = maxOf(this.newest + 1, clock()); put(Entry(ORDER, if (newest) 1 else 0, 0, maxOf(clock(), (all[ORDER]?.at ?: 0) + 1), this.newest)) }
    private fun put(e: Entry) { all[e.key] = e; shelf.put(e) }

    /** Where to start: the beginning after a mere glance or when it was watched to the end. */
    fun resume(key: String): Long = all[key]?.takeIf { !it.watched && it.pos >= 60_000 }?.pos ?: 0

    /** The next [most] changes after [rev], and whether there are more. A reply with all of them would be too long for the line. */
    fun after(rev: Long, most: Int = 1000): Pair<List<Entry>, Boolean> {
        val all = since(rev)
        if (all.size <= most) return all to false
        val end = all[most - 1].rev
        return all.takeWhile { it.rev <= end } to (all.last().rev > end)
    }
    fun since(rev: Long): List<Entry> = all.values.filter { it.rev > rev }.sortedBy { it.rev }

    private companion object { const val ORDER = "-order" }
}
