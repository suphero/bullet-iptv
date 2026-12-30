package ev.iptv.box.play

import org.junit.Assert.*
import org.junit.Test

class PositionsTest {
    private var clock = 1_000_000L
    private val shelf = object : Shelf {
        val all = LinkedHashMap<String, Entry>()
        override fun load() = all.values.toList()
        override fun put(e: Entry) { all[e.key] = e }
    }
    private val p = Positions(shelf) { clock }
    private val hour = 3_600_000L

    @Test fun goesOnWhereItWasLeft() { p.save("a", 600_000, hour); assertEquals(600_000, p.resume("a")) }
    @Test fun anUnknownFilmStartsAtTheBeginning() = assertEquals(0, p.resume("x"))
    @Test fun aGlanceIsNotRemembered() { p.save("a", 59_000, hour); assertEquals(0, p.resume("a")) }
    @Test fun afterNinetyFivePercentItIsWatchedAndStartsAgain() {
        p.save("a", hour * 96 / 100, hour); assertEquals(0, p.resume("a")); assertTrue(p.since(0).single().watched)
        p.save("b", hour * 94 / 100, hour); assertEquals(hour * 94 / 100, p.resume("b")); assertFalse(p.since(0).last().watched)
    }
    @Test fun aFilmOfUnknownLengthIsNeverWatched() { p.save("a", 600_000, 0); assertEquals(600_000, p.resume("a")); assertFalse(p.since(0).single().watched) }
    @Test fun sinceGivesOnlyWhatIsNew() {
        p.save("a", 70_000, hour); clock += 5; p.save("b", 70_000, hour)
        val a = p.since(0); assertEquals(listOf("a", "b"), a.map { it.key }); assertEquals(listOf("b"), p.since(a[0].rev).map { it.key })
    }
    /** After a power cut the box believes it is 2017 until the network tells it better. */
    @Test fun aClockThatJumpsBackHidesNothing() { p.save("a", 70_000, hour); val at = p.since(0).single().rev; clock = 5; p.save("b", 70_000, hour); assertEquals(listOf("b"), p.since(at).map { it.key }) }
    @Test fun survivesARestart() { p.save("a", 600_000, hour); assertEquals(600_000, Positions(shelf) { 0 }.resume("a")) }
    /** Watched on a phone while the box was away. */
    @Test fun aLaterPlaceFromAPhoneWins() {
        p.save("a", 600_000, hour); clock += 1000
        assertTrue(p.given("a", 900_000, hour, clock)); assertEquals(900_000, p.resume("a"))
    }
    @Test fun anEarlierPlaceFromAPhoneIsForgotten() {
        p.save("a", 600_000, hour)
        assertFalse(p.given("a", 900_000, hour, clock - 1)); assertEquals(600_000, p.resume("a"))
    }
    @Test fun aPlaceFromAPhoneIsNewForTheOthersThoughItIsOld() {
        p.save("a", 600_000, hour); val rev = p.since(0).single().rev
        p.given("b", 70_000, hour, 5); assertEquals(listOf("b"), p.since(rev).map { it.key }); assertEquals(5L, p.since(rev).single().at)
    }
    /** A phone whose clock is days ahead must not hold its place for ever. */
    @Test fun aPlaceFromTheFutureCountsAsNow() {
        p.given("a", 900_000, hour, clock + 1_000_000); clock += 10; p.save("a", 100_000, hour); assertEquals(100_000, p.resume("a"))
        assertFalse(p.given("a", 900_000, hour, clock - 5))
    }
    /** How episodes are ordered goes the way of the places: the later word counts, on every device. */
    @Test fun theOrderOfEpisodesIsAPlace() {
        p.order(true); val e = p.since(0).single(); assertEquals("-order", e.key); assertEquals(1L, e.pos)
        p.order(false); val f = p.since(e.rev).single(); assertEquals(0L, f.pos); assertTrue(f.at > e.at)
        assertFalse(p.given("-order", 1, 0, e.at)); clock += 1000; assertTrue(p.given("-order", 1, 0, clock)); assertEquals(1L, p.since(0).single().pos)
    }
}
