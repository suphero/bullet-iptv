package ev.iptv.box.play

/** How a broken stream is taken up again. */
object Retry {
    private val waits = longArrayOf(1000, 2000, 4000, 8000, 15000)
    fun delay(attempt: Int): Long? = waits.getOrNull(attempt)
    fun helps(why: Why) = why == Why.NO_NETWORK || why == Why.UNAVAILABLE

    /** How long to wait before try number [attempt], or null to give up. [seen]: the stream had a picture; [waited]: how long a person has waited for one. */
    fun next(attempt: Int, seen: Boolean, why: Why, waited: Long = 0): Long? =
        // The provider may still count the connection that this box or the phone closed a moment ago.
        if (why == Why.REFUSED) (if (attempt < 2) delay(attempt) else null)
        else if (!helps(why) || (!seen && (attempt > 0 || waited > 10_000))) null else delay(attempt)

    /** The stream ended although there should be more. */
    fun cutShort(pos: Long, dur: Long, live: Boolean) = live || (dur > 0 && pos < dur - 15_000)

    /** A radio station: it plays although there will never be a first picture. */
    fun soundAlone(ready: Boolean, audio: Boolean, video: Boolean) = ready && audio && !video

    /** Whether to stop waiting for the first picture; [quiet] is the time since the last data came. */
    fun tooLong(waited: Long, quiet: Long) = waited > 45_000 || (waited > 15_000 && quiet > 5_000)
}

/** The tries for one title: one ladder for the player and for its loading thread, and an end to them over time. */
class Tries(private val clock: () -> Long) {
    private val made = ArrayDeque<Long>()
    var attempt = 0; private set
    private var due = 0L // when the last try began or will begin
    private var since = clock() // steady from then on
    private var end = -1L

    /** How long to wait before the next try, or null to give up. */
    @Synchronized fun next(seen: Boolean, why: Why, waited: Long = 0): Long? {
        val t = clock()
        while (made.isNotEmpty() && t - made.first() >= SPAN) made.removeFirst()
        val counts = why != Why.NO_NETWORK // without a network no try reaches the provider
        if (counts && made.size >= MOST) return null
        val wait = Retry.next(attempt, seen, why, waited) ?: return null
        attempt++; due = t + wait; since = due
        if (counts) made.addLast(due)
        return wait
    }

    /** What to say after giving up: a stream that is cut again and again is most likely watched on another device. */
    @Synchronized fun reason(why: Why) = if (why == Why.UNAVAILABLE && made.size >= MOST) Why.REFUSED else why

    /** Told every moment whether it plays and when data last came: after a while the waits begin anew. A film that plays from its buffer proves nothing. */
    @Synchronized fun plays(on: Boolean, heard: Long) { if (!on || heard < due) since = clock() else if (clock() - since > STEADY) attempt = 0 }

    /** The stream ended too early, at [pos]. True when it did so there before: there is no more of it than that. */
    fun over(pos: Long): Boolean { val same = end >= 0 && kotlin.math.abs(pos - end) < 2_000; end = pos; return same }

    private companion object { const val MOST = 10; const val SPAN = 600_000L; const val STEADY = 10_000L }
}
