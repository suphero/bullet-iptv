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

    // What is over

    /** 16:00 match 18:00 talk 19:30 news 20:30 film 23:00. The first keeps a week, the second the same and is not there yet, the third nothing, the fourth since 19:00 only. */
    private val old = listOf(s(-240, -120, "match"), s(-120, -30, "talk"), s(-30, 30, "news"), s(30, 180, "film"))
    private var there = true
    private fun past(now: Long = eight + 10 * m): Hours {
        val begin = now - now % 1800; val rows = listOf(old, null, old, old.map { if (it.title == "match") s(-9000, -8000, "x") else it }.map { if (it.title == "talk") s(-60, -30, "talk") else it })
        return Hours(4, now, { if (it == 2) 0 else 7 }) { r -> if (r == 1 && there) Hours.tiled(old, begin, begin + Hours.AHEAD, 7) else rows[r]?.let { Hours.tiled(it, begin, begin + Hours.AHEAD, if (r == 2) 0 else 7) } }
    }
    @Test fun left_of_now_is_what_can_be_played_again() {
        val h = past(); assertEquals("news", h.on); assertTrue(h.live); assertFalse(h.again(0, h.cell()))
        h.go(Key.LEFT); assertEquals(-60, h.min); assertEquals("news", h.on); assertTrue(h.live) // it began before the edge
        h.go(Key.LEFT); assertEquals("talk", h.on); assertFalse(h.live); assertTrue(h.again(0, h.cell()))
        repeat(9) { h.press(Key.LEFT) }; assertEquals("match", h.on); assertEquals(false, h.press(Key.LEFT)); assertEquals(eight - 240 * m, h.at)
        repeat(9) { if (!h.live) h.press(Key.RIGHT) }; assertEquals("news", h.on); assertEquals(h.now, h.at)
        h.go(Key.RIGHT); assertEquals("film", h.on); assertFalse(h.again(0, h.cell()))
    }
    @Test fun a_channel_that_keeps_nothing_begins_at_now() {
        val h = past(); h.go(Key.DOWN, Key.DOWN); assertEquals("news", h.on); assertFalse(h.press(Key.LEFT)); assertEquals(0, h.min); assertFalse(h.again(2, old[0]))
        val g = past(); repeat(9) { g.press(Key.LEFT) }; g.go(Key.DOWN); assertEquals("match", g.on); g.go(Key.DOWN); assertEquals("news", g.on); assertEquals(g.now, g.at); assertEquals(0, g.min)
    }
    @Test fun the_guide_may_know_less_of_the_past() {
        val h = past(); h.go(Key.DOWN, Key.DOWN, Key.DOWN); repeat(9) { h.press(Key.LEFT) }; assertEquals("talk", h.on); assertEquals(eight - 60 * m, h.at)
        assertEquals(listOf(Slot(eight, eight + 100 * m, "", "")).map { it.from to it.to }, Hours.tiled(listOf(), eight, eight + 100 * m, 7).map { it.from to it.to }) // nothing known at all
    }
    @Test fun a_channel_that_is_not_there_yet_keeps_the_column() {
        there = false; val h = past(); repeat(9) { h.press(Key.LEFT) }; val at = h.at; h.go(Key.DOWN); assertEquals(at, h.at); assertFalse(h.live); there = true; h.settle(); assertEquals("match", h.on); assertEquals(at, h.at)
    }
    @Test fun no_further_back_than_a_day_and_than_the_channel_keeps() {
        val long = (0 until 60).map { s(-60L * (60 - it), -60L * (59 - it), "p$it") }; val now = eight + 10 * m
        lateinit var h: Hours; h = Hours(1, now, { 3 }) { Hours.tiled(long, h.begin, h.end, 3) }; repeat(200) { h.press(Key.LEFT) }
        assertEquals(now - 86_400, h.at); assertTrue(h.again(0, h.cell()))
        val g = Hours(1, now, { 1 }) { Hours.tiled(long, eight, eight + Hours.AHEAD, 1) }; repeat(200) { g.press(Key.LEFT) }; assertFalse(g.again(0, g.cell())); g.press(Key.RIGHT); assertTrue(g.again(0, g.cell())) // its beginning is a moment too old
    }
    @Test fun what_ends_while_the_guide_is_open_can_be_played_again() {
        val h = past(); val c = h.cell(); h.tick(eight + 31 * m); assertEquals("film", h.on); h.go(Key.LEFT); assertTrue(h.again(0, c)); assertEquals("news", h.on)
        repeat(9) { h.press(Key.LEFT) }; val at = h.at; h.tick(eight + 32 * m); assertEquals(at, h.at)
    }
    @Test fun the_arrows_never_leave_the_window_with_a_past() {
        val h = past(); val r = java.util.Random(2)
        repeat(20_000) {
            h.press(listOf(Key.UP, Key.DOWN, Key.LEFT, Key.LEFT, Key.RIGHT)[r.nextInt(5)]); if (it % 2000 == 0) h.tick(h.now + 60)
            val c = h.cell(); assertTrue(h.at in h.left until h.left + Hours.SPAN); assertTrue(h.at in c.from until c.to && h.at >= h.now - 86_400); if (h.row == 2) assertTrue(h.at >= h.now); assertEquals(0L, h.left % Hours.HALF)
        }
    }
}
