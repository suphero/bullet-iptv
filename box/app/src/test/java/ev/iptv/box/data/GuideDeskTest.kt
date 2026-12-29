package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuideDeskTest {
    @get:Rule val tmp = TemporaryFolder()
    private class Mem : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val hour = 3_600_000L; private var t = 1_000 * hour; private var playing = false; private var waits = false
    private val asked = ArrayList<List<String>>(); private var done: ((String?) -> Unit)? = null; private var stopped = 0
    private val sent = ArrayList<JSONObject>(); private val kept = Mem(); private val vault = Mem()
    private val file by lazy { GuideFile(tmp.root) { it.first().readBytes() } }
    private val desk by lazy { GuideDesk(file, kept, vault, { t }, { playing }, { waits }, { urls, f -> asked += urls; done = f; val s: () -> Unit = { stopped++ }; s }) { sent += it } }
    private fun say(text: String) = desk.answer(JSONObject(text))!!
    private fun urls(vararg u: String) = say(JSONObject().put("t", "guide_urls").put("urls", org.json.JSONArray(u.toList())).toString())
    private fun end(why: String?) { val f = done!!; done = null; f(why) }
    private fun info() = say("""{"t":"guide_info"}""")

    @Test fun onceADay() {
        assertEquals("ok", urls("http://h/a").getString("t")); assertEquals(1, asked.size); end(null)
        t += 23 * hour; desk.beat(); assertEquals(1, asked.size)
        t += hour; desk.beat(); assertEquals(2, asked.size)
    }
    @Test fun notWithinAnHourOfAFailure() {
        urls("http://h/a"); end("io"); assertEquals("io", info().getString("why"))
        t += hour - 1; desk.beat(); assertEquals(1, asked.size); t += 1; desk.beat(); assertEquals(2, asked.size)
    }
    @Test fun neverWhileSomethingPlays() {
        playing = true; urls("http://h/a"); assertEquals(0, asked.size); assertEquals("playing", say("""{"t":"guide_refresh"}""").getString("why"))
        playing = false; desk.beat(); assertEquals(1, asked.size)
        playing = true; desk.beat(); assertEquals(1, stopped); end("stopped"); assertEquals("", info().getString("why"))
        playing = false; desk.beat(); assertEquals(1, asked.size)
        t += hour - 1; desk.beat(); assertEquals(1, asked.size); t += 1; desk.beat(); assertEquals(2, asked.size)
    }
    @Test fun aFailureWhileSomethingPlaysIsAFailure() {
        urls("http://h/a"); playing = true; end("io"); playing = false; desk.beat(); assertEquals(1, asked.size); assertEquals("io", info().getString("why"))
    }
    @Test fun askedForTwiceIsFetchedOnce() { urls("http://h/a"); say("""{"t":"guide_refresh"}"""); end(null); desk.beat(); assertEquals(1, asked.size) }
    @Test fun theListIsFetchedFirst() { waits = true; urls("http://h/a"); assertEquals(0, asked.size); waits = false; desk.beat(); assertEquals(1, asked.size) }
    @Test fun theListsOwnAddressesComeFirst() {
        urls("http://h/a"); end(null); assertFalse(info().getBoolean("from_list")); assertTrue(info().getBoolean("has_url"))
        desk.fromList(listOf("http://l/x")); assertTrue(info().getBoolean("from_list")); assertEquals(listOf("http://l/x"), asked.last())
        end(null); desk.fromList(emptyList()); say("""{"t":"guide_refresh"}"""); assertEquals(listOf("http://h/a"), asked.last())
    }
    @Test fun aNewListsAddressIsFetchedAtOnce() { desk.fromList(listOf("http://l/x")); assertEquals(1, asked.size); end(null); desk.fromList(listOf("http://l/x")); assertEquals(1, asked.size); desk.fromList(listOf("http://l/y")); assertEquals(2, asked.size) }
    @Test fun afterARestartTheListsAddressIsNotNew() {
        desk.fromList(listOf("http://l/x")); end(null)
        val n = ArrayList<List<String>>(); GuideDesk(file, kept, vault, { t }, { false }, { false }, { u, _ -> n += u; {} }) { }.fromList(listOf("http://l/x")); assertEquals(0, n.size)
    }
    @Test fun whatAnAddressMayBe() {
        for (bad in listOf("x", "ftp://h/a", "http://", "")) assertEquals(bad, "bad", urls(bad).getString("why"))
        assertEquals("bad", urls("http://h/1", "http://h/2", "http://h/3", "http://h/4", "http://h/5").getString("why")); assertEquals("bad", urls("http://h/1\nhttp://h/2").getString("why"))
        assertEquals("bad", say("""{"t":"guide_urls"}""").getString("why")); assertEquals("", vault.text)
        assertEquals("ok", urls("http://h/1", " https://h/2 ").getString("t")); assertEquals(listOf("http://h/1", "https://h/2"), asked.single())
    }
    /** Typed with the remote: apart from each other by spaces. */
    @Test fun enteredOnTheBox() {
        assertNull(desk.enter(" http://h/1  https://h/2\n")); assertEquals(listOf("http://h/1", "https://h/2"), asked.single()); assertTrue(sent.last().getBoolean("has_url")); assertTrue(desk.hasUrl)
        for (bad in listOf("", "  ", "h/1", "http://h/1 h/2", (1..5).joinToString(" ") { "http://h/$it" })) assertEquals(bad, "bad", desk.enter(bad))
        desk.forget(); assertFalse(desk.hasUrl); assertFalse(sent.last().getBoolean("has_url"))
    }
    @Test fun givenByAPhoneItCountsOnTheBox() { urls("http://h/a"); assertTrue(desk.hasUrl); assertFalse(desk.ofList); desk.fromList(listOf("http://l/x")); assertTrue(desk.ofList) }
    @Test fun noneForgetsThem() { urls("http://h/a"); end(null); assertEquals("ok", urls().getString("t")); assertFalse(info().getBoolean("has_url")); assertEquals("", vault.text); assertEquals("no_url", say("""{"t":"guide_refresh"}""").getString("why")) }
    @Test fun anAddressNeverComesBack() {
        urls("http://h/get?u=secret&p=word"); end("refused"); desk.fromList(listOf("http://l/secret"))
        assertTrue(sent.isNotEmpty()); for (m in sent + info()) assertFalse("secret" in m.toString() || "word" in m.toString()); assertFalse("secret" in kept.text)
    }
    @Test fun aReasonForOneOfTwo() {
        urls("http://h/a", "http://h/b"); val g = "<tv></tv>".toByteArray(); file.missing("not_found"); file.arrived(g.inputStream(), -1); assertNull(file.finish()); end(null)
        info().let { assertEquals("not_found", it.getString("why")); assertEquals(1, it.getInt("version")); assertEquals(9, it.getInt("size")); assertEquals(t, it.getLong("last")) }
    }
    @Test fun otherMessagesAreNotForIt() = assertNull(desk.answer(JSONObject("""{"t":"list_info"}""")))
}
