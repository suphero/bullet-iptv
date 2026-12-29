package ev.iptv.box.ui

import ev.iptv.box.Key
import org.junit.Assert.*
import org.junit.Test

class PadTest {
    private fun Pad.go(way: String) { for (c in way) press(when (c) { 'l' -> Key.LEFT; 'r' -> Key.RIGHT; 'u' -> Key.UP; 'd' -> Key.DOWN; else -> Key.OK }) }
    @Test fun four_digits_with_the_arrows() { val p = Pad(); p.go("ool" + "o" + "ddr" + "o"); assertEquals("5540", p.typed); assertTrue(p.full) }
    @Test fun a_digit_is_taken_back() { val p = Pad(); p.go("oolddo"); assertEquals("5", p.typed); p.go("oo"); assertEquals("", p.typed) }
    @Test fun no_fifth_digit() { val p = Pad(); for (d in 1..6) p.digit(d); assertEquals("1234", p.typed); p.clear(); assertEquals("", p.typed) }
    @Test fun only_back_leads_out() { val p = Pad(); assertTrue(p.press(Key.UP)); assertTrue(p.press(Key.UP)); assertTrue(p.press(Key.LEFT)); assertTrue(p.press(Key.LEFT)); assertFalse(p.press(Key.BACK)); assertEquals(0, p.at) }
}
