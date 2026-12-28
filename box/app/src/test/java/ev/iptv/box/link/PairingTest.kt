package ev.iptv.box.link

import org.junit.Assert.*
import org.junit.Test

class PairingTest {
    private var t = 0L
    private val p = Pairing { t }

    @Test fun codeWorksOnceAndOnlyForFiveMinutes() {
        val a = p.current().key
        assertTrue(p.take(a)); assertFalse(p.take(a))
        val b = p.current().key; assertNotEquals(a, b)
        t += 300_000; assertFalse(p.take(b))
    }
    @Test fun theTvShowsANewCodeHalfAMinuteBeforeTheOldOneEnds() {
        val a = p.current(); t += 269_999
        assertEquals(a, p.current()); t += 1
        assertNotEquals(a.key, p.current().key)
        t += 29_999; assertTrue(p.take(a.key))
    }
    @Test fun aCodeSeenAtTheLastMomentEndsAtFiveMinutes() { val a = p.current().key; t += 270_000; p.current(); t += 30_000; assertFalse(p.take(a)) }
    @Test fun wrongKeysChangeNothing() {
        val a = p.current().key
        repeat(1000) { assertFalse(p.take("x")) }
        assertEquals(a, p.current().key); assertTrue(p.take(a))
    }
    @Test fun usingOneCodeEndsTheOtherToo() { val a = p.current().key; t += 270_000; val b = p.current().key; assertTrue(p.take(b)); assertFalse(p.take(a)) }
    @Test fun anInvitationWorksOnce() { val a = p.invite().key; assertTrue(p.take(a)); assertFalse(p.take(a)) }
    @Test fun notAfterFiveMinutes() {
        val a = p.invite().key; t += 299_999; val b = p.invite().key
        t += 1; assertFalse(p.take(a)); assertTrue(p.take(b))
        val c = p.invite().key; t += 300_000; assertFalse(p.take(c))
    }
    @Test fun atMostOneOpenInvitation() { val a = p.invite().key; val b = p.invite().key; assertFalse(p.take(a)); assertTrue(p.take(b)) }
    /** A phone that was removed may have asked for one just before. */
    @Test fun aWithdrawnInvitationIsOver() { val tv = p.current().key; val a = p.invite().key; p.withdraw(); assertFalse(p.take(a)); assertTrue(p.take(tv)) }
    @Test fun theTvsCodeAndAnInvitationLeaveEachOtherAlone() {
        val tv = p.current().key; val a = p.invite().key
        assertEquals(tv, p.current().key); assertTrue(p.take(a)); assertEquals(tv, p.current().key)
        val b = p.invite().key; assertTrue(p.take(tv)); assertTrue(p.take(b))
    }
    @Test fun keyHas128Bits() = assertEquals(16, java.util.Base64.getUrlDecoder().decode(p.current().key).size)
}
