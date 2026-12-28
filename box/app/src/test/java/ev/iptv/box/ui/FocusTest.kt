package ev.iptv.box.ui

import ev.iptv.box.Key
import org.junit.Assert.*
import org.junit.Test

class FocusTest {
    @Test fun a_grid_is_left_at_its_top_and_its_left_side() {
        val g = Grid(10, 4)
        assertFalse(g.press(Key.UP)); assertFalse(g.press(Key.LEFT)); assertTrue(g.press(Key.RIGHT)); assertEquals(1, g.at); assertTrue(g.press(Key.LEFT)); assertFalse(g.press(Key.LEFT))
    }
    @Test fun a_grid_goes_down_onto_a_shorter_last_line() {
        val g = Grid(10, 4); repeat(3) { g.press(Key.RIGHT) }; assertEquals(3, g.at)
        g.press(Key.DOWN); assertEquals(7, g.at); g.press(Key.DOWN); assertEquals(9, g.at); assertTrue(g.press(Key.DOWN)); assertEquals(9, g.at)
        g.press(Key.UP); assertEquals(5, g.at)
    }
    @Test fun a_grid_stops_at_the_end_of_a_line() { val g = Grid(10, 4); repeat(9) { assertTrue(g.press(Key.RIGHT)) }; assertEquals(3, g.at) }
    @Test fun a_grid_without_anything() { val g = Grid(0, 4); assertFalse(g.press(Key.DOWN)); assertEquals(0, g.at); assertEquals(0, g.lines) }
    @Test fun a_grid_that_shrank_keeps_a_place_inside() { assertEquals(4, Grid(5, 4, 9).at); assertEquals(0, Grid(0, 4, 9).at) }

    @Test fun rows_keep_their_own_places() {
        val r = Rows(listOf(5, 3, 9))
        repeat(3) { r.press(Key.RIGHT) }; r.press(Key.DOWN); assertEquals(1 to 0, r.row to r.at); r.press(Key.RIGHT); r.press(Key.UP); assertEquals(0 to 3, r.row to r.at)
        r.press(Key.DOWN); assertEquals(1, r.at); repeat(9) { r.press(Key.RIGHT) }; assertEquals(2, r.at)
    }
    @Test fun rows_are_left_at_the_top_and_nowhere_else() { val r = Rows(listOf(2, 2)); assertFalse(r.press(Key.UP)); assertTrue(r.press(Key.LEFT)); r.press(Key.DOWN); assertTrue(r.press(Key.DOWN)); assertEquals(1, r.row); assertTrue(r.press(Key.UP)); assertFalse(Rows(emptyList()).press(Key.DOWN)) }
    @Test fun new_rows_take_over_the_places_by_name() {
        val old = Rows(listOf(5, 3, 9), listOf("a", "b", "c")); old.press(Key.DOWN); old.press(Key.DOWN); repeat(4) { old.press(Key.RIGHT) }
        val new = Rows(listOf(3, 6), listOf("b", "c"), old); assertEquals(1 to 4, new.row to new.at)
        assertEquals(0 to 0, Rows(listOf(3), listOf("x"), old).let { it.row to it.at }); assertEquals(1, Rows(listOf(3, 2), listOf("b", "c"), old).at)
    }
    /** The focus sits on the second line once there is one above it, and the page never scrolls past its ends. */
    @Test fun a_page_scrolls_so_that_the_focus_is_in_sight() {
        assertEquals(0f, scroll(0f, 300f, 2000f, 900f), 0f); assertEquals(300f, scroll(600f, 900f, 2000f, 900f), 0f)
        assertEquals(1100f, scroll(1800f, 2000f, 2000f, 900f), 0f); assertEquals(0f, scroll(300f, 600f, 700f, 900f), 0f)
    }
}
