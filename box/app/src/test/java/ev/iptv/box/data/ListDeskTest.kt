package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ListDeskTest {
    @get:Rule val tmp = TemporaryFolder()
    private class Mem : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val sent = ArrayList<JSONObject>(); private var done: ((String?) -> Unit)? = null
    private val file by lazy { ListFile(tmp.root) }
    private val desk by lazy { lateinit var d: ListDesk; val r = Renewal(Mem(), Mem(), { 1_000_000L }, { false }, { _, f -> done = f; {} }) { d.tell() }; d = ListDesk(file, r) { sent += it }; d }
    private fun say(text: String) = desk.answer(JSONObject(text))
    private fun list(n: Int) = ("#EXTM3U\n" + (1..n).joinToString("") { "#EXTINF:-1,F$it\nhttp://h/$it\n" }).toByteArray()
    private fun give(n: Int) = list(n).let { file.take(it.inputStream(), it.size.toLong(), null) }

    @Test fun theAddressNeverComesBack() {
        assertEquals("ok", say("""{"t":"list_url","url":"http://h/get?u=secret&p=word","every":12}""")!!.getString("t"))
        val i = say("""{"t":"list_info"}""")!!; assertTrue(i.getBoolean("has_url")); assertEquals(12, i.getInt("every")); assertTrue(i.getBoolean("busy"))
        done!!(null); assertTrue(sent.isNotEmpty()); for (m in sent + i) assertFalse("secret" in m.toString() || "word" in m.toString())
    }
    @Test fun aListThatAsksWaitsForAWord() {
        give(100); give(10); assertEquals(10, say("""{"t":"list_info"}""")!!.getInt("asks"))
        say("""{"t":"list_accept"}"""); assertEquals(10, file.meta.count); assertFalse(say("""{"t":"list_info"}""")!!.has("asks")); assertEquals(2, sent.last().getInt("version"))
        give(1); say("""{"t":"list_discard"}"""); assertEquals(10, file.meta.count); assertNull(file.asked)
    }
    @Test fun reasonsForNo() {
        assertEquals("bad", say("""{"t":"list_url","url":"x","every":12}""")!!.getString("why")); assertEquals("no_url", say("""{"t":"list_refresh"}""")!!.getString("why"))
        assertEquals("none", say("""{"t":"list_accept"}""")!!.getString("why")); assertNull(say("""{"t":"other"}"""))
    }
    @Test fun theAddressCanBeForgotten() { say("""{"t":"list_url","url":"http://h/a","every":24}"""); done!!(null); say("""{"t":"list_forget"}"""); assertFalse(say("""{"t":"list_info"}""")!!.getBoolean("has_url")) }

    /** The phones then give their own list, as they do to a new box. */
    @Test fun aBoxWithoutItsFileAsksForTheList() {
        assertEquals(ListFile.Outcome.TAKEN, give(3)); assertEquals(1, say("""{"t":"list_info"}""")!!.getInt("version"))
        tmp.root.listFiles()!!.filter { it.name.endsWith(".m3u") }.forEach { it.delete() }
        assertEquals(0, say("""{"t":"list_info"}""")!!.getInt("version")); assertNull(file.open(0))
        assertEquals(ListFile.Outcome.TAKEN, give(3)); assertEquals(2, say("""{"t":"list_info"}""")!!.getInt("version"))
    }
}
