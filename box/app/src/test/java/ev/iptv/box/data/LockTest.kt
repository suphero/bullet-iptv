package ev.iptv.box.data

import ev.iptv.box.Gate
import ev.iptv.box.link.Store
import org.junit.Assert.*
import org.junit.Test

class LockTest {
    private val disk = object : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private var now = 1_800_000_000_000L
    private fun lock() = Lock(disk) { now }
    private fun wrong(l: Lock, n: Int) = repeat(n) { assertFalse(l.open("0000")) }

    @Test fun it_opens_with_the_pin_alone_also_after_a_restart() { val l = lock(); assertFalse(l.on); assertFalse(l.open("")); l.set("4071"); for (x in listOf(l, lock())) { assertTrue(x.on); assertTrue(x.open("4071")); assertFalse(x.open("4072")); assertFalse(x.open("")) } }
    @Test fun the_pin_is_not_on_the_disk_and_the_same_one_looks_different() { lock().set("4071"); val one = disk.text; assertFalse(one.contains("4071")); lock().set("4071"); assertNotEquals(one, disk.text) }
    @Test fun five_wrong_tries_cost_a_minute() {
        val l = lock(); l.set("4071"); wrong(l, 4); assertEquals(0, l.waits()); wrong(l, 1); assertEquals(60, l.waits())
        assertFalse(l.open("4071")); now += 59_001; assertEquals(1, l.waits()); assertFalse(l.open("4071")); now += 999; assertEquals(0, l.waits()); assertTrue(l.open("4071"))
    }
    @Test fun a_restart_forgets_neither_the_tries_nor_the_minute() { lock().set("4071"); repeat(5) { wrong(lock(), 1) }; assertEquals(60, lock().waits()); assertFalse(lock().open("4071")); now += 60_000; wrong(lock(), 4); assertEquals(0, lock().waits()); wrong(lock(), 1); assertEquals(60, lock().waits()) }
    @Test fun the_right_one_begins_the_count_anew() { val l = lock(); l.set("4071"); wrong(l, 4); assertTrue(l.open("4071")); wrong(l, 4); assertEquals(0, l.waits()) }
    /** Right after boot the box may think it is 1970. */
    @Test fun a_clock_that_was_set_back_does_not_lock_for_ever() { val l = lock(); l.set("4071"); wrong(l, 5); now = 5_000; assertEquals(60, lock().waits()); now += 60_000; assertTrue(lock().open("4071")) }
    @Test fun removed_or_damaged_it_is_gone() { val l = lock(); l.set("4071"); l.remove(); assertFalse(lock().on); disk.text = "{half"; assertFalse(lock().on) }

    // Who may do what it guards

    private class Asked(val waits: () -> Int, val take: (String) -> String?)
    private val asked = ArrayList<Asked>()
    private val l = lock(); private val g = Gate(l) { _, _, waits, take -> asked += Asked(waits, take) }
    private fun enter(pin: String) = asked.removeAt(0).take(pin)
    private var done = 0

    @Test fun without_a_pin_nothing_is_asked() { g.through { done++ }; assertEquals(1, done); assertTrue(asked.isEmpty()) }
    @Test fun it_is_asked_once_for_each_page() {
        l.set("4071"); g.through { done++ }; assertEquals(0, done); assertNotNull(asked[0].take("1111")); assertEquals(0, done); assertNull(enter("4071")); assertEquals(1, done)
        g.through { done++ }; assertEquals(2, done); g.close(); g.through { done++ }; assertEquals(2, done); assertEquals(1, asked.size)
    }
    @Test fun a_new_pin_is_entered_twice() {
        g.choose { done++ }; assertNull(enter("4071")); assertFalse(l.on); assertNull(enter("4072")); assertFalse(l.on); assertEquals(0, done)
        assertNull(enter("4071")); assertNull(enter("4071")); assertTrue(l.on); assertEquals(1, done); assertTrue(asked.isEmpty())
    }
    @Test fun changing_and_removing_it_need_the_old_one() {
        l.set("4071"); assertFalse(g.remove()); g.choose { done++ }; assertTrue(asked.isEmpty()); assertTrue(l.on)
        g.through {}; enter("4071"); g.choose { done++ }; enter("1234"); enter("1234"); assertTrue(l.open("1234")); assertTrue(g.remove()); assertFalse(l.on); assertFalse(g.passed)
    }
}
