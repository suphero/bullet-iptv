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
