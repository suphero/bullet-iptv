package ev.iptv.box.list

import ev.iptv.box.Said
import ev.iptv.box.play.Entry
import ev.iptv.box.play.Item
import ev.iptv.box.data.unpacked
import java.io.File
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

/** The list part written in Blood (tv/lib.blood). Entries cross as their number in the list; a series is meant by one of its episodes. */
interface Core {
    /** Takes a piece of the file and returns how many bytes it used; the rest comes again. */
    fun feed(piece: ByteArray, len: Int, last: Boolean): Int
    fun house(text: String): Boolean
    fun ask(what: Int, a: Int = 0, b: Int = 0, text: String = ""): IntArray
    fun text(what: Int, id: Int = 0): String
    /** Makes the small guide: open, then the pieces of each file with [guideNext] between two files, then take. What ended in the last pastS seconds is kept too. */
    fun guideOpen(nowS: Long, pastS: Long)
    fun guideFeed(piece: ByteArray, len: Int, last: Boolean): Int
    fun guideNext()
    /** Empty when there is nothing to show, null when it would be too big. */
    fun guideTake(): ByteArray?
    /** Takes a small guide for its answers; a bad one changes nothing. */
    fun guide(bytes: ByteArray): Boolean
    fun close()
}

/** What can be asked, numbered as in tv/lib.blood. */
object Ask { const val GROUPS = 0; const val ITEMS = 1; const val CONTINUE = 2; const val MINE = 3; const val RECENT = 4; const val ARRIVED = 5; const val SEASONS = 6
    const val EPISODES = 7; const val SEARCH = 8; const val PLAYS = 9; const val ABOUT = 10; const val ALL_GROUPS = 11; const val NEXT_UP = 12; const val GROUP = 13; const val COUNT = 14; const val SHOWCASE = 15
    /** a = entry, or its key as the text, b = Unix seconds: from, to, from, to of what is on and of what follows, 0 where nothing is known. The titles are then [Text.ON] and [Text.NEXT]. */
    const val ON = 16
    /** The channel with the number a. */
    const val NUMBERED = 17
    /** Entry a from second b to the second in the text: from, to, from, to …; [Text.DAY] has "title TAB about" by line. */
    const val BETWEEN = 18
    /** Entry a, a programme that began at second b; the text: its end, now, minutes east of UTC, the address. [Text.PAST_URL] is there when the answer is not empty. */
    const val PAST = 19
    /** [1] when the newest episodes come first. */
    const val NEWEST = 20 }
object Text { const val TITLE = 0; const val KEY = 1; const val LIST_KEY = 2; const val GROUP = 3; const val EPISODE = 4; const val KEPT_KEYS = 5; const val PLAY_KEYS = 6; const val NEWS = 7; const val BILLING = 8
    const val ON = 9; const val NEXT = 10; const val GUIDE_URLS = 11; const val HEADERS = 12; const val ABOUT_IT = 13; const val DAY = 14; const val PAST_URL = 15
    /** When the subscription ends by the list's own word, in seconds; empty when it does not say. */
    const val ENDS = 16 }

/** Its functions are in tv/native/bridge.c. They throw when Blood gave up; nothing more can be asked then. */
object Native {
    init { System.loadLibrary("tvlist") }
    external fun open(): Long
    external fun close(h: Long)
    external fun feed(h: Long, piece: ByteArray, len: Int, last: Boolean): Int
    external fun house(h: Long, text: ByteArray): Boolean
    external fun ask(h: Long, what: Int, a: Int, b: Int, text: ByteArray): IntArray
    external fun text(h: Long, what: Int, id: Int): ByteArray
    external fun account(h: Long, text: ByteArray): ByteArray
    external fun endsUrl(h: Long, address: ByteArray): ByteArray
    external fun endsIn(h: Long, answer: ByteArray): Long
    external fun coversUrl(h: Long, address: ByteArray): ByteArray
    external fun covers(h: Long, answer: ByteArray, len: Int): ByteArray
    external fun countFeed(h: Long, piece: ByteArray, len: Int, last: Boolean): Int
    external fun countEnd(h: Long, before: Long, sized: Boolean): IntArray
    external fun guideOpen(h: Long, nowS: Long, pastS: Long)
    external fun guideFeed(h: Long, piece: ByteArray, len: Int, last: Boolean): Int
    external fun guideNext(h: Long)
    external fun guideTake(h: Long): ByteArray?
    external fun guide(h: Long, bytes: ByteArray): Boolean
}

