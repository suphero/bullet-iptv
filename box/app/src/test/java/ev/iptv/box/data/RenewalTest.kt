package ev.iptv.box.data

import ev.iptv.box.link.Store
import org.junit.Assert.*
import org.junit.Test

class RenewalTest {
    private class Mem : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val kept = Mem(); private val vault = Mem()
    private var t = 1_000_000_000L; private var playing = false; private var changes = 0; private var stopped = 0
    private var done: ((String?) -> Unit)? = null; private val asked = ArrayList<String>()
    private fun make() = Renewal(kept, vault, { t }, { playing }, fetch = { url, d -> asked += url; done = d; { stopped++ } }) { changes++ }
    private val r = make()
    private val hour = 3_600_000L
    private fun finish(why: String?) { val d = done!!; done = null; d(why) }

    @Test fun anAddressIsFetchedAtOnceAndThenEachDay() {
        assertNull(r.set("http://h/get?u=a&p=b", 24)); assertEquals(1, asked.size); finish(null)
        r.beat(); t += 23 * hour; r.beat(); assertEquals(1, asked.size); t += hour; r.beat(); assertEquals(2, asked.size)
    }
    @Test fun byHandMeansNeverByItself() { r.set("http://h/a", 0); finish(null); t += 1000 * hour; r.beat(); assertEquals(1, asked.size); assertNull(r.refresh()); assertEquals(2, asked.size) }
    @Test fun notWhilePlaying() {
        playing = true; r.set("http://h/a", 24); assertEquals(0, asked.size); assertEquals("playing", r.refresh())
        playing = false; r.beat(); assertEquals(1, asked.size)
    }
    /** Channel after channel would fetch the list anew each time. */
    @Test fun aDownloadThatPlayingStoppedWaitsTheUsualHour() {
        r.set("http://h/a", 24); playing = true; r.beat(); assertEquals(1, stopped); finish("stopped"); playing = false; r.beat(); assertEquals(1, asked.size); assertEquals("", r.why)
        t += hour - 1; r.beat(); assertEquals(1, asked.size); t += 1; r.beat(); assertEquals(2, asked.size)
    }
    @Test fun aPersonNeedNotWaitForThatHour() { r.set("http://h/a", 0); playing = true; r.beat(); finish("stopped"); playing = false; assertNull(r.refresh()); assertEquals(2, asked.size) }
    @Test fun askedForAgainWhileItRunsItIsStillOnce() { r.set("http://h/a", 24); assertNull(r.refresh()); finish(null); r.beat(); assertEquals(1, asked.size) }
    @Test fun aNewAddressGivenWhilePlayingIsFetchedRightAfterwards() { r.set("http://h/a", 24); playing = true; r.beat(); finish("stopped"); r.set("http://h/b", 24); assertEquals(1, asked.size); playing = false; r.beat(); assertEquals("http://h/b", asked.last()); assertEquals(2, asked.size) }
    @Test fun aFailureIsToldAndTriedAgainAfterAnHour() {
        r.set("http://h/a", 24); finish("refused"); assertEquals("refused", r.why); assertEquals(0L, r.last)
        t += hour - 1; r.beat(); assertEquals(1, asked.size); t += 1; r.beat(); assertEquals(2, asked.size); finish(null); assertEquals("", r.why); assertEquals(t, r.last)
    }
    @Test fun twoAtOnceAreOne() { r.set("http://h/a", 24); r.refresh(); r.beat(); assertEquals(1, asked.size) }
    @Test fun theAddressSurvivesARestartAndStaysInTheVault() {
        r.set("http://h/secret", 12); finish(null); assertFalse("secret" in kept.text); assertTrue("secret" in vault.text)
        val again = make(); assertTrue(again.hasUrl); assertEquals(12, again.every); t += 12 * hour; again.beat(); assertEquals("http://h/secret", asked.last())
    }
    @Test fun onlyWebAddressesAreTaken() { for (u in listOf("", "file:///data/x", "h/a", "http://", "ftp://h/a", "http://h/" + "x".repeat(2100))) assertEquals(u, "bad", r.set(u, 24)); assertFalse(r.hasUrl) }
    @Test fun onlyKnownIntervalsAreTaken() { assertEquals("bad", r.set("http://h/a", 5)) }
    @Test fun theIntervalAloneCanBeChanged() { r.set("http://h/a", 24); finish(null); assertNull(r.set(null, 168)); assertEquals(168, r.every); assertEquals(1, asked.size); assertTrue(r.hasUrl) }
    @Test fun anAddressCanBeTakenAway() { r.set("http://h/a", 24); finish(null); r.forget(); assertFalse(r.hasUrl); t += 100 * hour; r.beat(); assertEquals(1, asked.size); assertEquals("no_url", r.refresh()) }
    /** After a power cut the clock says 2017 until the network tells it better. */
    @Test fun aClockThatJumpsBackDoesNotStopIt() { r.set("http://h/a", 24); finish(null); t = 5; r.beat(); assertEquals(2, asked.size) }
    /** Right after boot the key store may not answer yet. */
    @Test fun aSafeThatOpensLateIsAskedAgain() {
        r.set("http://h/a", 24); finish(null); val text = vault.text; vault.text = ""; val again = make(); assertFalse(again.hasUrl)
        vault.text = text; t += 24 * hour; again.beat(); assertEquals(2, asked.size); assertTrue(again.hasUrl)
    }
    @Test fun aSafeThatDoesNotCloseIsTold() {
        val broken = object : Store { override fun read() = ""; override fun write(text: String) = throw java.io.IOException("http://secret") }
        val q = Renewal(kept, broken, { t }, { false }, { _, _ -> { } }) { }
        assertEquals("failed", q.set("http://h/a", 24)); assertFalse(q.hasUrl)
    }
    @Test fun anAddressGivenDuringADownloadIsTriedNext() {
        r.set("http://h/old", 24); r.set("http://h/new", 24); assertEquals(listOf("http://h/old"), asked)
        finish(null); assertEquals(listOf("http://h/old", "http://h/new"), asked)
        finish(null); r.beat(); assertEquals(2, asked.size)
    }
}
