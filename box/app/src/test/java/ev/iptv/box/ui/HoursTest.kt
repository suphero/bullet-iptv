package ev.iptv.box.ui

import ev.iptv.box.Key
import ev.iptv.box.list.Slot
import org.junit.Assert.*
import org.junit.Test

class HoursTest {
    private val m = 60L; private val day = 1_800_000_000L - 1_800_000_000L % 86_400 // midnight
    private val eight = day + 20 * 3600
    private fun s(from: Long, to: Long, t: String) = Slot(eight + from * m, eight + to * m, t, "")
    /** 20:00 news 20:30 film 23:00 late 23:45; the second channel is unknown; the third has a hole; the fourth is not there yet. */
    private val rows = listOf(listOf(s(0, 30, "news"), s(30, 180, "film"), s(180, 225, "late")), listOf(), listOf(s(-20, 40, "a"), s(60, 90, "b"), s(90, 100, "c")))
    private fun hours(now: Long = eight + 10 * m, n: Int = 4): Hours { lateinit var h: Hours; h = Hours(n, now) { rows.getOrNull(it)?.let { r -> Hours.tiled(r, h.begin, h.end) } }; return h }
    private fun Hours.go(vararg k: Key) = k.map { press(it) }
    private val Hours.on get() = cell().title
    private val Hours.min get() = ((left - eight) / m).toInt()

    @Test fun it_begins_at_what_is_on_now() { val h = hours(); assertEquals("news", h.on); assertTrue(h.live); assertEquals(0, h.min); assertEquals(0, hours(eight + 29 * m).min); assertEquals(30, hours(eight + 31 * m).min) }

    @Test fun right_goes_to_the_next_programme_and_follows_a_long_one_first() {
        val h = hours(); h.go(Key.RIGHT); assertEquals("film", h.on); assertFalse(h.live); assertEquals(0, h.min)
        h.go(Key.RIGHT); assertEquals("film", h.on); assertEquals(60, h.min) // its end is beyond the edge
        h.go(Key.RIGHT); assertEquals("late", h.on); assertEquals(120, h.min) // moved no further than it must
    }
    @Test fun left_goes_back_the_same_way_and_ends_at_now() {
        val h = hours(); h.go(Key.RIGHT, Key.RIGHT, Key.RIGHT)
        h.go(Key.LEFT); assertEquals("film", h.on); assertEquals(120, h.min)
        h.go(Key.LEFT); assertEquals("film", h.on); assertEquals(60, h.min); h.go(Key.LEFT); assertEquals(0, h.min); assertEquals("film", h.on)
        assertEquals(listOf(true, false, false), h.go(Key.LEFT, Key.LEFT, Key.LEFT)); assertEquals("news", h.on); assertTrue(h.live)
    }
    @Test fun up_and_down_stay_in_the_column() {
        val h = hours(); h.go(Key.RIGHT, Key.DOWN); assertEquals("", h.on); assertEquals(1, h.row)
        h.go(Key.DOWN); assertEquals("a", h.on); h.go(Key.UP, Key.UP); assertEquals("film", h.on)
        assertFalse(h.press(Key.UP)); h.go(Key.DOWN, Key.DOWN, Key.DOWN, Key.DOWN, Key.DOWN); assertEquals(3, h.row)
    }
    @Test fun a_hole_can_be_stood_on() {
        val h = hours(); h.go(Key.DOWN, Key.DOWN); assertEquals("a", h.on); h.go(Key.RIGHT); assertEquals("", h.on); assertEquals(eight + 40 * m, h.cell().from); assertEquals(eight + 60 * m, h.cell().to)
        h.go(Key.RIGHT); assertEquals("b", h.on); h.go(Key.LEFT, Key.LEFT); assertEquals("a", h.on)
    }
    @Test fun a_channel_nobody_knows_anything_about_can_be_played_and_leafed_through() {
        val h = hours(); h.go(Key.DOWN); assertTrue(h.live); h.go(Key.RIGHT); assertEquals(60, h.min); assertFalse(h.at < h.left)
        repeat(100) { h.press(Key.RIGHT) }; assertEquals(h.end - Hours.SPAN, h.left); assertTrue(h.at < h.end)
        repeat(100) { h.press(Key.LEFT) }; assertEquals(0, h.min); assertEquals(h.now, h.at)
    }
    /** Whatever is pressed, the arrows are on something that is in sight and not over. */
    @Test fun the_arrows_never_leave_the_window() {
        val h = hours(); val r = java.util.Random(1)
        repeat(20_000) {
            h.press(listOf(Key.UP, Key.DOWN, Key.LEFT, Key.RIGHT)[r.nextInt(4)]); if (it % 2000 == 0) h.tick(h.now + 60)
            val c = h.cell(); assertTrue(h.at in h.left until h.left + Hours.SPAN); assertTrue(h.at >= h.now && h.at in c.from until c.to); assertEquals(0L, h.left % Hours.HALF)
        }
    }
    @Test fun time_goes_on() {
        val h = hours(); h.tick(eight + 31 * m); assertEquals("film", h.on); assertTrue(h.live); assertEquals(30, h.min); assertFalse(h.press(Key.LEFT))
        h.go(Key.RIGHT); val was = h.left; h.tick(eight + 40 * m); assertEquals(was, h.left)
    }
    @Test fun nothing_to_show() { val h = hours(n = 0); for (k in Key.entries) assertFalse(h.press(k)) }

    @Test fun a_day_has_no_holes_and_no_overlaps() {
        fun of(vararg all: Slot) = Hours.tiled(all.toList(), eight, eight + 100 * m).joinToString(" ") { "${it.title}${(it.from - eight) / m}-${(it.to - eight) / m}" }
        assertEquals("0-100", of()); assertEquals("a-5-10 10-100", of(s(-5, 10, "a"))); assertEquals("0-5 a5-10 b10-20 20-100", of(s(5, 10, "a"), s(8, 20, "b")))
        assertEquals("a0-50 b50-120", of(s(0, 50, "a"), s(10, 20, "in it"), s(50, 120, "b"), s(120, 130, "c"))); assertEquals("0-100", of(s(-9, 0, "over")))
    }
}
