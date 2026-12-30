package ev.iptv.box.list

import ev.iptv.box.Said
import ev.iptv.box.play.Entry
import java.io.ByteArrayInputStream
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class BookTest {
    @Before fun words() { Said.open { f -> File("../../phone/words/$f").takeIf { it.exists() }?.readText() }; Said.speak("en") }

    /** Uses the bytes up to the last line break, as the real one does. */
    private class Fake : Core {
        val got = StringBuilder(); var ended = 0; var closed = false
        override fun feed(piece: ByteArray, len: Int, last: Boolean): Int {
            val text = String(piece, 0, len, Charsets.ISO_8859_1); val used = if (last) len else text.lastIndexOf('\n') + 1
            got.append(text, 0, used); if (last) ended++
            return used
        }
        override fun house(text: String) = true
        /** The channel "c" has a programme, "gap" only a next one. */
        override fun ask(what: Int, a: Int, b: Int, text: String) = if (what == Ask.COUNT) intArrayOf(1) else if (what != Ask.ON) IntArray(0) else { on = text; when (text) { "c" -> intArrayOf(b - 60, b + 60, b + 60, b + 90); "gap" -> intArrayOf(0, 0, b + 60, b + 90); else -> IntArray(4) } }
        private var on = ""
        override fun text(what: Int, id: Int) = when (what) { Text.ON -> if (on == "c") "News" else ""; Text.NEXT -> "Film"; else -> "" }
        override fun guideOpen(nowS: Long, pastS: Long) { got.append("open $nowS $pastS;") }
        override fun guideFeed(piece: ByteArray, len: Int, last: Boolean): Int { got.append(String(piece, 0, len)); return len }
        override fun guideNext() { got.append(";next;") }
        override fun guideTake() = byteArrayOf(1)
        override fun guide(bytes: ByteArray) = true
        override fun close() { closed = true }
    }

    @Test fun a_file_arrives_whole_whatever_its_pieces() {
        for (size in listOf(0, 1, 9, 10, 11, 64, 1000)) {
            val text = (0 until size).joinToString("") { if (it % 7 == 6) "\n" else "x" }; val f = Fake()
            pour(ByteArrayInputStream(text.toByteArray()), f, 10)
            assertEquals("$size", text, f.got.toString()); assertEquals(1, f.ended)
        }
    }
    /** A line longer than a piece needs a larger piece. */
    @Test fun a_very_long_line() { val f = Fake(); val t = "y".repeat(95) + "\nz\n"; pour(ByteArrayInputStream(t.toByteArray()), f, 10); assertEquals(t, f.got.toString()) }

    @Test fun a_guide_from_two_files() {
        val f = Fake(); val a = File.createTempFile("one", "").apply { writeText("one"); deleteOnExit() }; val b = File.createTempFile("two", "").apply { writeText("two"); deleteOnExit() }
        assertEquals(1, smallGuide(listOf(a, b), f, 5)!!.size); assertEquals("open 5 0;one;next;two", f.got.toString())
        val g = Fake(); smallGuide(listOf(a), g, 5, 86_400); assertEquals("open 5 86400;one", g.got.toString())
    }

    /** The old one goes first: two lists do not fit into a small box, and what was read of it must not reach the new one. */
    @Test fun another_list_starts_afresh() {
        val made = ArrayList<Fake>(); val own = ArrayList<Runnable>(); val main = ArrayList<() -> Unit>(); val guides = ArrayList<Boolean>(); var news = 0; var changes = 0
        fun run() { while (own.isNotEmpty() || main.isNotEmpty()) { if (own.isNotEmpty()) own.removeAt(0).run() else main.removeAt(0)() } }
        val b = Book({ if (made.isNotEmpty()) assertTrue("two at once", made.last().closed); Fake().also { made += it } }, { own += it }) { main += it }
        b.onGuides = { _, p -> guides += p }; b.onNews = { news++ }; b.onChange = { changes++ }
        val one = File.createTempFile("one", "").apply { writeText("one\n"); deleteOnExit() }; val two = File.createTempFile("two", "").apply { writeText("two\n"); deleteOnExit() }
        b.guide(one); b.read(one, ""); run(); assertEquals(Book.State.READY, b.state); assertTrue(b.guided); assertEquals(1, guides.size)
        b.read(one, ""); while (own.isNotEmpty()) own.removeAt(0).run() // read, but the screen has not heard of it
        var old = 0; b.ask({ 1 }) { old++ }
        b.other(); assertEquals(Book.State.READING, b.state); assertFalse(b.guided); assertTrue(changes > 1); b.read(two, ""); run()
        assertEquals(0, old); assertEquals(2, guides.size); assertEquals(Book.State.READY, b.state); assertFalse(b.guided); assertEquals("two\n", made.last().got.toString()); assertEquals(2, made.size)
        b.other(); b.read(null, ""); run(); assertEquals(Book.State.NONE, b.state)
    }
    @Test fun what_is_on() {
        val f = Fake(); fun on(key: String) = OnAir.of(f, key, 1000)
        on("c")!!.run { assertEquals("News", title); assertEquals(940, from); assertEquals(1060, to); assertEquals("Film", next); assertEquals(1060, nextFrom); assertFalse(over(1059)); assertTrue(over(1060)) }
        on("gap")!!.run { assertEquals("", title); assertEquals("Film", next); assertFalse(over(1059)); assertTrue(over(1060)) }
        assertNull(on("other"))
    }

    @Test fun the_household_as_the_list_part_reads_it() {
        val shared = JSONObject("""{"t":"shared","rev":3,"fav":["b","a"],"recent":["c"],"hidden":[{"kind":1,"name":"G","on":true}]}""")
        val o = JSONObject(household(shared, listOf(Entry("k", 5, 10, 7, 1)), listOf("n")))
        assertEquals("""["b","a"]""", o.getJSONArray("fav").toString()); assertEquals("""["n"]""", o.getJSONArray("arrived").toString())
        o.getJSONArray("hidden").getJSONObject(0).run { assertEquals(1, getInt("kind")); assertEquals("G", getString("name")); assertTrue(getBoolean("on")) }
        o.getJSONArray("places").getJSONObject(0).run { assertEquals("k", getString("key")); assertEquals(5, getInt("pos")); assertEquals(10, getInt("dur")); assertEquals(7, getInt("at")) }
        assertEquals(setOf("fav", "recent", "arrived", "hidden", "picks", "places"), o.keys().asSequence().toSet())
    }

    private fun card(kind: Int, season: Int = 0, number: Int = -1, own: String = "") = Card(1, kind, 0, "Name", own, 0, 0, 0, 0, season, number, 1, 0, 0, 0, false, false)
    @Test fun what_stands_under_the_title() {
        assertEquals("Group", card(1).under("Group")); assertEquals("Season 2, Episode 3", card(2, 2, 3).under("Group"))
        assertEquals("Season 2, 3. Pilot", card(2, 2, 3, "Pilot").under("Group")); assertEquals("Episode 3", card(2, 0, 3).under("Group")); assertEquals("Pilot", card(2, 0, -1, "Pilot").under("Group"))
    }
}
