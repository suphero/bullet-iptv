package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class TriesTest {
    private var t = 1_000_000L
    private val a = Tries { t }
    private fun plays(ms: Long, heard: Boolean = true) { val h = t; repeat((ms / 500).toInt()) { t += 500; a.plays(true, if (heard) t else h) } }

    @Test fun theWaitsGrowUntilItIsGivenUp() = assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 15000L, null), (0..5).map { a.next(true, Why.UNAVAILABLE) })
    @Test fun aSteadyStreamStartsAtTheShortestWaitAgain() {
        t += a.next(true, Why.UNAVAILABLE)!!; plays(9_000); assertEquals(2000L, a.next(true, Why.UNAVAILABLE)); t += 2000; plays(11_000); assertEquals(1000L, a.next(true, Why.UNAVAILABLE))
    }
    /** A film plays on from its buffer while nothing comes: that is not a stream that recovered. */
    @Test fun playingFromTheBufferIsNotSteady() {
        for (w in listOf(1000L, 2000L, 4000L, 8000L, 15000L, null)) { assertEquals(w, a.next(true, Why.UNAVAILABLE)); plays(20_000, heard = false) }
    }
    /** Another device took the one connection: the provider closes the stream each time after a while. */
    @Test fun aStreamThatIsCutAgainAndAgainIsGivenUp() {
        var n = 0
        while (true) { t += a.next(true, Why.UNAVAILABLE) ?: break; n++; assertTrue("without end", n < 50); plays(12_000) }
        assertEquals(10, n); assertEquals(Why.REFUSED, a.reason(Why.UNAVAILABLE))
    }
    @Test fun aCutNowAndThenIsNot() { repeat(50) { t += a.next(true, Why.UNAVAILABLE)!!; plays(90_000) } }
    /** Without a network no try reaches the provider, and no other device is to blame. */
    @Test fun aNetworkThatComesAndGoesIsNotCounted() {
        repeat(20) { t += a.next(true, Why.NO_NETWORK)!!; plays(12_000) }; assertEquals(Why.NO_NETWORK, a.reason(Why.NO_NETWORK)); assertEquals(1000L, a.next(true, Why.UNAVAILABLE))
    }
    @Test fun theReasonStaysWhenOnlyTheWaitsAreUsedUp() { repeat(6) { a.next(true, Why.UNAVAILABLE) }; assertEquals(Why.UNAVAILABLE, a.reason(Why.UNAVAILABLE)) }
    /** Its file says more than there is. */
    @Test fun aFilmThatEndsAtTheSamePlaceAgainIsOver() {
        assertFalse(a.over(600_000)); assertTrue(a.over(600_300)); assertTrue(a.over(600_300)); assertFalse(a.over(700_000)); assertFalse(a.over(600_000))
    }
}
