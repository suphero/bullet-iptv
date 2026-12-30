package ev.iptv.box.ui

import ev.iptv.box.Said
import ev.iptv.box.play.Phase
import ev.iptv.box.play.Status
import ev.iptv.box.play.Tongue
import ev.iptv.box.play.Track
import ev.iptv.box.play.Why

/** What the TV says about the stream. */
object Words {
    private val hours = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT)
    /** A moment in Unix seconds as the clock on the wall says it. Screen thread only. */
    fun hour(s: Long): String { hours.timeZone = java.util.TimeZone.getDefault(); return hours.format(java.util.Date(s * 1000)) }
    private var days: Pair<String, java.text.SimpleDateFormat>? = null
    /** The day of the week of a moment. */
    fun day(s: Long): String {
        val f = days?.takeIf { it.first == Said.lang }?.second ?: java.text.SimpleDateFormat("EEEE", java.util.Locale.forLanguageTag(Said.lang)).also { days = Said.lang to it }
        f.timeZone = java.util.TimeZone.getDefault(); return f.format(java.util.Date(s * 1000)).replaceFirstChar { it.titlecase(java.util.Locale.forLanguageTag(Said.lang)) }
    }
    fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** "Turkish, Director's cut": the language as the phones call it, then what the film itself calls the track. */
    fun track(t: Track): String {
        val code = Tongue.base(t.lang)
        if (code.isEmpty() || code == "und") return t.name.ifEmpty { Said.say("language_not_given") }
        val key = "language.$code"
        val name = Said.say(key).takeIf { it != key } ?: java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.forLanguageTag(Said.lang)).ifEmpty { code }
        return if (t.name.isEmpty() || t.name == name || t.name == t.lang) name else "$name, ${t.name}"
    }

    /** Null while all is well. [prepared] is how much of a large index is here, in percent. */
    fun trouble(s: Status, prepared: Int? = null): String? = if (prepared != null && (s.phase == Phase.OPENING || s.phase == Phase.WAITING)) Said.say("tv.preparing", "$prepared") else when (s.phase) {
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