class BloodCore : Core {
    private val h = Native.open()
    override fun feed(piece: ByteArray, len: Int, last: Boolean) = Native.feed(h, piece, len, last)
    override fun house(text: String) = Native.house(h, text.toByteArray())
    override fun ask(what: Int, a: Int, b: Int, text: String) = Native.ask(h, what, a, b, text.toByteArray())
    override fun text(what: Int, id: Int) = String(Native.text(h, what, id))
    override fun guideOpen(nowS: Long, pastS: Long) = Native.guideOpen(h, nowS, pastS)
    override fun guideFeed(piece: ByteArray, len: Int, last: Boolean) = Native.guideFeed(h, piece, len, last)
    override fun guideNext() = Native.guideNext(h)
    override fun guideTake(): ByteArray? = Native.guideTake(h)
    override fun guide(bytes: ByteArray) = Native.guide(h, bytes)
    override fun close() = Native.close(h)
}

/** Counts the entries of a list and judges it by the phones' rules, without keeping it. */
class Judge : java.io.Closeable {
    enum class Verdict { TAKE, ASK, EMPTY, NOT_A_LIST, CUT }
    private val h = Native.open()
    fun read(list: InputStream) = pour(list, 512 * 1024) { b, n, last -> Native.countFeed(h, b, n, last) }
    /** [before]: the entries of the list in use. [sized]: the sender told how long the list is. */
    fun end(before: Int, sized: Boolean): Pair<Int, Verdict> { val (n, v) = Native.countEnd(h, before.toLong(), sized); return n to Verdict.entries[v] }
    override fun close() = Native.close(h)
}

/** The addresses of the list and of the guide for an account, or null when it cannot be one. They are never logged. */
fun accountOf(server: String, user: String, password: String): Pair<String, String>? {
    val h = Native.open()
    try {
        val two = String(Native.account(h, listOf(server, user, password).joinToString("\n") { it.replace("\n", "") }.toByteArray())).split('\n')
        return if (two.size == 2) two[0] to two[1] else null
    } catch (_: IllegalStateException) { return null } finally { Native.close(h) }
}

/** Where the account behind a list's address says when it ends; empty for any other address. Never logged. */
fun endsUrl(address: String): String {
    val h = Native.open()
    try { return String(Native.endsUrl(h, address.toByteArray())) } catch (_: IllegalStateException) { return "" } finally { Native.close(h) }
}
/** The end by its answer in seconds, 0 without one; -1 when it says nothing, -2 when the account is refused. */
fun endsIn(from: InputStream): Long {
    val all = ByteArray(1 shl 16); var n = 0
    while (n < all.size) { val r = from.read(all, n, all.size - n); if (r < 0) break; n += r }
    if (n == all.size) return -1
    val h = Native.open()
    try { return Native.endsIn(h, all.copyOf(n)) } catch (_: IllegalStateException) { return -1 } finally { Native.close(h) }
}

/** Where the same account tells about its series; empty for any other address. */
fun coversUrl(address: String): String {
    val h = Native.open()
    try { return String(Native.coversUrl(h, address.toByteArray())) } catch (_: IllegalStateException) { return "" } finally { Native.close(h) }
}
/** Its answer as lines to write behind the list; empty when it is no good. */
fun coverLines(answer: ByteArray): ByteArray {
    if (answer.isEmpty() || answer.size > 16 shl 20) return ByteArray(0)
    val h = Native.open()
    try { return Native.covers(h, answer, answer.size) } catch (_: IllegalStateException) { return ByteArray(0) } finally { Native.close(h) }
}

/** The small guide out of the files, in the order of their rank. */
fun smallGuide(files: List<File>, core: Core, nowS: Long, pastS: Long = 0): ByteArray? {
    core.guideOpen(nowS, pastS)
    files.forEachIndexed { i, f -> if (i > 0) core.guideNext(); unpacked(f).use { pour(it, 512 * 1024, core::guideFeed) } }
    return core.guideTake()
}

/** Gives a whole file to [core], piece by piece. */
fun pour(from: InputStream, core: Core, size: Int = 512 * 1024) = pour(from, size, core::feed)
private fun pour(from: InputStream, size: Int, feed: (ByteArray, Int, Boolean) -> Int) {
    var b = ByteArray(size); var have = 0
    while (true) {
        val n = from.read(b, have, b.size - have)
        if (n < 0) { feed(b, have, true); return }
        have += n
        if (have < b.size) continue
        val used = feed(b, have, false)
        b.copyInto(b, 0, used, have); have -= used
        if (have == b.size) b = b.copyOf(b.size * 2) // a line longer than a piece
    }
}

/** What the box keeps for all devices, as tv/lib.blood reads it. */
fun household(shared: JSONObject, places: List<Entry>, arrived: List<String>): String = JSONObject()
    .put("fav", shared.getJSONArray("fav")).put("recent", shared.getJSONArray("recent")).put("hidden", shared.getJSONArray("hidden")).put("picks", shared.optJSONArray("picks") ?: JSONArray()).put("arrived", JSONArray(arrived))
    .put("places", JSONArray(places.map { JSONObject().put("key", it.key).put("pos", it.pos).put("dur", it.dur).put("at", it.at) })).toString()

