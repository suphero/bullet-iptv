package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ExpiryTest {
    private class Mem : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val kept = Mem(); private var url = "http://h/get.php?username=a&password=secret"
    private var t = 1_000_000_000L; private var playing = false; private var wait = false; private var changes = 0; private var stopped = 0
    private var done: ((String?, Long) -> Unit)? = null; private val asked = ArrayList<String>()
    private fun make() = Expiry(kept, { url }, { t }, { playing }, { wait }, { if ("get.php" in it) "ask " + it else "" }, { u, d -> asked += u; done = d; { stopped++ } }) { changes++ }
    private val e = make()
    private fun answer(why: String?, at: Long = 0) { val d = done!!; done = null; d(why, at) }

    @Test fun nobodyIsAskedByItself() { assertTrue(e.account); e.beat(); make().beat(); assertEquals(0, asked.size); assertFalse(e.known) }
    @Test fun aPersonAsksOnceAMinute() {
        assertNull(e.ask()); assertTrue(e.busy); assertNull(e.ask()); assertEquals(1, asked.size); answer(null, 1_830_000_000)
        assertTrue(e.known); assertEquals(1_830_000_000, e.at); assertFalse(e.busy); assertEquals("soon", e.ask()); t += 59_999; assertEquals("soon", make().ask()); t += 1; assertNull(e.ask()); assertEquals(2, asked.size)
    }
    @Test fun aFailureIsToldAndWaitsTheMinuteToo() { e.ask(); answer("refused"); assertEquals("refused", e.why); assertFalse(e.known); assertEquals("soon", e.ask()) }
    @Test fun whatWasKnownStaysAfterAFailure() { e.ask(); answer(null, 5); t += 60_000; e.ask(); answer("io"); assertTrue(e.known); assertEquals(5, e.at); assertEquals("io", e.why) }
    @Test fun notWhilePlayingOrFetching() { playing = true; assertEquals("playing", e.ask()); playing = false; wait = true; assertEquals("busy", e.ask()); assertEquals(0, asked.size) }
    @Test fun playingStopsItAndItMayBeAskedAgain() { e.ask(); playing = true; e.beat(); assertEquals(1, stopped); answer("stopped"); assertEquals("", e.why); playing = false; assertNull(e.ask()) }
    @Test fun anotherAddressKnowsNothingYet() {
        e.ask(); url = "http://h/get.php?username=b&password=c"; answer(null, 7); assertTrue(e.account); assertFalse(e.known)
        assertNull(e.ask()); answer(null, 8); url = "http://h/list.m3u"; assertFalse(e.account); assertEquals("none", e.ask()); url = ""; assertFalse(e.account)
    }
    @Test fun theAddressIsNotKeptHere() { e.ask(); answer(null, 7); assertFalse("secret" in kept.text); assertTrue(make().known) }
    @Test fun aClockThatWentBackDoesNotLockIt() { e.ask(); answer("io"); t -= 500_000; assertNull(e.ask()) }

    @Test fun thePhonesHearItOnlyOfAnAccount() {
        val dir = File.createTempFile("ends", "").also { it.delete(); it.mkdirs() }
        val r = Renewal(Mem(), Mem(), { t }, { playing }, { _, _ -> {} }) {}
        val desk = ListDesk(ListFile(dir), r, ends = e) {}
        fun say(what: String) = desk.answer(JSONObject().put("t", what))!!
        assertFalse(say("list_info").getJSONObject("ends").getBoolean("known"))
        assertEquals("ok", say("list_ends").getString("t")); assertTrue(say("list_info").getJSONObject("ends").getBoolean("busy")); answer(null, 9)
        assertEquals(9, say("list_info").getJSONObject("ends").getLong("at")); assertEquals("soon", say("list_ends").getString("why"))
        url = "http://h/list.m3u"; assertFalse(say("list_info").has("ends")); assertEquals("none", say("list_ends").getString("why"))
        assertEquals("none", ListDesk(ListFile(dir), r) {}.answer(JSONObject().put("t", "list_ends"))!!.getString("why"))
        dir.deleteRecursively()
    }
}
