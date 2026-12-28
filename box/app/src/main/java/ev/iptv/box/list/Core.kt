package ev.iptv.box.list

import ev.iptv.box.Said
import ev.iptv.box.play.Entry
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
    fun close()
}

/** What can be asked, numbered as in tv/lib.blood. */
object Ask { const val GROUPS = 0; const val ITEMS = 1; const val CONTINUE = 2; const val MINE = 3; const val RECENT = 4; const val ARRIVED = 5; const val SEASONS = 6
    const val EPISODES = 7; const val SEARCH = 8; const val PLAYS = 9; const val ABOUT = 10; const val ALL_GROUPS = 11; const val NEXT_UP = 12; const val GROUP = 13; const val COUNT = 14; const val SHOWCASE = 15 }
object Text { const val TITLE = 0; const val KEY = 1; const val LIST_KEY = 2; const val GROUP = 3; const val EPISODE = 4; const val KEPT_KEYS = 5; const val PLAY_KEYS = 6; const val NEWS = 7; const val BILLING = 8 }

/** Its functions are in tv/native/bridge.c. They throw when Blood gave up; nothing more can be asked then. */
object Native {
    init { System.loadLibrary("tvlist") }
    external fun open(): Long
    external fun close(h: Long)
    external fun feed(h: Long, piece: ByteArray, len: Int, last: Boolean): Int
    external fun house(h: Long, text: ByteArray): Boolean
    external fun ask(h: Long, what: Int, a: Int, b: Int, text: ByteArray): IntArray
    external fun text(h: Long, what: Int, id: Int): ByteArray
}

class BloodCore : Core {
    private val h = Native.open()
    override fun feed(piece: ByteArray, len: Int, last: Boolean) = Native.feed(h, piece, len, last)
    override fun house(text: String) = Native.house(h, text.toByteArray())
    override fun ask(what: Int, a: Int, b: Int, text: String) = Native.ask(h, what, a, b, text.toByteArray())
    override fun text(what: Int, id: Int) = String(Native.text(h, what, id))
    override fun close() = Native.close(h)
}

/** Gives a whole file to [core], piece by piece. */
fun pour(from: InputStream, core: Core, size: Int = 512 * 1024) {
    var b = ByteArray(size); var have = 0
    while (true) {
        val n = from.read(b, have, b.size - have)
        if (n < 0) { core.feed(b, have, true); return }
        have += n
        if (have < b.size) continue
        val used = core.feed(b, have, false)
        b.copyInto(b, 0, used, have); have -= used
        if (have == b.size) b = b.copyOf(b.size * 2) // a line longer than a piece
    }
}

/** What the box keeps for all devices, as tv/lib.blood reads it. */
fun household(shared: JSONObject, places: List<Entry>, arrived: List<String>): String = JSONObject()
    .put("fav", shared.getJSONArray("fav")).put("recent", shared.getJSONArray("recent")).put("hidden", shared.getJSONArray("hidden")).put("arrived", JSONArray(arrived))
    .put("places", JSONArray(places.map { JSONObject().put("key", it.key).put("pos", it.pos).put("dur", it.dur).put("at", it.at) })).toString()

const val LIVE = 0; const val FILM = 1; const val SHOW = 2

/** An entry as the screens show it. [own] is what an episode's name says besides its number; [number] is -1 without one; places are in seconds. */
class Card(
    val rec: Int, val kind: Int, val group: Int, val title: String, val own: String, val urlAt: Int, val urlLen: Int, val logoAt: Int, val logoLen: Int,
    val season: Int, val number: Int, val episodes: Int, val year: Int, val pos: Int, val dur: Int, val done: Boolean, val mine: Boolean,
) {
    val episode get() = if (number < 0) own.ifEmpty { title } else if (own.isEmpty()) Said.say("episode_n", "$number") else "$number. $own"
    /** The second line while it plays, in the words of the phones. */
    fun under(group: String) = if (kind != SHOW) group else if (season > 0) Said.say("season_and", "$season", episode) else episode

    companion object {
        /** Null for a number that is not in the list. */
        fun of(core: Core, rec: Int): Card? {
            val a = core.ask(Ask.ABOUT, rec); if (a.size < 14) return null
            return Card(rec, a[0], a[1], core.text(Text.TITLE, rec), if (a[0] == SHOW) core.text(Text.EPISODE, rec) else "", a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11], a[12] == 1, a[13] == 1)
        }
    }
}
