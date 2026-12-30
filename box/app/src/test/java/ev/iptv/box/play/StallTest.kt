package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class StallTest {
    private var t = 1_000_000L
    private var place = 0L
    private var heard = t
    private val a = Stall()
    /** Looks every half second for [ms]; returns after how long it said that the stream stands still, or null. */
    private fun run(ms: Long, data: Boolean, step: (Int) -> Long): Long? {
        for (i in 0 until (ms / 500).toInt()) { t += 500; place += step(i); if (data) heard = t; if (a.stands(t, place, heard)) return (i + 1) * 500L }
        return null
    }

    @Test fun aChannelThatPlaysIsLeftAlone() = assertNull(run(3_600_000, true) { 500 })
    /** What a Mi Box did for two hours: a full buffer, nothing read, and a moment of play every few seconds. */
    @Test fun aFullBufferThatCannotBePlayedIsNoticed() { run(60_000, true) { 500 }; assertEquals(15_500L, run(60_000, false) { if (it % 7 == 0) 20 else 0 }) }
    @Test fun aShortWaitIsNot() { run(60_000, true) { 500 }; assertNull(run(14_000, false) { 0 }); assertNull(run(60_000, true) { 500 }) }
    /** Data still comes: it gets a minute before it is asked for anew. */
    @Test fun aSlowNetworkGetsLonger() { run(60_000, true) { 500 }; assertEquals(60_000L, run(120_000, true) { 0 }) }
    @Test fun oneThatPlaysHalfTheTimeIsOnlySlow() = assertNull(run(600_000, true) { if (it / 10 % 2 == 0) 500 else 0 })
    /** The clock of the stream leaps: that is no progress, and going back is no loss. */
    @Test fun aLeapDoesNotCount() { run(10_000, true) { 500 }; assertNull(run(500, true) { 3_600_000 }); assertNull(run(500, true) { -3_600_000 }); assertNotNull(run(20_000, false) { 0 }) }
    @Test fun aPauseBeginsAnew() { run(10_000, true) { 500 }; run(14_000, false) { 0 }; a.reset(); t += 600_000; assertNull(run(14_000, false) { 0 }) }
}
