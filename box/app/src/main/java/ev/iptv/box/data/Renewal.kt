package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

/**
 * When the list is fetched from its address again. All on one thread. The address holds the subscription: it stays in
 * the [vault], is never given back to anybody, and no reason ever quotes it.
 */
class Renewal(
    private val kept: Store, private val vault: Store, private val clock: () -> Long, private val playing: () -> Boolean,
    /** Fetches on another thread, then says why it did not work, or null. Returns what stops it. */
    private val fetch: (url: String, done: (why: String?) -> Unit) -> (() -> Unit),
    private val good: (String) -> Boolean = ::address,
    /** Addresses that go before the kept one; empty without any. */
    private val own: () -> String = { "" },
    /** Something else has to be fetched first. */
    private val wait: () -> Boolean = { false },
    /** What was stopped for a stream is fetched as soon as that is over; otherwise after the usual hour. */
    private val insist: Boolean = true,
    private val changed: () -> Unit,
) {
    var every = 24; private set
    /** When it last worked. */
    var last = 0L; private set
    var why = ""; private set
    private var tried = 0L
    private var of = 0 // which of the addresses in [own] were fetched last, not to be told from it
    private var stop: (() -> Unit)? = null
    private var now = false // wanted at once, as soon as nothing plays
    private var halted = false
    val busy get() = stop != null
    private var url = ""
    /** Asked again while it is empty: right after boot the safe may not open yet. */
    val hasUrl: Boolean get() { if (url.isEmpty()) url = vault.read(); return url.isNotEmpty() || own().isNotEmpty() }

    init { try { JSONObject(kept.read().ifEmpty { "{}" }).let { every = it.optInt("every", 24); last = it.optLong("last"); tried = it.optLong("tried"); why = it.optString("why"); of = it.optInt("of") } } catch (_: JSONException) { } }

    /** Null when it was taken. Without [address] only the interval changes. */
    fun set(address: String?, hours: Int): String? {
        if (hours !in EVERY) return "bad"
        val a = address?.trim()
        if (a != null) {
            if (!good(a)) return "bad"
            try { vault.write(a) } catch (_: Exception) { return "failed" }
            url = a; last = 0; why = ""; now = true
        }
        every = hours
        save(); beat()
        return null
    }

    fun forget() { url = ""; vault.write(""); why = ""; now = false; stop?.invoke(); save() }

    fun refresh(): String? {
        if (!hasUrl) return "no_url"
        if (playing()) return "playing"
        if (busy && !insist) return null
        now = true; beat()
        return null
    }

    /** Every few minutes, and whenever playing began or ended. */
    fun beat() {
        if (playing()) { stop?.invoke(); return }
        if (!hasUrl || busy || wait()) return
        val a = own(); val new = a.isNotEmpty() && a.hashCode() != of
        val t = clock()
        if (!now && !new && (!halted && (every == 0 || since(last, t) < every * HOUR) || since(tried, t) < HOUR)) return
        now = false; halted = false; tried = t; if (a.isNotEmpty()) of = a.hashCode()
        stop = fetch(a.ifEmpty { url }) { reason -> stop = null; end(reason) }
        save()
    }

    private fun end(reason: String?) {
        if (reason == null) { last = clock(); why = "" }
        else if (!insist && reason == "stopped") halted = true
        else if (insist && playing()) now = true // it was stopped for the picture's sake
        else why = reason
        save()
        if (now) beat() // another address was given meanwhile
    }

    /** A clock that jumped back must not put it off for years. */
    private fun since(then: Long, t: Long) = if (then == 0L || then > t) Long.MAX_VALUE else t - then
    private fun save() { kept.write(JSONObject().put("every", every).put("last", last).put("tried", tried).put("why", why).apply { if (of != 0) put("of", of) }.toString()); changed() }
    companion object {
        private const val HOUR = 3_600_000L; private val EVERY = setOf(0, 12, 24, 168)
        /** Whether something can be fetched from it. */
        fun address(a: String) = a.length <= 2000 && try { URI(a.replace("|", "%7C").replace(" ", "%20")).let { (it.scheme == "http" || it.scheme == "https") && !it.host.isNullOrEmpty() } } catch (_: Exception) { false }
    }
}
