package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONObject

/** When the programme guide is fetched, the commands about it, and what all phones hear of it. All on one thread. */
class GuideDesk(
    private val file: GuideFile, kept: Store, vault: Store, clock: () -> Long, playing: () -> Boolean, wait: () -> Boolean,
    fetch: (urls: List<String>, done: (why: String?) -> Unit) -> (() -> Unit), private val cast: (JSONObject) -> Unit,
) {
    private var own = ""
    private val renewal: Renewal by lazy {
        Renewal(kept, vault, clock, playing, { url, done -> fetch(url.split('\n'), done) }, good = { a -> a.split('\n').let { it.size <= MOST && it.all(Renewal::address) } }, own = { own }, wait = wait, insist = false) { cast(info()) }
    }
    val busy get() = renewal.busy
    val hasUrl get() = renewal.hasUrl
    /** Whether the list names its own guide; entered addresses are not used then. */
    val ofList get() = own.isNotEmpty()
    val last get() = renewal.last
    val why get() = renewal.why.ifEmpty { file.partly }

    fun beat() = renewal.beat()
    /** The addresses that the list names itself go before the entered ones. */
    fun fromList(urls: List<String>) { own = urls.filter(Renewal::address).take(MOST).joinToString("\n"); beat() }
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
        return JSONObject().put("t", "guide_info").put("version", m.version).put("size", m.size).put("sha", m.sha).put("from_list", ofList)
            .put("has_url", hasUrl).put("last", last).put("why", why).put("busy", busy)
    }
    private fun said(why: String?) = if (why == null) JSONObject().put("t", "ok") else JSONObject().put("t", "error").put("why", why)
    private companion object { const val MOST = 4 }
}
