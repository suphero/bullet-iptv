package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONObject

/** When the programme guide is fetched, the commands about it, and what all phones hear of it. All on one thread. */
class GuideDesk(
    private val file: GuideFile, state: Store, vault: Store, clock: () -> Long, playing: () -> Boolean, wait: () -> Boolean,
    fetch: (urls: List<String>, done: (why: String?) -> Unit) -> (() -> Unit),
    /** Added to the version, see [Lists.Now]. */ private val more: () -> Int = { 0 },
    /** The address of a guide that came with the list, as an account has one. */ private val given: Store? = null,
    /** Like [fetch], but only when something changed. */ look: ((urls: List<String>, done: (why: String?) -> Unit) -> (() -> Unit))? = null, private val cast: (JSONObject) -> Unit,
) {
    private var own = ""
    /** Which guide the list names is not known before it is read; until then nothing is fetched for one that just came into use. */
    private var unread = false
    private val renewal: Renewal by lazy {
        Renewal(state, vault, clock, playing, { url, done -> fetch(url.split('\n'), done) }, good = { a -> a.split('\n').let { it.size <= MOST && it.all(Renewal::address) } }, own = { mine }, wait = { unread && !hasGiven || wait() }, look = look?.let { l -> { url, done -> l(url.split('\n'), done) } }) { cast(info()) }
    }
    val busy get() = renewal.busy
    val hasUrl get() = renewal.hasUrl
    /** The one that came with the list goes first: it is known before the list is read, so a start never goes from one to the other. */
    private val mine get() = if (hasGiven) kept else own
    private var kept = ""
    private val hasGiven: Boolean get() { if (kept.isEmpty()) kept = given?.read() ?: ""; return kept.isNotEmpty() }
    /** Whether the list has a guide of its own; entered addresses are not used then. */
    val ofList get() = mine.isNotEmpty()
    val last get() = renewal.last
    val why get() = renewal.why.ifEmpty { file.partly }

    /** The address of a guide for this list alone; empty removes it. False when it could not be kept. */
    fun give(url: String): Boolean { try { given?.write(url) } catch (_: Exception) { return false }; kept = url; return true }
    fun beat() = renewal.beat()
    fun rest() = renewal.rest()
    /** Its file goes to make room; it is fetched anew when its list is used again. */
    fun clear() { file.clear(); renewal.lost() }
    /** Its list comes into use. */
    fun look() { unread = true; renewal.look() }
    fun tell() = cast(info())
    /** The addresses that the list names itself go before the entered ones. */
    fun fromList(urls: List<String>) { unread = false; own = urls.filter(Renewal::address).take(MOST).joinToString("\n"); beat() }
    /** Null when they were taken. An empty list forgets them. */
    fun set(urls: List<String>): String? {
        val a = urls.map { it.trim() }
        if (!a.all(Renewal::address)) return "bad" // one that holds a line break would count as two
        return if (a.isEmpty()) try { renewal.forget(); null } catch (_: Exception) { "failed" } else renewal.set(a.joinToString("\n"), 24)
    }

    /** Addresses as a person types them, apart from each other by spaces. */
    fun enter(text: String): String? = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.let { if (it.isEmpty()) "bad" else set(it) }
    fun forget() = set(emptyList())
    fun refresh() = renewal.refresh()

    /** Null for a command that is not about the guide. */
    fun answer(m: JSONObject): JSONObject? = when (m.optString("t")) {
        "guide_info" -> info()
        "guide_urls" -> said(m.optJSONArray("urls").let { a -> if (a == null) "bad" else set(List(a.length()) { a.optString(it) }) })
        "guide_refresh" -> said(refresh())
        else -> null
    }

    private fun info(): JSONObject {
        val m = file.meta.let { if (file.there) it else GuideFile.Meta() }
        return JSONObject().put("t", "guide_info").put("version", if (m.version > 0) m.version + more() else 0).put("size", m.size).put("sha", m.sha).put("from_list", ofList)
            .put("has_url", hasUrl).put("last", last).put("why", why).put("busy", busy)
    }
    private fun said(why: String?) = if (why == null) JSONObject().put("t", "ok") else JSONObject().put("t", "error").put("why", why)
    private companion object { const val MOST = 4 }
}
