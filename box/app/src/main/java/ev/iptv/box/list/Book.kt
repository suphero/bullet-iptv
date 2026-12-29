package ev.iptv.box.list

import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.concurrent.Executor

/** An entry with the address of its picture. */
class Tile(val card: Card, val logo: String?)

/**
 * The list on the TV. Blood works on the [own] thread; everything else, and every answer, is on the screen's.
 * While a new list is read the old one can still be used; answers about an old list never arrive.
 */
class Book(private val make: () -> Core, private val own: Executor, private val main: (() -> Unit) -> Unit) {
    enum class State { NONE, READING, READY, BROKEN }
    var state = State.NONE; private set
    /** Another list is there, or the household's data changed: ask again. */
    var onChange: (newList: Boolean) -> Unit = {}
    var onTiles: () -> Unit = {}
    /** The keys of what a new list brought. */
    var onNews: (List<String>) -> Unit = {}
    /** The guide addresses that a list names itself; they may hold the subscription. */
    var onGuides: (List<String>) -> Unit = {}
    private var turn = 0
    // Only on the own thread.
    private var core: Core? = null
    private var guide: File? = null
    private var file: RandomAccessFile? = null

    private val tiles = object : LinkedHashMap<Int, Tile>(256, .75f, true) { override fun removeEldestEntry(e: Map.Entry<Int, Tile>) = size > 4000 }
    private val wanted = LinkedHashSet<Int>()
    private var asked = false

    /** Null when there is no list. */
    fun read(from: File?, house: String) {
        if (state != State.READY) state = if (from == null) State.NONE else State.READING
        own.execute {
            val t0 = System.nanoTime()
            var news = ""; var guides = ""
            val ok = from != null && try {
                val raf = RandomAccessFile(from, "r")
                val c = core ?: make().also { core = it; show(it) }
                FileInputStream(from).use { pour(it, c) }
                file?.close(); file = raf
                c.house(house); news = c.text(Text.NEWS); guides = c.text(Text.GUIDE_URLS)
                Log.i("BOX", "list ready in ${(System.nanoTime() - t0) / 1_000_000} ms, ${c.ask(Ask.COUNT)[0]} entries")
                true
            } catch (e: Exception) { broken(e); false }
            main {
                turn++; tiles.clear(); wanted.clear(); asked = false
                state = if (ok) State.READY else if (from == null) State.NONE else State.BROKEN
                if (news.isNotEmpty()) onNews(news.trim().split('\n'))
                if (ok) onGuides(guides.trim().split('\n').filter { it.isNotEmpty() })
                onChange(true)
            }
        }
    }

    /** Another programme guide. */
    fun guide(from: File) {
        own.execute {
            guide = from
            val ok = try { core?.let(::show); true } catch (e: Exception) { broken(e); false }
            if (ok) main { if (state == State.READY) onChange(false) }
        }
    }
    private fun show(c: Core) { val b = try { guide?.readBytes() } catch (_: java.io.IOException) { null }; if (b != null) c.guide(b) }

    fun house(text: String) {
        if (state != State.READY) return
        val t = turn
        own.execute {
            try { core?.house(text) } catch (e: Exception) { broken(e) }
            main { if (t == turn) { tiles.clear(); onChange(false) } }
        }
    }

    /** What the channel with this key shows; null when the guide does not know. */
    fun onAir(key: String, nowS: Long = System.currentTimeMillis() / 1000, then: (OnAir?) -> Unit) = ask({ OnAir.of(it, key, nowS) }, then)

    fun <T> ask(work: (Core) -> T, then: (T) -> Unit) {
        val t = turn
        own.execute {
            val c = core ?: return@execute
            val r = try { work(c) } catch (e: Exception) { broken(e); return@execute }
            main { if (t == turn) then(r) }
        }
    }

    /** What is known of an entry; null until it is, and then [onTiles] tells. Ask only for what is in sight. */
    fun tile(rec: Int): Tile? {
        tiles[rec]?.let { return it }
        wanted += rec
        if (!asked) { asked = true; main(::fetch) }
        return null
    }
    private fun fetch() {
        val now = wanted.toIntArray(); wanted.clear()
        val t = turn
        own.execute {
            val c = core
            val got = if (c == null) emptyList() else try { now.asList().mapNotNull { r -> Card.of(c, r)?.let { Tile(it, address(it.logoAt, it.logoLen)) } } } catch (e: Exception) { broken(e); emptyList() }
            main { if (t == turn) { asked = false; for (x in got) tiles[x.card.rec] = x; onTiles() } }
        }
    }

    /** A piece of the list file. Only inside [ask]. The addresses hold the subscription: they are never logged. */
    fun address(at: Int, len: Int): String? {
        val f = file ?: return null; if (len !in 1..8000) return null
        return try { val b = ByteArray(len); f.seek(at.toLong() and 0xFFFFFFFFL); f.readFully(b); String(b) } catch (_: java.io.IOException) { null }
    }

    private fun broken(e: Exception) {
        Log.w("BOX", "list part: ${e.javaClass.simpleName}")
        try { core?.close() } catch (_: Exception) {}
        core = null
        main { turn++; tiles.clear(); state = State.BROKEN; onChange(true) }
    }
}
