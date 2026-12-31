package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class LampTest {
    private val timers = ArrayList<Pair<Long, () -> Unit>>(); private var t = 0L
    private var level = 2; private var reads = 0; private var dark = 0
    private var held: ((Int) -> Unit)? = null; private var hold = false
    private val lamp = Lamp({ got -> reads++; if (hold) held = got else got(level) }, { ms, f -> val e = (t + ms) to f; timers += e; { timers -= e } }) { dark++ }
    private fun pass(ms: Long) { val end = t + ms; while (true) { val e = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break; timers -= e; t = e.first; e.second() }; t = end }

    @Test fun aTvThatGoesOffIsNoticedInTenSeconds() { lamp.watch(true); pass(60_000); assertEquals(0, dark); level = 1; pass(10_000); assertEquals(1, dark) }
    @Test fun itIsSaidOnce() { lamp.watch(true); pass(10_000); level = 1; pass(600_000); assertEquals(1, dark) }
    /** The picture mode changes, or the TV asks for the keys anew. */
    @Test fun aShortGapIsNothing() { lamp.watch(true); repeat(20) { level = 2; pass(4000); level = 1; pass(6000) }; assertEquals(0, dark) }
    /** Many TVs, and what stands between, never protect the link. */
    @Test fun aTvThatNeverProtectsTheLinkIsLeftAlone() { level = 1; lamp.watch(true); pass(3_600_000); assertEquals(0, dark) }
    @Test fun whatNobodyKnowsIsNotOff() { lamp.watch(true); pass(10_000); for (l in listOf(0, Int.MAX_VALUE)) { level = l; pass(60_000) }; assertEquals(0, dark) }
    /** Begun from a phone while the TV is off: the person may be about to turn it on. */
    @Test fun whatBeginsInTheDarkGoesOn() { lamp.watch(true); pass(10_000); lamp.watch(false); level = 1; lamp.watch(true); pass(600_000); assertEquals(0, dark); level = 2; pass(10_000); level = 1; pass(10_000); assertEquals(1, dark) }
    @Test fun nothingIsReadWhileNothingPlays() { pass(60_000); assertEquals(0, reads); lamp.watch(true); pass(10_000); lamp.watch(false); val n = reads; pass(60_000); assertEquals(n, reads) }
    @Test fun sayingItAgainDoesNotReadTwice() { lamp.watch(true); pass(10_000); val n = reads; repeat(5) { lamp.watch(true) }; assertEquals(n, reads); pass(2000); assertEquals(n + 1, reads) }
    @Test fun anAnswerThatComesTooLateCountsForNothing() {
        hold = true; lamp.watch(true); val late = held!!; lamp.watch(false); late(2); pass(60_000); assertEquals(1, reads)
        lamp.watch(true); late(2); pass(60_000); assertEquals(2, reads)
    }
}
