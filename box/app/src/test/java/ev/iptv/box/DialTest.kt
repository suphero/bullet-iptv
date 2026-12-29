package ev.iptv.box

import org.junit.Assert.*
import org.junit.Test

class DialTest {
    private val did = ArrayList<String>(); private var t = 0L; private val timers = ArrayList<Pair<Long, () -> Unit>>()
    private val d = Dial({ did += "show $it" }, { did += "choose $it" }) { ms, f -> val e = (t + ms) to f; timers += e; { timers -= e } }
    private fun pass(ms: Long) { t += ms; timers.filter { it.first <= t }.also { timers -= it.toSet() }.forEach { it.second() } }
    private fun said() = did.toList().also { did.clear() }

    @Test fun digits_after_each_other_are_one_number() { d.digit(1); pass(1000); d.digit(0); pass(1400); d.digit(2); assertEquals(listOf("show 1", "show 10", "show 102"), said()); pass(1500); assertEquals(listOf("show null", "choose 102"), said()); pass(9000); assertEquals(emptyList<String>(), said()) }
    @Test fun ok_does_not_wait() { d.digit(7); said(); assertTrue(d.press(Key.OK)); assertEquals(listOf("show null", "choose 7"), said()); pass(9000); assertEquals(emptyList<String>(), said()) }
    @Test fun back_forgets_it_and_an_arrow_does_too() { d.digit(7); said(); assertTrue(d.press(Key.BACK)); pass(9000); assertEquals(listOf("show null"), said()); d.digit(7); said(); assertFalse(d.press(Key.UP)); pass(9000); assertEquals(listOf("show null"), said()) }
    @Test fun without_digits_the_keys_are_as_ever() { for (k in Key.entries) assertFalse(d.press(k)); assertEquals(emptyList<String>(), said()) }
    @Test fun nought_is_no_channel_and_a_number_has_an_end() { d.digit(0); pass(1500); assertEquals(listOf("show 0", "show null"), said()); repeat(12) { d.digit(9) }; pass(1500); assertEquals("choose 99999", said().last()) }
}