/** What a channel shows, in Unix seconds, and what the present one is about. Without a programme at the moment [title] is empty; without a next one [next] is. */
class OnAir(val title: String, val from: Long, val to: Long, val next: String, val nextFrom: Long, val about: String = "") {
    /** Whether something else is on by now. */
    fun over(nowS: Long) = nowS >= if (to > 0) to else nextFrom

    companion object {
        fun of(core: Core, key: String, nowS: Long): OnAir? {
            val a = core.ask(Ask.ON, 0, nowS.toInt(), key).map { it.toLong() and 0xFFFFFFFFL }
            if (a.size < 4 || a[1] == 0L && a[2] == 0L) return null
            return OnAir(core.text(Text.ON), a[0], a[1], core.text(Text.NEXT), a[2], core.text(Text.ABOUT_IT).trim())
        }
    }
}

/** One programme of a channel, in Unix seconds. Without a [title] nothing is known of that time. */
class Slot(val from: Long, val to: Long, val title: String, val about: String)

/** The programmes of the channel [rec] between two moments. */
fun day(core: Core, rec: Int, fromS: Long, toS: Long): List<Slot> {
    val a = core.ask(Ask.BETWEEN, rec, fromS.toInt(), "$toS"); if (a.isEmpty()) return emptyList()
    val said = core.text(Text.DAY).split('\n'); fun at(i: Int) = a[i].toLong() and 0xFFFFFFFFL
    return List(a.size / 2) { i -> val s = said.getOrElse(i) { "" }; Slot(at(2 * i), at(2 * i + 1), s.substringBefore('\t'), s.substringAfter('\t', "").trim()) }
}

/** Whether any channel of the list can be watched after the hour: only then the guide keeps the past. */
fun keepsPast(core: Core) = core.ask(Ask.COUNT).getOrElse(2) { 0 } != 0

/** A programme of the channel [rec] that is over, to be watched as a film; null when it is not there any more. [own] is the channel's address with
 *  its headers, [east] how many minutes the clock here is ahead of UTC. The key is that of the phones (phone/app/past.blood). */
fun again(core: Core, rec: Int, s: Slot, nowS: Long, east: Int, own: String): Item? =
    if (core.ask(Ask.PAST, rec, s.from.toInt(), "${s.to} $nowS $east $own").isEmpty()) null
    else Item("past:${s.from}-${s.to}:${core.text(Text.KEY, rec)}", s.title, core.text(Text.TITLE, rec), core.text(Text.PAST_URL), false)

/** Whether the list gives its channels numbers. Goes through all of them when it does not. */
fun numbered(core: Core) = core.ask(Ask.ALL_GROUPS, LIVE).any { g -> core.ask(Ask.ITEMS, g).any { core.ask(Ask.ABOUT, it).getOrElse(14) { 0 } != 0 } }

const val LIVE = 0; const val FILM = 1; const val SHOW = 2

/** An entry as the screens show it. [own] is what an episode's name says besides its number; [number] is -1 without one, [channel] 0; [days] is how long a channel's programmes can be watched again; places are in seconds. */
class Card(
    val rec: Int, val kind: Int, val group: Int, val title: String, val own: String, val urlAt: Int, val urlLen: Int, val logoAt: Int, val logoLen: Int,
    val season: Int, val number: Int, val episodes: Int, val year: Int, val pos: Int, val dur: Int, val done: Boolean, val mine: Boolean, val channel: Int = 0, val days: Int = 0, val coverAt: Int = 0, val coverLen: Int = 0,
) {
    /** Its name in a row, a channel's number before it. */
    val label = if (channel > 0) "$channel  $title" else title
    val episode get() = if (number < 0) own.ifEmpty { title } else if (own.isEmpty()) Said.say("episode_n", "$number") else "$number. $own"
    /** The second line while it plays, in the words of the phones. */
    fun under(group: String) = if (kind != SHOW) group else if (season > 0) Said.say("season_and", "$season", episode) else episode

    companion object {
        /** Null for a number that is not in the list. */
        fun of(core: Core, rec: Int): Card? {
            val a = core.ask(Ask.ABOUT, rec); if (a.size < 14) return null
            return Card(rec, a[0], a[1], core.text(Text.TITLE, rec), if (a[0] == SHOW) core.text(Text.EPISODE, rec) else "", a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11], a[12] == 1, a[13] == 1, a.getOrElse(14) { 0 }, a.getOrElse(15) { 0 }, a.getOrElse(16) { 0 }, a.getOrElse(17) { 0 })
        }
    }
}
