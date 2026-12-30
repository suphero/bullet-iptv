package ev.iptv.box.data

import org.json.JSONObject

/** The commands about the list, and what all phones hear when something about it changes. */
class ListDesk(private val file: ListFile, private val renewal: Renewal, /** Added to the version, see [Lists.Now]. */ private val more: () -> Int = { 0 }, private val ends: Expiry? = null, private val cast: (JSONObject) -> Unit) {
    /** Null for a command that is not about the list. */
    fun answer(m: JSONObject): JSONObject? = when (m.optString("t")) {
        "list_info" -> info()
        "list_url" -> said(renewal.set(if (m.has("url")) m.getString("url") else null, m.getInt("every")))
        "list_refresh" -> said(renewal.refresh())
        "list_ends" -> said(if (ends == null) "none" else ends.ask())
        "list_forget" -> { renewal.forget(); said(null) }
        "list_accept" -> if (file.accept()) { tell(); said(null) } else said("none")
        "list_discard" -> { file.discard(); tell(); said(null) }
        else -> null
    }

    fun tell() = cast(info())

    private fun info(): JSONObject {
        // Without its file the box is as good as new, and a phone gives it the list.
        val m = file.meta.let { if (file.there) it else ListFile.Meta() }
        val o = JSONObject().put("t", "list_info").put("version", if (m.version > 0) m.version + more() else 0).put("size", m.size).put("sha", m.sha).put("count", m.count)
            .put("has_url", renewal.hasUrl).put("every", renewal.every).put("last", renewal.last).put("why", renewal.why).put("busy", renewal.busy)
        file.asked?.let { o.put("asks", it) }
        if (ends != null && ends.account) o.put("ends", JSONObject().put("known", ends.known).put("at", ends.at).put("asked", ends.asked).put("why", ends.why).put("busy", ends.busy))
        return o
    }

    private fun said(why: String?) = if (why == null) JSONObject().put("t", "ok") else JSONObject().put("t", "error").put("why", why)
}
