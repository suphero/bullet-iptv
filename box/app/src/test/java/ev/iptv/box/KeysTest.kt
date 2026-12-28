package ev.iptv.box

import ev.iptv.box.play.*
import org.junit.Assert.*
import org.junit.Test

class KeysTest {
    private val did = ArrayList<String>()
    private val timers = ArrayList<Pair<Long, () -> Unit>>(); private var t = 0L
    private var now = Status(film, Phase.PLAYING, pos = 600_000, dur = 3_600_000)
    private var list = 1
    private var open = false
    private val k = Keys(object : Keys.Hands {
        override fun status() = now
        override fun count() = list
        override fun toggle() { did += "toggle" }
        override fun seek(ms: Long) { did += "seek $ms" }
        override fun step(by: Int) { did += "step $by" }
        override fun stop() { did += "stop" }
        override fun poke() { did += "poke" }
        override fun aim(ms: Long?) { did += "aim $ms" }
        override fun tracks() { did += "tracks" }
        override fun episodes() { did += "episodes" }
    }) { ms, f -> val e = (t + ms) to f; timers += e; { timers -= e } }

    private fun pass(ms: Long) { t += ms; timers.filter { it.first <= t }.also { timers -= it.toSet() }.forEach { it.second() } }
    private fun said() = did.toList().also { did.clear() }

    @Test fun ok_pauses_a_film_once_however_long_it_is_held() { k.press(Key.OK, 0); k.press(Key.OK, 1); k.press(Key.OK, 2); assertEquals(listOf("toggle"), said()) }
    @Test fun ok_shows_what_channel_it_is() { now = channel; k.press(Key.OK, 0); assertEquals(listOf("poke"), said()) }

    @Test fun presses_after_each_other_are_one_jump() {
        k.press(Key.RIGHT, 0); pass(300); k.press(Key.RIGHT, 0); pass(300); k.press(Key.LEFT, 0); k.press(Key.RIGHT, 0)
        assertEquals(listOf("aim 610000", "aim 620000", "aim 610000", "aim 620000"), said())
        pass(700); assertEquals(listOf("seek 620000", "aim null"), said())
        pass(5000); assertEquals(emptyList<String>(), said())
    }
    @Test fun holding_goes_faster() {
        for (i in 0..40) k.press(Key.RIGHT, i)
        val far = said().last().removePrefix("aim ").toLong() - 600_000
        assertTrue("$far", far > 41 * 10_000L)
    }
    @Test fun a_jump_stays_inside_the_film() {
        now = now.copy(pos = 5_000); k.press(Key.LEFT, 0); assertEquals(listOf("aim 0"), said()); pass(700); said()
        now = now.copy(pos = 3_599_000); k.press(Key.RIGHT, 0); assertEquals(listOf("aim 3595000"), said()) // not onto the end, which would start the next episode
    }
    @Test fun a_jump_is_dropped_when_something_else_began() {
        k.press(Key.RIGHT, 0); now = now.copy(item = Item("other", "Other", "", "http://x/o", false)); said(); pass(700); assertEquals(listOf("aim null"), said())
    }
    @Test fun no_jump_where_the_length_is_unknown_or_live() {
        now = now.copy(dur = 0); k.press(Key.RIGHT, 0); assertEquals(listOf("poke"), said())
        now = channel; k.press(Key.RIGHT, 0); pass(700); assertEquals(listOf("poke"), said())
    }
    @Test fun up_and_down_change_the_channel_one_at_a_time() {
        now = channel; list = 9
        k.press(Key.UP, 0); k.press(Key.UP, 1); k.press(Key.UP, 2); k.press(Key.DOWN, 0); assertEquals(listOf("step 1", "step -1"), said())
    }
    @Test fun up_and_down_open_the_panels_of_a_film() {
        list = 8; k.press(Key.UP, 0); k.press(Key.DOWN, 0); assertEquals(listOf("tracks", "episodes"), said())
        list = 1; k.press(Key.DOWN, 0); assertEquals(listOf("poke"), said())
    }
    @Test fun back_stops_and_first_drops_a_jump() {
        k.press(Key.RIGHT, 0); said(); k.press(Key.BACK, 0); assertEquals(listOf("aim null"), said())
        pass(700); assertEquals(emptyList<String>(), said())
        k.press(Key.BACK, 0); k.press(Key.BACK, 1); assertEquals(listOf("stop"), said())
    }
    @Test fun ok_ends_a_jump_at_once() { k.press(Key.RIGHT, 0); said(); k.press(Key.OK, 0); assertEquals(listOf("seek 610000", "aim null"), said()); pass(700); assertEquals(emptyList<String>(), said()) }

    private companion object {
        val film = Item("f", "Film", "", "http://x/f", false)
        val channel = Status(Item("c", "Channel", "", "http://x/c", true), Phase.PLAYING)
    }
}
