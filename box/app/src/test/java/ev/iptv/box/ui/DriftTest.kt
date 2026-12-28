package ev.iptv.box.ui

import org.junit.Assert.*
import org.junit.Test

class DriftTest {
    private val spots = (0L until 60).map { Drift.at(it, 1920, 1080, 320, 380, 48) }

    @Test fun moves() = assertTrue(spots.take(10).distinct().size >= 5)
    @Test fun staysOnTheScreen() = spots.forEach { (x, y) ->
        assertTrue("$x,$y", x >= 48 && y >= 48 && x + 320 <= 1920 - 48 && y + 380 <= 1080 - 48)
    }
    @Test fun keepsOffTheMiddleWhereTheTextIs() = spots.forEach { (x, _) -> assertTrue("$x", x + 320 < 500 || x > 1420) }
}
