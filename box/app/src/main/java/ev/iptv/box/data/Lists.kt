package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The house's lists, of which one is in use (docs/protocol.md, "Several lists"). The others keep their address, last file and small
 * guide, so that changing asks no provider; only the one in use, or [next] on its way to it, is ever fetched. All on one thread.
 * The first list lives where the only one did before, so an updated box has nothing to move.
 */
class Lists(
    /** Throws when it could not be kept. */
    private val index: Store, private val playing: () -> Boolean, private val free: () -> Long,
    /** Deletes all that is kept of a list. */
    private val wipe: (Int) -> Unit,
    /** What a list without a name is called. */
    private val called: (Int) -> String,
    /** Runs something after so many milliseconds. */
    private val later: (Long, () -> Unit) -> Unit,
    private val make: (Int) -> Parts,
    /** What `lists` tells is another than before, or may be. */
    private val changed: () -> Unit,
    /** Another list is in use. */
    private val used: () -> Unit,
) {
    class Parts(val list: ListFile, val renewal: Renewal, val guideFile: GuideFile, val guide: GuideDesk, val desk: ListDesk, val ends: Expiry? = null)
    /** The one in use. [more] and [guideMore] are added to the versions of its files: what the phones see only grows, also from list to list. */
    class Now(val parts: Parts, val more: Int, val guideMore: Int) {
        val list get() = parts.list; val renewal get() = parts.renewal; val guideFile get() = parts.guideFile; val guide get() = parts.guide; val desk get() = parts.desk; val ends get() = parts.ends
        /** What the phones know the list by. */
        val version get() = list.meta.version + more
    }
    private class One(val id: Int, var name: String, val p: Parts)
    /** For the settings. */
    class Shown(val id: Int, val name: String, val count: Int, val used: Boolean, val coming: Boolean, val why: String)

    private val all = ArrayList<One>()
    var use = 1; private set
    /** The list that is in use as soon as it is here and nothing plays; 0 without one. */
    private var next = 0
    private var ids = 1
    private var arriving: One? = null
    @Volatile lateinit var now: Now; private set

    init {
        val o = try { JSONObject(index.read()) } catch (_: JSONException) { null }
        val a = o?.optJSONArray("lists")
        if (a != null) for (i in 0 until a.length()) a.getJSONObject(i).let { all += One(it.getInt("id"), it.optString("name"), make(it.getInt("id"))) }
        if (all.isEmpty()) all += One(1, "", make(1))
        use = (o?.optInt("use") ?: 1).takeIf { one(it) != null } ?: all[0].id; next = o?.optInt("next") ?: 0; ids = maxOf(o?.optInt("ids") ?: 1, all.maxOf { it.id })
        if (a != null) for (i in 1..ids) if (one(i) == null) wipe(i) // the power may have gone while one was dropped
        now = now(one(use)!!, o?.optInt("more") ?: 0, o?.optInt("guide_more") ?: 0)
    }
    private fun one(id: Int) = all.find { it.id == id }
    fun part(id: Int) = one(id)?.p
    private fun now(o: One, more: Int, guideMore: Int) = Now(o.p, more, guideMore)
    /** False when it could not be kept: it holds until the box starts again. */
    private fun save(): Boolean = try {
        index.write(JSONObject().put("lists", JSONArray(all.map { JSONObject().put("id", it.id).put("name", it.name) })).put("use", use).put("next", next).put("ids", ids).put("more", now.more).put("guide_more", now.guideMore).toString()); true
    } catch (_: Exception) { false }
    /** A new box has room for its first list, which is none yet. */
    private fun blank(o: One) = o.id != next && o.name.isEmpty() && !o.p.list.there && !o.p.renewal.hasUrl

    /** One connection and one list at a time: whether something else than this list, or its guide, is being fetched. */
    fun busyBeside(id: Int, guide: Boolean) = all.any { it.p.renewal.busy && (guide || it.id != id) || it.p.guide.busy && (!guide || it.id != id) || it.p.ends?.busy == true }

    /** Every few minutes, and whenever playing began or ended. */
    fun beat() {
        if (playing()) { for (o in all) { o.p.renewal.beat(); o.p.guide.beat(); o.p.ends?.beat() }; return }
        settle(); room()
        one(next)?.p?.renewal?.beat(); now.renewal.beat(); now.guide.beat()
        val ms = one(next)?.p?.renewal?.left() ?: return
        if (!timed) { timed = true; later(maxOf(ms, 1000)) { timed = false; beat() } }
    }
    private var timed = false
    /** A download of the list [id] ended. */
    fun landed(id: Int, why: String?) {
        if (id == next) { if (why == null) settle() else if (why != "stopped") { next = 0; save() } }
        changed()
    }
    private fun settle() {
        val o = one(next) ?: return
        if (playing() || !o.p.list.there) return
        if (o.id == use) { next = 0; save(); changed() } else change(o)
    }
    private fun change(o: One) {
        val old = now; val was = one(use)
        next = 0; use = o.id
        now = now(o, old.version + 1 - o.p.list.meta.version, old.guideFile.meta.version + old.guideMore + 1 - o.p.guideFile.meta.version)
        save()
        was?.p?.run { renewal.rest(); guide.rest(); ends?.rest() }
        o.p.guide.look()
        room(); used(); changed(); o.p.renewal.beat()
    }
    /** Little space: the files that wait go, the one longest without a refresh first. Their addresses stay. */
    private fun room() {
        while (free() < FREE) {
            val o = all.filter { it.id != use && it.id != next && it.p.list.there }.minByOrNull { it.p.renewal.last } ?: return
            o.p.list.clear(); o.p.guide.clear(); changed()
        }
    }

    private fun named(name: String) = name.trim().takeIf { it.length in 1..40 && it.none(Char::isISOControl) }
    /** Room for another list. The first one of a new box takes the place that is there. */
    private fun fresh(name: String): One? {
        one(use)!!.let { if (blank(it)) { return it } }
        if (all.size >= MOST) return null
        val id = ids + 1; wipe(id); return One(id, name, make(id))
    }
    private fun put(o: One, name: String): Boolean {
        val ids0 = ids; val next0 = next; val new = o !in all
        o.name = name; if (new) all += o; ids = maxOf(ids, o.id); next = o.id
        if (save()) { one(next0)?.takeIf { it !== o && it.id != use }?.p?.renewal?.rest(); return true }
        next = next0; ids = ids0; if (new) all -= o else o.name = ""
        return false
    }

    /** The number of the new list, or why there is none. [guide]: the address of one that belongs to this list alone. */
    fun add(name: String?, url: String, guide: String = ""): Pair<Int, String?> {
        val n = if (name == null) "" else named(name) ?: return 0 to "bad"
        val g = guide.trim(); if (!Renewal.address(url.trim()) || g.isNotEmpty() && !Renewal.address(g)) return 0 to "bad"
        if (arriving != null && all.size + 1 >= MOST) return 0 to "full"
        val o = fresh(n) ?: return 0 to "full"
        if (!put(o, n)) return 0 to "failed"
        (if (g.isNotEmpty() && !o.p.guide.give(g)) "failed" else o.p.renewal.set(url, o.p.renewal.every))?.let { why -> o.p.guide.give(""); next = 0; if (o.id != use) { all -= o; wipe(o.id) } else o.name = ""; save(); return 0 to why }
        changed()
        return o.id to null
    }
    fun use(id: Int): String? {
        val o = one(id) ?: return "none"
        if (playing()) return "playing"
        if (id != next) one(next)?.takeIf { it.id != use }?.p?.renewal?.rest()
        if (o.p.list.there) { if (id == use) { next = 0; save(); changed() } else change(o); return null }
        if (!o.p.renewal.hasUrl) return "none"
        next = id; save(); o.p.renewal.seek(); beat(); changed()
        return null
    }
    fun name(id: Int, name: String): String? {
        val o = one(id)?.takeIf { !blank(it) } ?: return "none"
        o.name = named(name) ?: return "bad"; save(); changed(); return null
    }
    fun drop(id: Int): String? {
        val o = one(id)?.takeIf { !blank(it) } ?: return "none"
        if (id == use) return "used"
        all -= o; if (next == id) next = 0
        save(); o.p.renewal.rest(); o.p.guide.rest(); o.p.ends?.rest(); wipe(id); changed()
        return null
    }

    /** A phone gives a new list: where it goes, or why it cannot. [received] has to follow. */
    fun receive(name: String): Pair<ListFile?, String?> {
        if (arriving != null) return null to "busy"
        val n = named(name) ?: return null to "bad"
        val o = fresh(n) ?: return null to "full"
        ids = maxOf(ids, o.id); arriving = o; o.name = if (o in all) o.name else n; coming = n
        return o.p.list to null
    }
    private var coming = ""
    fun received(file: ListFile, taken: Boolean) {
        val o = arriving?.takeIf { it.p.list === file } ?: return; arriving = null
        if (taken && put(o, coming)) settle() else if (o !in all) wipe(o.id)
        changed()
    }

    fun shown() = all.filter { !blank(it) }.map { Shown(it.id, it.name.ifEmpty { called(it.id) }, if (it.p.list.there) it.p.list.meta.count else 0, it.id == use, it.id == next, it.p.renewal.why) }
    val room get() = blank(one(use)!!) || all.size < MOST

    /** Null for a command that is not about the lists. */
    fun answer(m: JSONObject): JSONObject? = when (m.optString("t")) {
        "lists" -> info()
        "lists_add" -> add(m.optString("name"), m.optString("url"), m.optString("guide")).let { (id, why) -> said(why).apply { if (why == null) put("id", id) } }
        "lists_use" -> said(use(m.getInt("id")))
        "lists_name" -> said(name(m.getInt("id"), m.optString("name")))
        "lists_drop" -> said(drop(m.getInt("id")))
        else -> null
    }
    fun info(): JSONObject = JSONObject().put("t", "lists").put("use", use).apply { one(next)?.let { if (!it.p.list.there) put("next", it.id) } }
        .put("lists", JSONArray(shown().map { x -> val r = one(x.id)!!.p.renewal; JSONObject().put("id", x.id).put("name", x.name).put("count", x.count).put("has_url", r.hasUrl).put("last", r.last).put("why", r.why) }))
    private fun said(why: String?) = if (why == null) JSONObject().put("t", "ok") else JSONObject().put("t", "error").put("why", why)

    private companion object { const val MOST = 5; const val FREE = 300L * 1024 * 1024 }
}
