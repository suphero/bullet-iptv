package ev.iptv.box.play

/**
 * Notices a channel that had a picture and stands still although nothing broke. The player's buffer has a limit: when it is full
 * of what cannot be shown yet, the player reads no further, and starts and waits by turns without end.
 */
class Stall {
    private var at = 0L
    private var place = 0L
    private var lost = -1L // how long it has stood still, or -1 before the first look

    fun reset() { lost = -1 }

    /**
     * Told every moment the time [t], the [place] in the stream and when data last came. True when a new connection should be tried.
     * One that plays at least a third of the time is only slow: asking again would not make it faster.
     */
    fun stands(t: Long, place: Long, heard: Long): Boolean {
        val passed = t - at; val moved = (place - this.place).coerceIn(0, maxOf(0, passed))
        this.at = t; this.place = place
        if (lost < 0) { lost = 0; return false }
        lost = (lost + passed - 3 * moved).coerceAtLeast(0)
        return lost >= LONG || (lost >= SHORT && t - heard >= QUIET)
    }

    private companion object { const val SHORT = 15_000L; const val QUIET = 5_000L; const val LONG = 60_000L }
}
