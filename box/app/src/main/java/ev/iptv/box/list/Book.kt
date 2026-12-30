package ev.iptv.box.list

import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.concurrent.Executor

/** An entry with the address of its picture, and of what stands for it on an upright card: the cover of its series when there is one. */
class Tile(val card: Card, val logo: String?, val poster: String? = logo)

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
    /** The guide addresses that a list names itself, which may hold the subscription, and whether channels of it can be watched after the hour. */
    var onGuides: (List<String>, past: Boolean) -> Unit = { _, _ -> }
    /** When the subscription ends by the list's own word, in seconds; 0 when it does not say. */
    var ends = 0L; private set
    /** There is a programme guide to show. */
    var guided = false; private set
    /** Whether the list has channel numbers; null until somebody wanted to know. */
    private var numbered: Boolean? = null
    private var turn = 0
    /** Grows with [other]: what was read before is not heard any more. */
    private var era = 0
    // Only on the own thread.
    private var core: Core? = null
    private var guide: File? = null
    private var shown = false
    private var file: RandomAccessFile? = null

    private val tiles = object : LinkedHashMap<Int, Tile>(256, .75f, true) { override fun removeEldestEntry(e: Map.Entry<Int, Tile>) = size > 4000 }
    private val wanted = LinkedHashSet<Int>()
    private var asked = false

    /** Null when there is no list. */
    fun read(from: File?, house: String) {
        if (state != State.READY) state = if (from == null) State.NONE else State.READING
        val e0 = era
        own.execute {
            val t0 = System.nanoTime()
            var news = ""; var guides = ""; var past = false; var said = 0L
            val ok = from != null && try {
                val raf = RandomAccessFile(from, "r")
                val c = core ?: make().also { core = it; show(it) }
                FileInputStream(from).use { pour(it, c) }
                file?.close(); file = raf
                c.house(house); news = c.text(Text.NEWS); guides = c.text(Text.GUIDE_URLS); said = c.text(Text.ENDS).toLongOrNull() ?: 0; past = keepsPast(c)
                Log.i("BOX", "list ready in ${(System.nanoTime() - t0) / 1_000_000} ms, ${c.ask(Ask.COUNT)[0]} entries")
                true
            } catch (e: Exception) { broken(e); false }
            val has = ok && shown
            main {
                if (e0 != era) return@main
                turn++; tiles.clear(); wanted.clear(); asked = false; numbered = null; guided = has; ends = said
                state = if (ok) State.READY else if (from == null) State.NONE else State.BROKEN
                if (news.isNotEmpty()) onNews(news.trim().split('\n'))
                if (ok) onGuides(guides.trim().split('\n').filter { it.isNotEmpty() }, past)
                onChange(true)
            }
        }
    }

    /** Another list comes into use; [read] follows. The old one goes first: that needs less memory, nothing counts as new, and its guide belongs to it. */
    fun other() {
        era++; turn++; tiles.clear(); wanted.clear(); asked = false; numbered = null; guided = false; state = State.READING
        own.execute { try { core?.close() } catch (_: Exception) {}; core = null; guide = null; shown = false; file?.close(); file = null }
        onChange(true)
    }
    /** Another programme guide. */
    fun guide(from: File) {
        val e0 = era
        own.execute {
            guide = from
            val ok = try { core?.let(::show); true } catch (e: Exception) { broken(e); false }
            val has = shown
            if (ok) main { if (e0 == era && state == State.READY) { guided = has; onChange(false) } }
        }
    }
    private fun show(c: Core) { val b = try { guide?.readBytes() } catch (_: java.io.IOException) { null }; if (b != null && c.guide(b)) shown = true }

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

    /** Whether the list gives numbers to its channels; the first answer to a list may take a moment. */
    fun numbered(then: (Boolean) -> Unit) { numbered?.let(then) ?: ask({ numbered(it) }) { numbered = it; then(it) } }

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
            val got = if (c == null) emptyList() else try { now.asList().mapNotNull { r -> Card.of(c, r)?.let { val own = address(it.logoAt, it.logoLen); Tile(it, own, address(it.coverAt, it.coverLen) ?: own) } } } catch (e: Exception) { broken(e); emptyList() }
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
        core = null; shown = false
        main { turn++; tiles.clear(); guided = false; state = State.BROKEN; onChange(true) }
    }
}
