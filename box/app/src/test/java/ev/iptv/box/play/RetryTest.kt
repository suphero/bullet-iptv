package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class RetryTest {
    @Test fun liveTriesFiveTimes() = assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 15000L, null), (0..5).map(Retry::delay))

    @Test fun whatTheServerRefusedIsNotTriedAgain() {
        assertNull(Retry.next(0, false, Why.NOT_FOUND)); assertFalse(Retry.helps(Why.NOT_FOUND)); assertFalse(Retry.helps(Why.UNSUPPORTED))
        assertTrue(Retry.helps(Why.NO_NETWORK)); assertTrue(Retry.helps(Why.UNAVAILABLE))
    }
    @Test fun reasonsComeFromTheAnswer() {
        assertEquals(Why.REFUSED, Why.of(401, true, true)); assertEquals(Why.REFUSED, Why.of(403, true, true))
        assertEquals(Why.NOT_FOUND, Why.of(404, true, true)); assertEquals(Why.UNAVAILABLE, Why.of(503, true, true))
        assertEquals(Why.NO_NETWORK, Why.of(0, false, true)); assertEquals(Why.UNAVAILABLE, Why.of(0, true, true))
        assertEquals(Why.UNSUPPORTED, Why.of(0, true, false))
    }
    /** A server that hangs up looks like the end of the film. */
    @Test fun aFilmThatEndsEarlyWasCut() {
        assertTrue(Retry.cutShort(600_000, 5_400_000, false)); assertFalse(Retry.cutShort(5_395_000, 5_400_000, false))
        assertFalse(Retry.cutShort(600_000, 0, false)) // length unknown: believe the end
    }
    @Test fun aChannelNeverEndsByItself() = assertTrue(Retry.cutShort(600_000, 0, true))
    /** Before the first picture a person is waiting: one more try, then the reason. */
    @Test fun openingTriesOnceMore() {
        assertEquals(1000L, Retry.next(0, false, Why.UNAVAILABLE)); assertNull(Retry.next(1, false, Why.UNAVAILABLE))
        assertEquals(2000L, Retry.next(1, true, Why.UNAVAILABLE)); assertNull(Retry.next(0, true, Why.NOT_FOUND)); assertNull(Retry.next(5, true, Why.NO_NETWORK))
    }
    @Test fun aSlowOpeningIsNotTriedAgain() { assertNull(Retry.next(0, false, Why.UNAVAILABLE, 11_000)); assertEquals(1000L, Retry.next(0, true, Why.UNAVAILABLE, 11_000)) }
    /** The provider may still count the connection that was closed a moment ago. */
    @Test fun aRefusalIsTriedTwiceMore() { for (seen in listOf(false, true)) assertEquals(listOf(1000L, 2000L, null), (0..2).map { Retry.next(it, seen, Why.REFUSED) }) }
    @Test fun aStreamThatPlayedIsNotCalledUnsupported() { assertEquals(Why.UNAVAILABLE, Why.of(0, true, false, seen = true)); assertEquals(Why.UNSUPPORTED, Why.of(0, true, false, seen = false)) }
    /** Old AVI films read their whole index first: slow, but not dead. */
    @Test fun aStreamThatStillSendsIsGivenMoreTime() {
        assertFalse(Retry.tooLong(14_000, 14_000)); assertTrue(Retry.tooLong(15_001, 15_001)); assertFalse(Retry.tooLong(20_000, 300)); assertTrue(Retry.tooLong(20_000, 6_000)); assertTrue(Retry.tooLong(45_001, 0))
    }
    /** A radio station never draws a first picture. */
    @Test fun soundAlonePlays() {
        assertTrue(Retry.soundAlone(ready = true, audio = true, video = false))
        assertFalse(Retry.soundAlone(ready = true, audio = true, video = true)); assertFalse(Retry.soundAlone(ready = false, audio = true, video = false))
        assertFalse(Retry.soundAlone(ready = true, audio = false, video = false))
    }
}
