package ev.iptv.box.list

import java.io.ByteArrayInputStream
import java.io.File
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

/** The answers of the real list part about the guide and the numbers of channels. */
class GuideCoreTest {
    private val now = 1_800_000_000L
    private fun stamp(s: Long) = java.text.SimpleDateFormat("yyyyMMddHHmmss Z").apply { timeZone = TimeZone.getTimeZone("UTC") }.format(java.util.Date(s * 1000))
    private fun show(id: String, from: Long, to: Long, title: String, desc: String) = """<programme start="${stamp(now + from)}" stop="${stamp(now + to)}" channel="$id"><title>$title</title>${if (desc.isEmpty()) "" else "<desc>$desc</desc>"}</programme>"""
    private fun core(numbers: Boolean): BloodCore {
        val c = BloodCore(); fun n(i: Int) = if (numbers) " tvg-chno=\"$i\"" else ""
        val list = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\"${n(7)} group-title=\"News\",One\nhttp://x/live/1.ts\n#EXTINF:-1 tvg-id=\"b\"${n(12)} group-title=\"News\",Two\nhttp://x/live/2.ts\n"
        pour(ByteArrayInputStream(list.toByteArray()), c); return c
    }
    private fun guide(c: BloodCore) {
        val f = File.createTempFile("guide", ".xml").apply { deleteOnExit() }
        f.writeText("<?xml version=\"1.0\" encoding=\"UTF-8\"?><tv>" + show("a", -600, 1200, "News", "What happened\ntoday") + show("a", 1200, 4800, "Film", "") + show("a", 90_000, 93_600, "Later", "Still to come") + "</tv>")
        val own = BloodCore(); val small = smallGuide(listOf(f), own, now); own.close(); assertTrue(c.guide(small!!))
    }

    @Test fun what_a_programme_is_about() {
        val c = core(true); guide(c); val rec = c.ask(Ask.NUMBERED, 7)[0]; val a = OnAir.of(c, c.text(Text.KEY, rec), now)!!
        assertEquals("News", a.title); assertEquals("What happened today", a.about); assertEquals("Film", a.next)
        assertEquals("", OnAir.of(c, c.text(Text.KEY, rec), now + 1300)!!.about)
    }
    @Test fun a_channels_day() {
        val c = core(true); guide(c); val rec = c.ask(Ask.NUMBERED, 7)[0]
        val d = day(c, rec, now, now + 48 * 3600); assertEquals(listOf("News", "Film", "Later"), d.map { it.title }); assertEquals(listOf("What happened today", "", ""), d.map { it.about }) // the texts are kept for the first day only
        assertEquals(now - 600, d[0].from); assertEquals(now + 1200, d[0].to); assertEquals(1, day(c, rec, now, now + 1000).size); assertEquals(0, day(c, c.ask(Ask.NUMBERED, 12)[0], now, now + 48 * 3600).size)
    }
    @Test fun numbers_of_channels() {
        val c = core(true); assertTrue(numbered(c)); val rec = c.ask(Ask.NUMBERED, 12)[0]; Card.of(c, rec)!!.run { assertEquals("Two", title); assertEquals("12  Two", label) }; assertEquals(0, c.ask(Ask.NUMBERED, 13).size)
        val d = core(false); assertFalse(numbered(d)); assertEquals(0, d.ask(Ask.NUMBERED, 1).size); Card.of(d, d.ask(Ask.ITEMS, d.ask(Ask.GROUPS, LIVE)[0])[0])!!.run { assertEquals("One", label) }
    }

    // What is over

    private fun keeping(): BloodCore { val c = BloodCore(); pour(ByteArrayInputStream("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\" tvg-chno=\"7\" catchup=\"shift\" catchup-days=\"2\",One\nhttp://x/live/1.ts\n#EXTINF:-1 tvg-id=\"b\",Two\nhttp://x/live/2.ts\n".toByteArray()), c); return c }
    private fun small(pastS: Long): ByteArray {
        val f = File.createTempFile("guide", ".xml").apply { deleteOnExit(); writeText("<tv>" + show("a", -7200, -3600, "Match", "Two teams") + show("a", -3600, 1200, "News", "") + "</tv>") }
        val own = BloodCore(); return smallGuide(listOf(f), own, now, pastS)!!.also { own.close() }
    }
    @Test fun the_past_is_kept_only_when_it_is_asked_for() {
        val c = keeping(); assertTrue(c.guide(small(0))); assertEquals(listOf("News"), day(c, 0, now - 86_400, now + 3600).map { it.title })
        assertTrue(c.guide(small(86_400))); assertEquals(listOf("Match", "News"), day(c, 0, now - 86_400, now + 3600).map { it.title })
        assertTrue(keepsPast(c)); assertFalse(keepsPast(core(true))); assertEquals(2, Card.of(c, 0)!!.days); assertEquals(0, Card.of(c, 1)!!.days)
    }
    @Test fun a_programme_that_is_over_plays_as_a_film_of_its_own() {
        val c = keeping(); val s = Slot(now - 7200, now - 3600, "Match", ""); val own = "http://x/live/1.ts|User-Agent=Me"
        val i = again(c, 0, s, now, 180, own)!!
        assertEquals("past:${now - 7200}-${now - 3600}:${c.text(Text.KEY, 0)}", i.key); assertEquals("Match", i.title); assertEquals("One", i.sub); assertFalse(i.live)
        assertEquals("http://x/live/1.ts?utc=${now - 7200}&lutc=$now|User-Agent=Me", i.url)
        assertNull(again(c, 0, Slot(now - 3 * 86_400, now - 3 * 86_400 + 60, "Old", ""), now, 180, own)); assertNull(again(c, 1, s, now, 180, "http://x/live/2.ts")); assertNull(again(c, 9, s, now, 180, own))
        assertNull(OnAir.of(c, i.key, now)) // it is no channel
    }
}
