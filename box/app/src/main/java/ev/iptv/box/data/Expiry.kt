package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONException
import org.json.JSONObject

/**
 * When the subscription behind a list ends. Only an account can be asked, and only when a person wants it: nothing here asks by
 * itself, not while something plays, and not twice in a minute. All on one thread. The address stays with [Renewal].
 */
class Expiry(
    private val kept: Store, private val url: () -> String, private val clock: () -> Long, private val playing: () -> Boolean,
    /** Something else is being fetched. */
    private val wait: () -> Boolean,
    /** Where the account behind an address is asked; empty for any other address. */
    private val to: (String) -> String,
    /** Asks on another thread, then says why it did not work, or null and the end in seconds, 0 when there is none. Returns what stops it. */
    private val fetch: (url: String, done: (why: String?, at: Long) -> Unit) -> (() -> Unit),
    private val changed: () -> Unit,
) {
    var known = false; private set
    var at = 0L; private set
    var asked = 0L; private set
    var why = ""; private set
    private var mine = false
    private var of = 0 // the address that all this is about, not to be told from it
    private var stop: (() -> Unit)? = null
    val busy get() = stop != null

    init { try { JSONObject(kept.read().ifEmpty { "{}" }).let { of = it.optInt("of"); mine = it.optBoolean("account"); known = it.optBoolean("known"); at = it.optLong("at"); asked = it.optLong("asked"); why = it.optString("why") } } catch (_: JSONException) {} }

    /** Whether the list in use came from an account. */
    val account: Boolean get() {
        val a = url()
        if (a.isEmpty()) return false
        if (a.hashCode() != of) { of = a.hashCode(); mine = to(a).isNotEmpty(); known = false; at = 0; asked = 0; why = ""; save() }
        return mine
    }

    /** Null when it is being asked. */
    fun ask(): String? {
        if (!account) return "none"
        if (playing()) return "playing"
        if (busy) return null
        if (wait()) return "busy"
        val t = clock()
        if (asked != 0L && t - asked in 0 until MINUTE) return "soon"
        // Kept before the answer: a box that starts again does not ask at once.
        asked = t; why = ""; save()
        val about = of
        stop = {}
        val s = fetch(to(url())) { reason, end -> stop = null; if (account && of == about) heard(reason, end); changed() }
        if (stop != null) stop = s
        changed()
        return null
    }
    private fun heard(reason: String?, end: Long) {
        if (reason == null) { known = true; at = end } else if (reason == "stopped") asked = 0 else why = reason
        save()
    }

    /** Whenever playing began. */
    fun beat() { if (playing()) rest() }
    fun rest() { stop?.invoke() }

    private fun save() = kept.write(JSONObject().put("of", of).put("account", mine).put("known", known).put("at", at).put("asked", asked).put("why", why).toString())
    companion object { private const val MINUTE = 60_000L }
}
