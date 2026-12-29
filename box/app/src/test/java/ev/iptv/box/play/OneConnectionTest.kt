package ev.iptv.box.play

import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class OneConnectionTest {
    private val c = OneConnection()
    private fun ask() = c.newCall(Request.Builder().url("http://127.0.0.1:9/").build())

    @Test fun aNewRequestCutsTheOneBefore() { val a = ask(); val b = ask(); assertTrue(a.isCanceled()); assertFalse(b.isCanceled()); c.cut(); assertTrue(b.isCanceled()) }
    /** HLS asks for its list and its pieces side by side. */
    @Test fun thePiecesOfOneTitleDoNotCutEachOtherButAreCutTogether() {
        c.several = true; val a = ask(); val b = ask(); assertFalse(a.isCanceled()); assertFalse(b.isCanceled())
        c.cut(); assertTrue(a.isCanceled()); assertTrue(b.isCanceled())
    }
}
