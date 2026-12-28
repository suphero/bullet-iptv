package ev.iptv.box.ui

import ev.iptv.box.Key
import org.junit.Assert.*
import org.junit.Test

class MenuTest {
    private val did = ArrayList<String>()
    private fun column(name: String, n: Int, on: Int) = Menu.Column(name, List(n) { i -> Menu.Row("$name$i", i == on) { did += "$name$i" } })

    @Test fun it_opens_at_what_is_on() { val m = Menu(listOf(column("a", 5, 3), column("b", 2, 0))); assertEquals(0 to 3, m.column to m.row) }
    @Test fun up_and_down_stay_inside() {
        val m = Menu(listOf(column("a", 3, 0)))
        m.press(Key.UP); assertEquals(0, m.row); repeat(9) { m.press(Key.DOWN) }; assertEquals(2, m.row)
    }
    @Test fun each_column_keeps_its_place() {
        val m = Menu(listOf(column("a", 5, 3), column("b", 9, 6)))
        m.press(Key.RIGHT); assertEquals(1 to 6, m.column to m.row); m.press(Key.DOWN); m.press(Key.RIGHT); m.press(Key.LEFT); assertEquals(0 to 3, m.column to m.row)
        m.press(Key.RIGHT); assertEquals(7, m.row)
    }
    @Test fun ok_does_the_row() { val m = Menu(listOf(column("a", 3, 1))); m.press(Key.DOWN); m.press(Key.OK); assertEquals(listOf("a2"), did) }
    @Test fun a_column_without_rows_is_never_entered() { val m = Menu(listOf(column("a", 0, 0), column("b", 2, 1))); assertEquals(1, m.column); m.press(Key.LEFT); assertEquals(1, m.column); m.press(Key.OK); assertEquals(listOf("b1"), did) }
    @Test fun new_marks_keep_the_place() { val m = Menu(listOf(column("a", 4, 0))); repeat(3) { m.press(Key.DOWN) }; val n = Menu(listOf(column("a", 4, 3)), m); assertEquals(3, n.row); assertEquals(0, Menu(listOf(column("a", 1, 0)), m).row) }
    /** Twelve rows fit: the chosen one stays in sight with one after it, and the list does not jump about. */
    @Test fun the_window_follows_the_chosen_row() {
        assertEquals(0, Menu.top(0, 3, 40, 12)); assertEquals(0, Menu.top(0, 10, 40, 12)); assertEquals(1, Menu.top(0, 11, 40, 12)); assertEquals(28, Menu.top(20, 39, 40, 12))
        assertEquals(19, Menu.top(28, 20, 40, 12)); assertEquals(0, Menu.top(5, 0, 40, 12)); assertEquals(0, Menu.top(7, 2, 5, 12))
    }
}
