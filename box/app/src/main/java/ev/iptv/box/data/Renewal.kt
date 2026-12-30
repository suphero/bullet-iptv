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
    /** The address is another one, or gone. */
    private val moved: () -> Unit = {},
    /** Like [fetch], but only when it changed; "early" when nobody can say. Every six hours, and not for [own]: that may lie with the provider. */
    private val look: ((url: String, done: (why: String?) -> Unit) -> (() -> Unit))? = null,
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
    private var light = false // what runs only looks whether there is something new
    private var halted = false // stopped for a stream: due again after the usual hour, or channel after channel would fetch it anew
    private var soon = false // like [now], but the address is left alone for a minute after its last try; kept over a restart
    val busy get() = stop != null
    private var url = ""
    /** Asked again while it is empty: right after boot the safe may not open yet. */
    val hasUrl: Boolean get() { if (url.isEmpty()) url = vault.read(); return url.isNotEmpty() || own().isNotEmpty() }

    /** Only for [Expiry]. */
    fun address() = if (hasUrl) url else ""

    init { try { JSONObject(kept.read().ifEmpty { "{}" }).let { every = it.optInt("every", 24); last = it.optLong("last"); tried = it.optLong("tried"); why = it.optString("why"); of = it.optInt("of"); soon = it.optBoolean("soon") } } catch (_: JSONException) { } }

    /** Null when it was taken. Without [address] only the interval changes. */
    fun set(address: String?, hours: Int): String? {
        if (hours !in EVERY) return "bad"
        val a = address?.trim()
        if (a != null) {
            if (!good(a)) return "bad"
            val other = hasUrl && url.isNotEmpty() && a != url
            try { vault.write(a) } catch (_: Exception) { return "failed" }
            url = a; last = 0; why = ""; now = true
            if (other) moved()
        }
        every = hours
        save(); beat()
        return null
    }

    fun forget() { url = ""; vault.write(""); why = ""; now = false; soon = false; stop?.invoke(); moved(); save() }

    /** Another list comes into use: nothing more is fetched here until somebody asks again. */
    fun rest() { now = false; if (soon) { soon = false; save() }; stop?.invoke() }
    /** Wanted as soon as the minute after the last try is over, however often it is asked for. */
    fun seek() { if (!busy) { soon = true; save(); beat() } }
    /** For how long [seek] has to wait yet; null when nothing waits. */
    fun left(): Long? = if (!soon || busy) null else maxOf(0, MINUTE - since(tried, clock()))
    /** What it fetched is gone. */
    fun lost() { last = 0; save() }
    /** The address may have been changed by another that keeps it in the same place. */
    fun look() { url = "" }

    fun refresh(): String? {
        if (!hasUrl) return "no_url"
        if (playing()) return "playing"
        if (busy) return null
        now = true; beat()
        return null
    }

    /** Every few minutes, and whenever playing began or ended. */
    fun beat() {
        if (playing()) { stop?.invoke(); return }
        if (!hasUrl || busy || wait()) return
        val a = own(); val new = a.isNotEmpty() && a.hashCode() != of
        val t = clock()
        val whole = now || new || soon && since(tried, t) >= MINUTE || (halted || every != 0 && since(last, t) >= every * HOUR) && since(tried, t) >= HOUR
        light = !whole && look != null && a.isEmpty() && every != 0 && why.isEmpty() && since(last, t) >= LOOK * HOUR && since(tried, t) >= HOUR
        if (!whole && !light) return
        now = false; soon = false; halted = false; tried = t; if (a.isNotEmpty()) of = a.hashCode()
        stop = (if (light) look!! else fetch)(a.ifEmpty { url }) { reason -> stop = null; end(reason) }
        save()
    }

    private fun end(reason: String?) {
        if (reason == null) { last = clock(); why = "" }
        else if (reason == "early") {} else if (reason == "stopped") halted = !light
        else why = reason
        save()
        if (now) beat() // another address was given meanwhile
    }

    /** A clock that jumped back must not put it off for years. */
    private fun since(then: Long, t: Long) = if (then == 0L || then > t) Long.MAX_VALUE else t - then
    private fun save() { kept.write(JSONObject().put("every", every).put("last", last).put("tried", tried).put("why", why).apply { if (of != 0) put("of", of); if (soon) put("soon", true) }.toString()); changed() }
    companion object {
        private const val HOUR = 3_600_000L; private const val MINUTE = 60_000L; private const val LOOK = 6; private val EVERY = setOf(0, 12, 24, 168)
        /** Whether something can be fetched from it. */
        fun address(a: String) = a.length <= 2000 && try { URI(a.replace("|", "%7C").replace(" ", "%20")).let { (it.scheme == "http" || it.scheme == "https") && !it.host.isNullOrEmpty() } } catch (_: Exception) { false }
    }
}
