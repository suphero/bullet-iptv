package ev.iptv.box

import ev.iptv.box.link.Phone
import ev.iptv.box.data.Shared
import ev.iptv.box.link.Phones
import ev.iptv.box.play.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Carries out what the phones ask and tells all of them what the box does. Knows the list being watched,
 * the countdown to the next episode and where each film was left. Everything on one thread.
 * [later] runs something after some milliseconds and returns how to call it off.
 */
class Remote(
    private val player: Machine,
    private val volume: Loudness,
    private val phones: Phones,
    private val positions: Positions,
    private val shared: Shared,
    /** Answers what is not about playing. */
    private val desk: (JSONObject) -> JSONObject? = { null },
    private val cast: (JSONObject) -> Unit,
    private val drop: (String) -> Unit,
    private val front: () -> Unit,
    /** Whether what is played now would be seen: the app is in front or can come there. */
    private val able: () -> Boolean = { true },
    private val later: (Long, () -> Unit) -> (() -> Unit),
) {
    /** For the TV's own screen, after every change. */
    var onState: (Status, next: Item?, countdown: Int?) -> Unit = { _, _, _ -> }
    var onSize: (Int) -> Unit = {}
    /** The language of the texts on the TV. */
    var onSpeak: (String) -> Unit = {}
    /** A person did something: the TV shows the title and the time for a moment. */
    var onAct: () -> Unit = {}
    var numbers: () -> JSONObject = { JSONObject() }

    private class No(val why: String) : Exception()

    private var items = listOf<Item>()
    private var index = 0
    private var seq = 0L
    private var countdown: Int? = null
    private var tick: (() -> Unit)? = null
    private var beat: (() -> Unit)? = null
    private var cover: (() -> Unit)? = null
    private var beats = 0
    private var rest: (() -> Unit)? = null
    private var before = Phase.IDLE
    var size = 1
    private val next get() = items.getOrNull(index + 1)

    /** The TV asks whether anybody still watches: a channel would hold the subscription's only connection all night, the TV switched off. */
    var asking = false; private set
    /** After so many hours without a key or a command; 0 is never. */
    var alone = 3; private set
    var onAlone: (Int) -> Unit = {}
    private var doubt: (() -> Unit)? = null

    /** A person is there: pressed a key, or did something on a phone. What goes on by itself, like the next episode, does not count. */
    fun here() {
        val asked = asking
        trust()
        if (alone > 0) doubt = later(alone * HOUR_MS) { doubt = null; if (busy) { asking = true; doubt = later(ANSWER_MS) { stop() }; tell() } }
        if (asked) tell()
    }
    private fun trust() { doubt?.invoke(); doubt = null; asking = false }
    fun leave(hours: Int) { alone = hours; onAlone(hours); here() }

    fun handle(phone: Phone, m: JSONObject, reply: (JSONObject) -> Unit) {
        val n = m.opt("n") as? Int ?: 0
        val ok = { reply(JSONObject().put("t", "ok").put("n", n)) }
        try {
            if (m.optString("t") in BY_HAND) here()
            when (m.optString("t")) {
                "play" -> { list(m); ok() }
                "pause" -> { some(); if (countdown != null) calm() else player.pause(); done(ok) }
                "resume" -> { some(); visible(items[index]); go(); done(ok) }
                "stop" -> { onAct(); stop(ok) }
                "seek" -> { wind(m.getLong("pos")); done(ok) }
                "skip" -> { wind(player.status().pos + m.getLong("delta")); done(ok) }
                "audio" -> { some(); player.audio(m.getInt("id")); done(ok) }
                "subtitle" -> { some(); player.subtitle(m.getInt("id")); done(ok) }
                "speak" -> { val to = m.getString("lang"); if (!LANG.matches(to)) throw No("bad"); onSpeak(to); done(ok); tell() }
                "subsize" -> { size = within(m.getInt("size"), 0..2); onSize(size); done(ok) }
                "volume" -> { volume.level = within(m.getInt("level"), 0..100); done(ok) }
                "next" -> { some(); visible(items[index]); step(1); ok() }
                "prev" -> { some(); visible(items[index]); step(-1); ok() }
                "cancel_next" -> { calm(); done(ok) }
                "positions" -> reply(JSONObject().put("t", "positions").put("n", n).apply { if (positions.after(m.optLong("since")).second) put("more", true) }.put("all", JSONArray(positions.after(m.optLong("since")).first.map {
                    JSONObject().put("key", it.key).put("pos", it.pos).put("dur", it.dur).put("at", it.at).put("rev", it.rev).put("watched", it.watched)
                })))
                "shared" -> reply(shared.json().put("n", n))
                "fav" -> { val new = shared.fav(m.getString("key"), m.getBoolean("on")); ok(); if (new) told() }
                "hide" -> { val new = shared.hide(m.getInt("kind"), m.getJSONArray("names").run { List(length()) { getString(it) } }, m.getBoolean("on")); ok(); if (new) told() }
                "guide_pick" -> { val new = shared.pick(m.getString("key"), m.getString("id")); ok(); if (new) told() }
                "seen" -> { val new = shared.seen(m.getString("key")); ok(); if (new) told() }
                "unseen" -> { val new = shared.unseen(m.getString("key")); ok(); if (new) told() }
                "place" -> { positions.given(m.getString("key"), m.getLong("pos"), m.getLong("dur"), m.getLong("at")); ok(); if (m.getString("key").startsWith("-")) told() else onHouse() }
                "phones" -> reply(JSONObject().put("t", "phones").put("n", n).put("phones", JSONArray(phones.all().map {
                    JSONObject().put("id", it.id).put("name", it.name).put("me", it.id == phone.id)
                })))
                "unpair" -> {
                    val id = m.getString("id")
                    if (!phones.remove(id)) throw No("bad")
                    ok()
                    later(300) { drop(id) } // a phone that removed itself still hears the answer
                }
                "numbers" -> reply(numbers().put("t", "numbers").put("n", n))
                else -> reply(desk(m)?.put("n", n) ?: throw No("unknown"))
            }
        } catch (e: No) { reply(JSONObject().put("t", "error").put("n", n).put("why", e.why)) } catch (e: Exception) { // a missing or wrong field; the text may quote an address
            reply(JSONObject().put("t", "error").put("n", n).put("why", "bad"))
        }
    }

    /** The TV remote's keys. */
    fun toggle() { if (player.status().item != null) { if (player.status().phase == Phase.PLAYING) player.pause() else go(); done {} } }
    /** During the countdown it means the next episode. */
    private fun go() { if (countdown != null) return step(1); front(); player.resume() }
    fun status() = player.status()
    /** The connection is in use or will be in a moment, as in the countdown to the next episode: nothing else may be fetched. */
    val busy get() = countdown != null || player.status().phase !in setOf(Phase.IDLE, Phase.ENDED, Phase.FAILED)

    /** What the TV's own pages show may be out of date: favourites, places, hidden groups. */
    var onHouse: () -> Unit = {}
    /** From the TV's own pages. A series may be on the list under several keys. */
    fun mine(keys: List<String>, on: Boolean) { var new = false; for (k in keys) new = shared.fav(k, on) || new; if (new) told() }
    fun hide(kind: Int, names: List<String>, on: Boolean) { if (shared.hide(kind, names, on)) told() }
    /** Takes a film or a series off the row of what was begun; the place itself stays. */
    fun off(key: String) { positions.off(key); told() }
    fun order(newest: Boolean) { positions.order(newest); told() }
    fun speak(to: String) { onSpeak(to); tell() }
    fun resize(to: Int) { size = to; onSize(to); tell() }
    fun unpair(id: String) { if (phones.remove(id)) drop(id) }
    /** A command about the list, as a phone would give it. */
    fun desk(what: String) { desk(JSONObject().put("t", what)) }
    /** The phones ask for the places when they hear it. */
    private fun told() { cast(shared.json()); onHouse() }
    val watching: List<Item> get() = items
    val at get() = index
    fun seek(ms: Long) { if (player.status().item?.live == false) { wind(ms); done {} } }
    /** The next or the previous of the list; at its end only the title shows. */
    fun surf(by: Int) { if (index + by in items.indices) step(by) else if (items.isNotEmpty()) onAct() }
    fun jump(i: Int) { if (i in items.indices && i != index) step(i - index, 0) }
    fun choose(sound: Boolean, id: Int) { if (player.status().item != null) { if (sound) player.audio(id) else player.subtitle(id); done {} } }
    fun stop(done: () -> Unit = {}) { calm(); trust(); keep(); items = emptyList(); player.stop(done); changed(player.status()) }

    /** Another app came over ours. A paused film still holds the subscription's only connection, so not for long. */
    fun covered() {
        val i = player.status().item ?: return
        if (i.live || countdown != null) return stop()
        player.pause()
        cover?.invoke()
        cover = later(60_000) { cover = null; stop() }
    }

    /** The TV was turned off. What played waits there without a connection; what only was about to play is given up. */
    fun dark() {
        if (!busy) return
        val phase = player.status().phase
        if (phase == Phase.PLAYING) player.pause() else if (phase != Phase.PAUSED) return stop()
        player.park()
    }
    fun uncovered() { cover?.invoke(); cover = null }

    /** The player's news. */
    fun changed(s: Status) {
        if (s.phase != before) {
            before = s.phase
            rest?.invoke(); rest = null
            if (s.phase == Phase.ENDED) { keep(); if (next != null) count(10) }
            if (s.phase == Phase.PAUSED) { keep(); rest = later(PARK_MS) { player.park(); rest = later(LEAVE_MS - PARK_MS) { stop() } } }
            if (s.phase == Phase.ENDED || s.phase == Phase.FAILED) rest = later(LEAVE_MS) { stop() }
        }
        if (s.phase == Phase.PLAYING && s.item?.live == true && shared.seen(s.item.key)) told()
        if (s.phase == Phase.PLAYING) { if (beat == null) beat() } else { beat?.invoke(); beat = null }
        tell()
    }

    fun state(): JSONObject {
        val s = player.status()
        val o = JSONObject().put("t", "state").put("seq", seq).put("phase", s.phase.name.lowercase()).put("vol", volume.level).put("size", size).put("lang", Said.lang)
        s.item?.let { o.put("key", it.key).put("title", it.title).put("sub", it.sub).put("live", it.live).put("pos", s.pos).put("dur", s.dur).put("audio", tracks(s.audio)).put("subs", tracks(s.subs)) }
        s.why?.let { o.put("why", it.name.lowercase()) }
        if (s.item != null) next?.let { o.put("next", it.title) }
        countdown?.let { o.put("countdown", it) }
        return o
    }

    private fun tracks(all: List<Track>) = JSONArray(all.map { JSONObject().put("id", it.id).put("lang", it.lang).put("name", it.name).put("on", it.on) })
    private fun tell() { seq++; cast(state()); onState(player.status(), next, countdown) }
    private fun done(ok: () -> Unit) { ok(); onAct(); tell() }
    /** Sound over another app helps nobody: refused before the provider hears of it. */
    private fun visible(i: Item) {
        if (able()) return
        seq++; cast(state().put("phase", "failed").put("why", "behind").put("key", i.key).put("title", i.title).put("sub", i.sub).put("live", i.live).put("pos", 0).put("dur", 0))
        throw No("behind")
    }
    private fun some() { if (player.status().item == null) throw No("idle") }
    private fun within(v: Int, r: IntRange) = if (v in r) v else throw No("bad")

    private fun list(m: JSONObject) {
        val a = m.getJSONArray("items"); val i = m.optInt("index")
        val all = List(a.length()) { a.getJSONObject(it).run {
            Item(getString("key").ifEmpty { throw No("bad") }, getString("title"), optString("sub"), getString("url").also { u -> if (!u.startsWith("http://") && !u.startsWith("https://")) throw No("bad") }, optBoolean("live"))
        } }
        if (i !in all.indices) throw No("bad")
        visible(all[i])
        watch(all, i, if (m.has("from")) m.getLong("from").coerceAtLeast(0) else null)
    }

    /** Plays one of [all]; without [from] a film goes on where it was left. */
    fun watch(all: List<Item>, i: Int, from: Long?) {
        calm(); keep()
        items = all; index = i
        front()
        start(from)
    }

    /** Through the channels a person presses on and on: only the last one is opened. */
    private fun step(by: Int, wait: Long = if (items.getOrNull(index + by)?.live == true) SURF_MS else 0) {
        if (index + by !in items.indices) throw No("end")
        calm(); keep()
        index += by
        front()
        start(null, wait)
    }

    private fun start(from: Long?, wait: Long = 0) { uncovered(); val i = items[index]; onAct(); player.play(i, from ?: positions.resume(i.key), wait) }

    private fun wind(to: Long) {
        some()
        if (player.status().item!!.live) throw No("live")
        calm()
        player.seek(to.coerceAtLeast(0))
    }

    private fun count(left: Int) {
        countdown = left
        tick = later(1000) { if (left > 1) { count(left - 1); tell() } else { calm(); if (next != null) step(1) } }
    }
    private fun calm() { tick?.invoke(); tick = null; countdown = null }

    /** While playing: the time for the phones every five seconds, the place on disk every ten. */
    private fun beat() { beat = later(5000) { if (++beats % 2 == 0) keep(); beat(); tell() } }

    /** Remembers the place, but not that of a film whose picture never came. */
    private fun keep() {
        val s = player.status(); val i = s.item ?: return
        if (i.live || s.phase == Phase.OPENING || s.phase == Phase.FAILED || s.phase == Phase.IDLE) return
        val end = if (s.phase == Phase.ENDED) (if (s.dur > 0) s.dur else s.pos) else null // it is as long as it went when nobody knew its length
        positions.save(i.key, end ?: s.pos, end ?: s.dur)
        onHouse()
    }

    private companion object {
        const val SURF_MS = 500L
        val LANG = Regex("[a-z]{2,3}(-[A-Za-z]{2,4})?")
        /** A paused film holds the subscription's only connection, and a still picture burns into the TV. */
        const val PARK_MS = 3 * 60_000L
        const val LEAVE_MS = 15 * 60_000L
        const val HOUR_MS = 3_600_000L
        const val ANSWER_MS = 2 * 60_000L
        /** What a phone sends only when it is touched; the language and the size of the subtitles may come by themselves. */
        val BY_HAND = setOf("play", "pause", "resume", "seek", "skip", "audio", "subtitle", "volume", "next", "prev", "cancel_next")
    }
}
