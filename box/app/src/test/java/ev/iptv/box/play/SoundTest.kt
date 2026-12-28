package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class SoundTest {
    @Test fun everyLayoutHasTwoNumbersPerSpeaker() = (1..8).forEach { assertEquals(it * 2, Sound.toStereo(it).size) }
    @Test fun stereoIsLeftAlone() = assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), Sound.toStereo(2), 0f)
    @Test fun voicesInTheMiddleReachBothSides() { val m = Sound.toStereo(6); assertEquals(.5f, m[4], 0f); assertEquals(.5f, m[5], 0f) }
}
