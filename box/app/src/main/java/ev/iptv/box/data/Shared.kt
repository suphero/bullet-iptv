package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What the phones of the house have in common: favourites, groups shown or hidden on purpose, and the last channels.
 * Phones name things by keys of their own making; the box only keeps them. A change is on disk before it is answered.
 */
class Shared(private val store: Store) {
    private data class Group(val kind: Int, val name: String)
    private val fav = LinkedHashSet<String>() // the newest last
    private val groups = LinkedHashMap<Group, Boolean>()
    private val recent = LinkedHashSet<String>()
    private val picks = LinkedHashMap<String, String>() // which channel of the guide a channel of the list has
    private var rev = 0L

    init {
        try {
            val o = JSONObject(store.read().ifEmpty { "{}" })
            rev = o.optLong("rev")
            texts(o.optJSONArray("fav")).asReversed().forEach(fav::add)
            texts(o.optJSONArray("recent")).asReversed().forEach(recent::add)
            o.optJSONArray("hidden")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).run { groups[Group(getInt("kind"), getString("name"))] = getBoolean("on") } }
            o.optJSONArray("picks")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).run { picks[getString("key")] = getString("id") } }
        } catch (e: JSONException) { fav.clear(); groups.clear(); recent.clear(); picks.clear() }
    }

    /** Each change says whether it was one. */
    fun fav(key: String, on: Boolean): Boolean { good(key); return kept(if (on) fav.add(key).also { trim(fav, FAVS) } else fav.remove(key)) }

    fun hide(kind: Int, names: List<String>, on: Boolean): Boolean {
        require(kind in 0..2 && names.size <= GROUPS); names.forEach(::good)
        var new = false
        for (n in names) if (groups.put(Group(kind, n), on) != on) new = true
        while (groups.size > GROUPS) groups.remove(groups.keys.first())
        return kept(new)
    }

    fun seen(key: String): Boolean {
        good(key)
        if (recent.lastOrNull() == key) return false
        recent.remove(key); recent.add(key); trim(recent, CHANNELS)
        return kept(true)
    }

    /** Takes a channel off the recent ones; without a key, all of them. */
    fun unseen(key: String): Boolean {
        if (key.isNotEmpty()) good(key)
        val had = if (key.isEmpty()) recent.isNotEmpty().also { recent.clear() } else recent.remove(key)
        return had && kept(true)
    }

    /** An empty [id] goes back to the one that fits by itself. */
    fun pick(key: String, id: String): Boolean {
        good(key); require(id.length <= 1000)
        if ((picks[key] ?: "") == id) return false
        picks.remove(key)
        if (id.isNotEmpty()) picks[key] = id
        while (picks.size > PICKS) picks.remove(picks.keys.first())
        return kept(true)
    }

    fun json(): JSONObject = JSONObject().put("t", "shared").put("rev", rev).put("fav", JSONArray(fav.toList().asReversed())).put("recent", JSONArray(recent.toList().asReversed()))
        .put("hidden", JSONArray(groups.map { (g, on) -> JSONObject().put("kind", g.kind).put("name", g.name).put("on", on) }))
        .put("picks", JSONArray(picks.map { (key, id) -> JSONObject().put("key", key).put("id", id) }))

    private fun kept(new: Boolean): Boolean { if (new) { rev++; store.write(json().toString()) }; return new }
    private fun good(text: String) = require(text.isNotEmpty() && text.length <= 1000)
    private fun trim(all: LinkedHashSet<String>, most: Int) { while (all.size > most) all.remove(all.first()) }
    private fun texts(a: JSONArray?) = if (a == null) emptyList() else List(a.length()) { a.getString(it) }

    private companion object { const val FAVS = 2000; const val CHANNELS = 50; const val GROUPS = 5000; const val PICKS = 500 }
}
