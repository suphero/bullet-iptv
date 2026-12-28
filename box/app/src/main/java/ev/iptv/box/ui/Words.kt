package ev.iptv.box.ui

import ev.iptv.box.Said
import ev.iptv.box.play.Phase
import ev.iptv.box.play.Status
import ev.iptv.box.play.Why

/** What the TV says about the stream. */
object Words {
    fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** Null while all is well. */
    fun trouble(s: Status): String? = when (s.phase) {
        Phase.OPENING -> Said.say("tv.opening")
        Phase.WAITING -> if (s.why == null) Said.say("tv.waiting") else Said.say("tv.lost")
        Phase.FAILED -> when (s.why) {
            Why.NO_NETWORK -> Said.say("tv.no_network")
            Why.REFUSED -> Said.say("tv.refused")
            Why.NOT_FOUND -> Said.say("tv.not_found")
            Why.UNSUPPORTED -> Said.say("tv.unsupported")
            Why.UNAVAILABLE, null -> Said.say("tv.unavailable")
        }
        else -> null
    }
}
