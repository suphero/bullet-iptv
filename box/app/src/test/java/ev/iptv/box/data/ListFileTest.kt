package ev.iptv.box.data

import ev.iptv.box.data.ListFile.Outcome.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class ListFileTest {
    @get:Rule val tmp = TemporaryFolder()
    private val f by lazy { ListFile(tmp.root) }
    private fun text(n: Int, tag: String = "") = "#EXTM3U\n" + (1..n).joinToString("") { "#EXTINF:-1 group-title=\"TR\",Film $it$tag\nhttp://h/$it\n" }
    private fun ListFile.give(s: String, announced: Long = s.toByteArray().size.toLong(), sha: String? = null) = take(ByteArrayInputStream(s.toByteArray()), announced, sha)
    private fun ListFile.now() = open(0)?.use { String(it.readBytes()) }

    @Test fun theFirstListIsTaken() {
        assertNull(f.now()); assertEquals(TAKEN, f.give(text(10)))
        assertEquals(text(10), f.now()); assertEquals(1, f.meta.version); assertEquals(10, f.meta.count); assertEquals(text(10).length.toLong(), f.meta.size)
    }
    @Test fun itIsStillThereAfterARestart() { f.give(text(10)); val g = ListFile(tmp.root); assertEquals(f.meta, g.meta); assertEquals(text(10), g.now()) }
    @Test fun sameContentChangesNothing() { f.give(text(10)); val m = f.meta; assertEquals(SAME, f.give(text(10))); assertEquals(m, f.meta) }
    @Test fun shorterThanAnnouncedIsRefused() { f.give(text(10)); assertEquals(CUT, f.give(text(12), announced = 5000)); assertEquals(text(10), f.now()) }
    @Test fun halfTheEntriesAsks() {
        f.give(text(100)); assertEquals(TAKEN, f.give(text(50, "a"))); assertEquals(ASK, f.give(text(24)))
        assertEquals(text(50, "a"), f.now()); assertEquals(24, f.asked); assertTrue(f.accept()); assertEquals(text(24), f.now()); assertNull(f.asked)
    }
    /** Without a length nobody can say whether the end is missing. */
    @Test fun aLittleLessAsksWhenNoLengthWasAnnounced() { f.give(text(100)); assertEquals(ASK, f.give(text(94), announced = -1)); assertEquals(TAKEN, f.give(text(96, "b"), announced = -1)) }
    @Test fun aWaitingListIsForgottenByTheNextOne() { f.give(text(100)); f.give(text(10)); assertEquals(TAKEN, f.give(text(99))); assertNull(f.asked); assertFalse(f.accept()); assertEquals(text(99), f.now()) }
    @Test fun whatIsNoListIsRefused() {
        f.give(text(10))
        assertEquals(NOT_A_LIST, f.give("<html>login</html>")); assertEquals(EMPTY, f.give("")); assertEquals(EMPTY, f.give("#EXTM3U\n")); assertEquals(text(10), f.now())
    }
    /** The length was not told, or was that of the cut file: the end itself shows it. */
    @Test fun anEntryWithoutItsAddressAtTheEndIsCut() {
        f.give(text(100)); val cut = text(99, "a") + "#EXTINF:-1 group-title=\"TR\",Film 1"
        assertEquals(CUT, f.give(cut)); assertEquals(CUT, f.give(cut, announced = -1)); assertEquals(CUT, f.give(cut + "\n")); assertEquals(text(100), f.now())
    }
    /** The phones take one, so the box must too, or they would offer it for ever. */
    @Test fun aListWithoutTheFirstLineIsTaken() = assertEquals(TAKEN, f.give(text(5).removePrefix("#EXTM3U\n")))
    /** Some lists are nothing but addresses, one on each line. */
    @Test fun aPlainListOfAddressesIsTaken() { assertEquals(TAKEN, f.give("http://h/1.ts\nhttp://h/2.ts\n")); assertEquals(2, f.meta.count) }
    /** The phones ask about a last line that is unlike the others, so the box does too. */
    @Test fun aLastAddressThatIsCutIsAskedAbout() {
        val whole = (1..30).joinToString("") { "#EXTINF:-1,K$it\nhttp://h/live/u/p/$it.ts\n" }
        assertEquals(ASK, f.give(whole + "#EXTINF:-1,Son\nhttp://h/li", announced = -1))
    }
    @Test fun aListLongerThanAPieceIsCountedWhole() { assertEquals(TAKEN, f.give(text(30000))); assertEquals(30000, f.meta.count) }
    @Test fun aMarkAtTheStartIsNoHarm() = assertEquals(TAKEN, f.give("\uFEFF" + text(3)))
    @Test fun aHalfSentListIsNotKept() {
        f.give(text(10))
        val breaks = object : InputStream() { var n = 0; override fun read(): Int = if (n++ < 40) 'x'.code else throw IOException("http://secret/user/pass") }
        assertEquals(IO, f.take(breaks, 100, null)); assertEquals(text(10), f.now()); assertEquals(1, ListFile(tmp.root).meta.version)
        assertEquals(1, tmp.root.listFiles()!!.count { it.name.endsWith(".m3u") })
    }
    private fun answer(url: String) = """[{"name":"Dizi","cover":"$url"}]""".toByteArray()
    private fun line(url: String) = "#X-SERIES-COVER:$url Dizi\n"
    private fun ListFile.fetch(s: String, answer: ByteArray) = take(ByteArrayInputStream(s.toByteArray()), s.toByteArray().size.toLong(), null) { answer }
    @Test fun theCoversOfAnAccountGoBehindItsList() {
        assertEquals(TAKEN, f.fetch(text(10), answer("http://p/1.jpg"))); val all = text(10) + line("http://p/1.jpg")
        assertEquals(all, f.now()); assertEquals(10, f.meta.count); assertEquals(all.length.toLong(), f.meta.size); assertEquals(SAME, f.fetch(text(10), answer("http://p/1.jpg")))
        assertEquals(java.security.MessageDigest.getInstance("SHA-256").digest(all.toByteArray()).joinToString("") { "%02x".format(it) }, f.meta.sha)
        // Given to another device and taken there, it is the same list.
        val other = ListFile(tmp.newFolder()); assertEquals(TAKEN, other.give(all, sha = f.meta.sha)); assertEquals(all, other.now())
    }
    @Test fun withoutAnAnswerTheLastCoversStay() {
        assertEquals(TAKEN, f.fetch(text(10), ByteArray(0))); assertEquals(text(10), f.now())
        f.fetch(text(10), answer("http://p/1.jpg")); assertEquals(SAME, f.fetch(text(10), ByteArray(0))); assertEquals(SAME, f.fetch(text(10), "<html>".toByteArray()))
        assertEquals(TAKEN, ListFile(tmp.root).fetch(text(11), ByteArray(0))); assertEquals(text(11) + line("http://p/1.jpg"), ListFile(tmp.root).now())
    }
    @Test fun aRefusedListAsksForNoCovers() {
        f.give(text(10)); var asked = 0
        assertEquals(NOT_A_LIST, f.take(ByteArrayInputStream("<html>".toByteArray()), 6, null) { asked++; ByteArray(0) })
        assertEquals(CUT, f.take(ByteArrayInputStream(text(9).toByteArray()), 5000, null) { asked++; ByteArray(0) }); assertEquals(0, asked)
    }
    @Test fun aListWhoseLastLineIsOpenGetsNoCovers() { assertEquals(TAKEN, f.fetch(text(10).trimEnd(), answer("http://p/1.jpg"))); assertEquals(text(10).trimEnd(), f.now()) }
    @Test fun aWrongShaIsRefused() { f.give(text(10)); assertEquals(CUT, f.give(text(11), sha = "0".repeat(64))); assertEquals(text(10), f.now()) }
    @Test fun aRightShaIsTaken() { f.give(text(10)); val sha = f.meta.sha; val g = ListFile(tmp.newFolder()); assertEquals(TAKEN, g.give(text(10), sha = sha)); assertEquals(64, sha.length) }
    @Test fun moreThanTheRoofIsRefused() { val g = ListFile(tmp.newFolder(), roof = 100); assertEquals(TOO_BIG, g.give(text(50))); assertEquals(TOO_BIG, g.give(text(1), announced = 1000)) }
    @Test fun leftoversOfAKillAreRemoved() {
        f.give(text(10)); File(tmp.root, "new.m3u").writeText("half"); File(tmp.root, "list-9.m3u").writeText("half")
        val g = ListFile(tmp.root); assertEquals(text(10), g.now()); assertEquals(1, tmp.root.listFiles()!!.count { it.name.endsWith(".m3u") })
    }
    @Test fun aListIsReadOnFromTheMiddle() { f.give(text(10)); assertEquals(text(10).drop(30), String(f.open(30)!!.readBytes())) }
    /** A phone may still be reading the list that is replaced. */
    @Test fun aReaderKeepsItsList() { f.give(text(10)); val r = f.open(0)!!; f.give(text(20)); assertEquals(text(10), String(r.readBytes())) }
    /** A download takes minutes; the phones and the screen must not wait for it. */
    @Test(timeout = 5000) fun aSlowDownloadHoldsNobodyUp() {
        f.give(text(10)); val gate = java.util.concurrent.CountDownLatch(1); val begun = java.util.concurrent.CountDownLatch(1)
        val slow = object : InputStream() { override fun read(): Int { begun.countDown(); gate.await(); return -1 } }
        val th = Thread { f.take(slow, -1, null) }.apply { start() }; begun.await()
        assertEquals(text(10), f.now()); assertNull(f.asked); assertEquals(BUSY, f.give(text(12)))
        gate.countDown(); th.join(); assertEquals(TAKEN, f.give(text(12)))
    }

    // Packed with gzip

    private fun packed(s: String) = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()
    private fun ListFile.give(b: ByteArray, announced: Long = b.size.toLong(), sha: String? = null) = take(ByteArrayInputStream(b), announced, sha)
    @Test fun aPackedListIsKeptUnpacked() {
        val s = text(3000); val b = packed(s); assertEquals(TAKEN, f.give(b)); assertEquals(s, f.now()); assertEquals(s.length.toLong(), f.meta.size); assertEquals(3000, f.meta.count)
        assertEquals(SAME, f.give(s)); assertEquals(SAME, f.give(b, sha = f.meta.sha)); assertEquals(SAME, f.give(b, announced = -1)); assertEquals(CUT, f.give(b, sha = "0".repeat(64)))
    }
    @Test fun aPackedListThatEndsTooEarlyChangesNothing() {
        f.give(text(10)); val b = packed(text(3000))
        for (n in listOf(3, 12, 500, b.size - 9, b.size - 1)) for (told in listOf(n.toLong(), b.size.toLong(), -1L)) assertEquals("$n $told", CUT, f.give(b.copyOf(n), announced = told))
        assertEquals(CUT, f.give(b, announced = b.size + 1L)); b[b.size / 2] = (b[b.size / 2] + 1).toByte(); assertEquals(CUT, f.give(b)); assertEquals(text(10), f.now())
    }
    /** Two packed files behind each other are one, also where the first ends at the edge of what was read. */
    @Test fun aListPackedInTwoPiecesIsWhole() { val b = packed(text(5)) + packed(text(9, "b").removePrefix("#EXTM3U\n")); assertEquals(TAKEN, f.give(b)); assertEquals(14, f.meta.count) }
    @Test fun aPackedListMayNotGrowPastTheRoof() { val g = ListFile(tmp.root, 10_000); val b = packed(text(3000)); assertTrue(b.size > 100); assertEquals(TOO_BIG, g.give(packed("#EXTM3U\n" + "x".repeat(20_000)))) }
    @Test fun aPackedListThatIsStoppedIsNotCut() { val b = packed(text(3000)); assertEquals(IO, f.take(object : InputStream() { var n = 0; override fun read() = if (n < 900) b[n++].toInt() and 255 else throw IOException("stopped") }, b.size.toLong(), null)) }
}
