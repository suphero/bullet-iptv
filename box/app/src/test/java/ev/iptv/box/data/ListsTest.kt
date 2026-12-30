package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ListsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val texts = HashMap<String, String>(); private var full = false
    private inner class Mem(val name: String) : Store { override fun read() = texts[name] ?: ""; override fun write(text: String) { if (full) throw IOException("full"); if (text.isEmpty()) texts.remove(name) else texts[name] = text } }
    private val hour = 3_600_000L; private var t = 1_000 * hour; private var playing = false; private var free = Long.MAX_VALUE
    /** Everything that was asked of a provider, and what waits for an answer. */
    private val asked = ArrayList<String>(); private val open = LinkedHashMap<String, (String?) -> Unit>(); private var sent = 0; private val used = ArrayList<Int>()
    private fun text(n: Int, salt: String = "") = ("#EXTM3U\n" + (1..n).joinToString("") { "#EXTINF:-1,F$it$salt\nhttp://h/$it\n" }).toByteArray()
    private fun ListFile.give(n: Int, salt: String = "") = text(n, salt).let { take(it.inputStream(), it.size.toLong(), null) }
    private fun tail(id: Int) = if (id == 1) "" else "-$id"
    private fun start(): Lists {
        open.clear(); lateinit var l: Lists
        fun fetch(url: String, done: (String?) -> Unit): () -> Unit { asked += url; assertTrue("two at once", open.isEmpty()); open[url] = done; return { open.remove(url)?.invoke("stopped") } }
        l = Lists(Mem("lists"), { playing }, { free }, { id -> for (d in listOf("list", "guide")) File(tmp.root, d + tail(id)).deleteRecursively(); for (n in listOf("renewal", "guide", "address", "own-guide")) texts.remove(n + tail(id)) }, { "List $it" }, later = { ms, f -> timers += t + ms to f }, make = { id ->
            val f = ListFile(File(tmp.root, "list" + tail(id))); val g = GuideFile(File(tmp.root, "guide" + tail(id))) { it.first().readBytes() }
            val r = Renewal(Mem("renewal" + tail(id)), Mem("address" + tail(id)), { t }, { playing }, { u, d -> fetch(u) { why -> d(why); l.landed(id, why) } }, wait = { l.busyBeside(id, false) }, moved = { l.part(id)?.guide?.give("") }) { }
            val gd = GuideDesk(g, Mem("guide" + tail(id)), Mem("guide-address"), { t }, { playing }, { l.busyBeside(id, true) }, { u, d -> fetch(u.joinToString()) { d(it) } }, more = { l.now.guideMore }, given = Mem("own-guide" + tail(id))) { }
            Lists.Parts(f, r, g, gd, ListDesk(f, r) { })
        }, changed = { sent++ }, used = { used += l.use }); return l
    }
    private val timers = ArrayList<Pair<Long, () -> Unit>>()
    private fun pass(ms: Long) { t += ms; val due = timers.filter { it.first <= t }; timers -= due.toSet(); due.forEach { it.second() } }
    private fun Lists.say(text: String) = answer(JSONObject(text))!!
    private fun Lists.why(text: String) = say(text).let { if (it.getString("t") == "ok") "ok" else it.getString("why") }
    private fun Lists.plus(name: String, url: String) = say("""{"t":"lists_add","name":"$name","url":"$url"}""")
    private fun Lists.all() = say("""{"t":"lists"}""").getJSONArray("lists").let { a -> List(a.length()) { a.getJSONObject(it) } }
    private fun Lists.at(id: Int) = part(id)!!
    private fun end(l: Lists, id: Int, n: Int = 10) { l.at(id).list.give(n, "of $id"); finish(null) }
    private fun finish(why: String?) { val k = open.keys.single(); open.remove(k)!!(why) }
    /** A box as it was before there were several lists. */
    private fun before(): Lists { ListFile(File(tmp.root, "list")).give(100); texts["address"] = "http://h/one"; texts["renewal"] = """{"every":24,"last":$t,"tried":$t,"why":""}"""; return start() }

    @Test fun aBoxThatIsUpdatedHasItsListAsTheFirst() {
        val l = before(); assertEquals(1, l.use); val x = l.all().single(); assertEquals(1, x.getInt("id")); assertEquals("List 1", x.getString("name")); assertEquals(100, x.getInt("count")); assertTrue(x.getBoolean("has_url")); assertEquals(t, x.getLong("last"))
        l.beat(); assertTrue(asked.isEmpty()); assertEquals(1, l.now.list.meta.version + l.now.more); assertNull(texts["lists"]) // nothing was moved, so nothing can be lost
    }
    @Test fun aNewOneIsInUseOnceItHasArrived() {
        val l = before(); val r = l.plus("Two", "http://h/two"); assertEquals("ok", r.getString("t")); assertEquals(2, r.getInt("id")); assertEquals(listOf("http://h/two"), asked)
        assertEquals(1, l.use); assertEquals(2, l.say("""{"t":"lists"}""").getInt("next")); assertEquals(0, l.all()[1].getInt("count"))
        val was = l.now.list.meta.version + l.now.more; end(l, 2); assertEquals(2, l.use); assertEquals(listOf(2), used); assertFalse(l.say("""{"t":"lists"}""").has("next")); assertEquals(was + 1, l.now.list.meta.version + l.now.more)
        assertEquals(10, l.now.list.meta.count); assertEquals(listOf(100, 10), l.all().map { it.getInt("count") })
        val n = start(); assertEquals(2, n.use); assertEquals("Two", n.all()[1].getString("name")); assertEquals(was + 1, n.now.list.meta.version + n.now.more)
    }
    @Test fun oneThatDoesNotArriveChangesNothing() {
        val l = before(); l.plus("Two", "http://h/two"); finish("refused"); assertEquals(1, l.use); assertFalse(l.say("""{"t":"lists"}""").has("next")); assertEquals("refused", l.all()[1].getString("why"))
        t += 5 * hour; l.beat(); assertEquals(1, asked.size) // only when a person asks again
        assertEquals("ok", l.why("""{"t":"lists_use","id":2}""")); assertEquals(2, asked.size); end(l, 2); assertEquals(2, l.use)
    }
    @Test fun goingBackAndForthAsksNobody() {
        val l = before(); l.plus("Two", "http://h/two"); end(l, 2); asked.clear(); val v = ArrayList<Int>()
        repeat(6) { assertEquals("ok", l.why("""{"t":"lists_use","id":${it % 2 + 1}}""")); l.beat(); t += 60_000; v += l.now.list.meta.version + l.now.more }
        assertTrue(asked.isEmpty()); assertEquals(v.sorted().distinct(), v)
        t += 25 * hour; l.beat(); assertEquals(listOf("http://h/two"), asked); finish("io") // only the one in use
        l.why("""{"t":"lists_use","id":1}"""); assertEquals(listOf("http://h/two", "http://h/one"), asked); finish("io")
        repeat(6) { l.why("""{"t":"lists_use","id":${it % 2 + 1}}"""); l.beat() }; assertEquals(2, asked.size)
        t += hour; l.why("""{"t":"lists_use","id":1}"""); assertEquals(3, asked.size)
    }
    @Test fun changingStopsWhatIsBeingFetched() {
        val l = before(); l.plus("Two", "http://h/two"); end(l, 2); assertNull(l.at(2).renewal.refresh()); assertEquals(1, open.size)
        l.why("""{"t":"lists_use","id":1}"""); assertTrue(open.isEmpty()); l.beat(); assertTrue(open.isEmpty())
    }
    @Test fun whilePlayingNothingChanges() {
        val l = before(); l.plus("Two", "http://h/two"); end(l, 2); playing = true; assertEquals("playing", l.why("""{"t":"lists_use","id":1}""")); assertEquals(2, l.use)
        asked.clear(); assertEquals("ok", l.plus("Three", "http://h/three").getString("t")); assertTrue(asked.isEmpty()); playing = false; l.beat(); assertEquals(listOf("http://h/three"), asked)
        playing = true; end(l, 3); assertEquals(2, l.use); playing = false; l.beat(); assertEquals(3, l.use) // it came at the moment a stream began
    }
    @Test fun aWaitingOneSurvivesARestart() { val l = before(); playing = true; l.plus("Two", "http://h/two"); playing = false; val n = start(); assertEquals(1, n.use); n.beat(); assertEquals(listOf("http://h/two"), asked); end(n, 2); assertEquals(2, n.use) }
    @Test fun reasonsForNo() {
        val l = before(); for ((n, u) in listOf("" to "http://h/x", "  " to "http://h/x", "x".repeat(41) to "http://h/x", "A" to "h/x", "A" to "")) assertEquals("bad", l.plus(n, u).getString("why"))
        assertEquals("none", l.why("""{"t":"lists_use","id":7}""")); assertEquals("none", l.why("""{"t":"lists_drop","id":7}""")); assertEquals("none", l.why("""{"t":"lists_name","id":7,"name":"x"}""")); assertEquals("used", l.why("""{"t":"lists_drop","id":1}"""))
        assertEquals("bad", l.why("""{"t":"lists_name","id":1,"name":""}""")); assertEquals("ok", l.why("""{"t":"lists_name","id":1,"name":" Home "}""")); assertEquals("Home", l.all()[0].getString("name")); assertNull(l.answer(JSONObject("""{"t":"list_info"}""")))
        for (i in 2..5) assertEquals(i, l.plus("L$i", "http://h/$i").getInt("id")); assertEquals("full", l.plus("L6", "http://h/6").getString("why")); assertEquals(5, l.all().size)
        l.why("""{"t":"lists_drop","id":3}"""); assertEquals(6, l.plus("L6", "http://h/6").getInt("id")) // a number is never used again
        full = true; l.why("""{"t":"lists_drop","id":4}"""); assertEquals("failed", l.plus("L7", "http://h/7").getString("why"))
    }
    @Test fun whatIsDroppedIsGone() {
        val l = before(); l.plus("Two", "http://h/two"); end(l, 2); l.why("""{"t":"lists_use","id":1}"""); assertEquals("ok", l.why("""{"t":"lists_drop","id":2}"""))
        assertFalse(File(tmp.root, "list-2").exists()); assertFalse(File(tmp.root, "guide-2").exists()); assertNull(texts["address-2"]); assertEquals(1, l.all().size)
        texts["address-2"] = "left"; start(); assertNull(texts["address-2"]) // the power went in the middle
        l.plus("Three", "http://h/three"); l.why("""{"t":"lists_drop","id":3}"""); assertTrue(open.isEmpty()); assertFalse(l.say("""{"t":"lists"}""").has("next"))
    }
    @Test fun aNewBoxGetsItsFirst() {
        val l = start(); assertTrue(l.all().isEmpty()); assertEquals(1, l.plus("One", "http://h/one").getInt("id")); assertEquals(1, l.all().size); assertEquals(1, l.say("""{"t":"lists"}""").getInt("next")); end(l, 1); assertEquals(1, l.use); assertEquals(1, l.now.list.meta.version + l.now.more); assertFalse(l.say("""{"t":"lists"}""").has("next"))
    }
    @Test fun aPhoneGivesANewOne() {
        val l = before(); val (f, no) = l.receive("Two"); assertNull(no); assertEquals("busy", l.receive("Three").second); assertEquals(1, l.all().size); assertEquals(ListFile.Outcome.TAKEN, f!!.give(20)); l.received(f, true); assertEquals(2, l.use); assertEquals("Two", l.all()[1].getString("name")); assertFalse(l.all()[1].getBoolean("has_url"))
        val g = l.receive("Three").first!!; l.received(g, false); assertEquals(2, l.all().size); assertFalse(File(tmp.root, "list-3").exists()); assertEquals("bad", l.receive("").second)
        playing = true; val h = l.receive("Four").first!!; h.give(5); l.received(h, true); assertEquals(2, l.use); playing = false; l.beat(); assertEquals(5, l.now.list.meta.count)
        l.why("""{"t":"lists_use","id":2}"""); l.at(2).list.clear(); assertEquals("ok", l.why("""{"t":"lists_use","id":1}""")); assertEquals("none", l.why("""{"t":"lists_use","id":2}""")) // neither a file nor an address
    }
    @Test fun aShortListIsJudgedAgainstItsOwnLastOne() { val l = before(); l.plus("Two", "http://h/two"); end(l, 2, 5); assertEquals(5, l.now.list.meta.count); assertNull(l.now.list.asked); assertEquals(ListFile.Outcome.ASK, l.at(1).list.give(5)) }
    @Test fun withLittleSpaceTheFilesThatWaitGo() {
        val l = before(); l.plus("Two", "http://h/two"); end(l, 2); t += hour; l.plus("Three", "http://h/three"); end(l, 3); assertEquals(listOf(100, 10, 10), l.all().map { it.getInt("count") })
        free = 1000; l.beat(); assertEquals(listOf(0, 0, 10), l.all().map { it.getInt("count") }); assertTrue(l.all().all { it.getBoolean("has_url") }); assertEquals(3, l.use)
        asked.clear(); assertEquals("ok", l.why("""{"t":"lists_use","id":1}""")); assertEquals(listOf("http://h/one"), asked); assertEquals(3, l.use); end(l, 1); assertEquals(1, l.use)
    }
    @Test fun aGuideThatMadeRoomComesBack() {
        val l = before(); l.now.guide.enter("http://g/a"); l.now.guideFile.arrived("<tv></tv>".toByteArray().inputStream(), -1); assertNull(l.now.guideFile.finish()); finish(null); l.plus("Two", "http://h/two"); end(l, 2)
        t += 2 * hour; free = 1000; l.beat(); assertFalse(l.at(1).guideFile.there); l.why("""{"t":"lists_use","id":1}"""); end(l, 1); asked.clear(); l.now.guide.fromList(emptyList()); assertEquals(listOf("http://g/a"), asked)
    }
    /** An account has a guide of its own: it is of no use to the other lists. */
    @Test fun aGuideGivenWithAListIsOfThatListAlone() {
        val l = before(); l.now.guide.enter("http://g/common"); finish(null); asked.clear()
        assertEquals("bad", l.why("""{"t":"lists_add","name":"Two","url":"http://h/two","guide":"x"}""")); assertEquals(1, l.all().size)
        val r = l.say("""{"t":"lists_add","name":"Two","url":"http://h/two","guide":"http://g/two?p=secret"}"""); assertEquals("ok", r.getString("t")); end(l, 2)
        l.now.guide.fromList(emptyList()); l.beat(); assertEquals(listOf("http://h/two", "http://g/two?p=secret"), asked); finish(null); assertTrue(l.now.guide.ofList); assertEquals("http://g/common", texts["guide-address"])
        asked.clear(); l.now.guide.fromList(listOf("http://named/by-the-list")); l.beat(); assertTrue(asked.isEmpty()) // known before the list is read, so a start never goes from one to the other
        l.now.guide.beat(); for (m in listOf(l.say("""{"t":"lists"}"""), JSONObject(texts["lists"]!!))) assertFalse("secret" in m.toString())
        val n = start(); n.beat(); assertTrue(asked.isEmpty()); assertTrue(n.now.guide.ofList)
        n.why("""{"t":"lists_use","id":1}"""); n.now.guide.fromList(emptyList()); assertFalse(n.now.guide.ofList); assertTrue(asked.isEmpty())
        n.why("""{"t":"lists_drop","id":2}"""); assertNull(texts["own-guide-2"])
    }
    /** It came with the address, and may hold the same password. */
    @Test fun aGivenGuideGoesWithTheAddress() {
        val l = before(); fun two(): Int { val id = l.say("""{"t":"lists_add","name":"N","url":"http://h/n","guide":"http://g/n"}""").getInt("id"); end(l, id); assertNotNull(texts["own-guide-$id"]); return id }
        val a = two(); l.now.renewal.set(null, 12); l.now.renewal.set("http://h/n", 12); finish(null); assertNotNull(texts["own-guide-$a"]); l.now.renewal.set("http://h/other", 12); finish(null); assertNull(texts["own-guide-$a"])
        val b = two(); l.now.renewal.forget(); assertNull(texts["own-guide-$b"]); assertFalse(l.now.guide.ofList)
    }
    @Test fun aListWithoutAFileIsAskedForOnceAMinute() {
        val l = before(); l.plus("Two", "http://h/two"); finish("io"); asked.clear(); t += 10_000
        repeat(5) { assertEquals("ok", l.why("""{"t":"lists_use","id":2}""")); assertEquals("ok", l.why("""{"t":"lists_use","id":1}""")) }; l.why("""{"t":"lists_use","id":2}"""); assertTrue(asked.isEmpty()); assertEquals(2, l.say("""{"t":"lists"}""").getInt("next"))
        pass(49_000); assertTrue(asked.isEmpty()); pass(1_000); assertEquals(listOf("http://h/two"), asked); end(l, 2); assertEquals(2, l.use)
    }
    @Test fun theMinuteCountsOverARestartAndWhilePlaying() {
        val l = before(); l.plus("Two", "http://h/two"); finish("io"); asked.clear(); l.why("""{"t":"lists_use","id":2}"""); timers.clear()
        t += 20_000; val n = start(); n.beat(); assertTrue(asked.isEmpty()); playing = true; pass(40_000); assertTrue(asked.isEmpty()); playing = false; n.beat(); assertEquals(1, asked.size); finish("io")
        n.why("""{"t":"lists_use","id":2}"""); n.why("""{"t":"lists_use","id":1}"""); pass(120_000); start().beat(); assertEquals(1, asked.size) // chosen no more
    }
    @Test fun anEnteredGuideIsOfAllLists() {
        val l = before(); assertNull(l.now.guide.enter("http://g/a")); finish(null); l.plus("Two", "http://h/two"); end(l, 2); asked.clear(); l.now.guide.fromList(emptyList()); assertEquals(listOf("http://g/a"), asked); finish(null)
        assertNull(l.now.guide.enter("http://g/b")); finish(null); asked.clear(); l.why("""{"t":"lists_use","id":1}"""); l.now.guide.fromList(emptyList()); assertTrue(asked.isEmpty()); t += 25 * hour; l.now.guide.beat(); assertEquals(listOf("http://g/b"), asked); finish(null)
        l.now.guide.fromList(listOf("http://own/1")); finish(null); l.why("""{"t":"lists_use","id":2}"""); assertFalse(l.now.guide.ofList)
    }
    /** Names and addresses belong to the house. */
    @Test fun theAddressNeverComesBack() { val l = before(); val a = l.plus("Two", "http://h/get?u=secret"); for (m in listOf(a, l.say("""{"t":"lists"}"""))) assertFalse("secret" in m.toString()); assertFalse("secret" in (texts["lists"] ?: "")) }
}
