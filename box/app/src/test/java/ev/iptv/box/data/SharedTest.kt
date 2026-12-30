package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedTest {
    private val disk = object : Store { var text = ""; var writes = 0; override fun read() = text; override fun write(text: String) { this.text = text; writes++ } }
    private val s = Shared(disk)
    private fun JSONArray.texts() = List(length()) { getString(it) }
    private fun Shared.favs() = json().getJSONArray("fav").texts()
    private fun Shared.recents() = json().getJSONArray("recent").texts()
    private fun Shared.hides() = json().getJSONArray("hidden").let { a -> List(a.length()) { i -> a.getJSONObject(i).run { "${getInt("kind")} ${getString("name")} ${getBoolean("on")}" } } }

    @Test fun twoPhonesChangeDifferentThings() {
        s.fav("film A", true); s.fav("film B", true); s.hide(1, listOf("Korku"), true); s.fav("film A", false)
        assertEquals(listOf("film B"), s.favs()); assertEquals(listOf("1 Korku true"), s.hides())
    }
    @Test fun theNewestFavouriteComesFirst() { s.fav("a", true); s.fav("b", true); assertEquals(listOf("b", "a"), s.favs()) }
    @Test fun aFavouriteSetTwiceIsOneAndTellsNobody() { assertTrue(s.fav("a", true)); val rev = s.json().getLong("rev"); assertFalse(s.fav("a", true)); assertEquals(rev, s.json().getLong("rev")); assertEquals(listOf("a"), s.favs()) }
    @Test fun aChangeSurvivesAKill() {
        s.fav("a", true); s.hide(0, listOf("XXX"), false); s.seen("kanal")
        val again = Shared(disk)
        assertEquals(s.json().toString(), again.json().toString()); assertEquals(1, again.favs().size)
    }
    @Test fun everyChangeHasALaterNumber() {
        val a = s.json().getLong("rev"); s.fav("a", true); val b = s.json().getLong("rev"); val c = Shared(disk).apply { fav("b", true) }.json().getLong("rev")
        assertTrue(a < b && b < c)
    }
    /** Shown on purpose is not the same as never touched: the groups for adults are hidden from the start. */
    @Test fun aGroupShownOnPurposeIsRemembered() { s.hide(1, listOf("XXX"), false); assertEquals(listOf("1 XXX false"), s.hides()) }
    @Test fun theSameNameInTwoKindsIsTwoGroups() { s.hide(0, listOf("TR"), true); s.hide(1, listOf("TR"), false); assertEquals(listOf("0 TR true", "1 TR false"), s.hides()) }
    @Test fun theLastFiftyChannelsNewestFirst() {
        for (i in 1..60) s.seen("k$i"); s.seen("k30")
        assertEquals(50, s.recents().size); assertEquals(listOf("k30", "k60", "k59"), s.recents().take(3)); assertEquals(1, s.recents().count { it == "k30" })
    }
    @Test fun channelsAreForgottenOneByOneAndAllAtOnce() {
        s.seen("a"); s.seen("b"); s.seen("c")
        assertTrue(s.unseen("b")); assertEquals(listOf("c", "a"), s.recents()); assertFalse(s.unseen("b"))
        assertTrue(s.unseen("")); assertEquals(emptyList<String>(), s.recents()); assertFalse(s.unseen(""))
        s.seen("a"); assertEquals(listOf("a"), s.recents())
    }
    @Test fun theChannelThatIsAlreadyFirstWritesNothing() { s.seen("a"); val n = disk.writes; assertFalse(s.seen("a")); assertEquals(n, disk.writes) }
    @Test fun aBrokenFileStartsEmpty() { disk.text = "{\"fav\":[1,"; assertEquals(0, Shared(disk).favs().size) }
    @Test fun whatIsTooLongIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { s.fav("x".repeat(1001), true) }
        assertThrows(IllegalArgumentException::class.java) { s.hide(3, listOf("a"), true) }
        assertThrows(IllegalArgumentException::class.java) { s.fav("", true) }
    }
    @Test fun favouritesHaveARoof() { for (i in 1..2001) s.fav("f$i", true); assertEquals(2000, s.favs().size); assertEquals("f2001", s.favs()[0]) }

    @Test fun aGuideChannelChosenByHandStays() {
        assertTrue(s.pick("a", "x.tr")); assertFalse(s.pick("a", "x.tr")); assertTrue(s.pick("b", "y.tr")); assertTrue(s.pick("a", "z.tr"))
        fun all(s: Shared) = s.json().getJSONArray("picks").let { p -> List(p.length()) { p.getJSONObject(it).run { getString("key") + "=" + getString("id") } } }
        assertEquals(listOf("b=y.tr", "a=z.tr"), all(Shared(disk)))
        // An empty id goes back to what fits by itself.
        assertTrue(s.pick("b", "")); assertFalse(s.pick("b", "")); assertEquals(listOf("a=z.tr"), all(Shared(disk)))
        for (i in 0 until 600) s.pick("k$i", "x")
        assertEquals(500, all(s).size); assertEquals("k599=x", all(s).last())
    }
}
