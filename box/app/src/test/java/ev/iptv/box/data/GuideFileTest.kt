package ev.iptv.box.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class GuideFileTest {
    @get:Rule val tmp = TemporaryFolder()
    private val seen = ArrayList<String>()
    /** Stands in for the core: what it was given is the small guide. */
    private val file by lazy { GuideFile(tmp.root) { from -> from.joinToString("|") { f -> unpacked(f).use { String(it.readBytes()) } }.also { seen += it }.toByteArray() } }
    private val good = "<?xml version=\"1.0\"?><tv><programme/></tv>\n"
    private fun packed(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    private fun take(vararg b: ByteArray?): String? { b.forEachIndexed { i, x -> if (x == null) file.missing("not_found") else file.arrived(x.inputStream(), x.size.toLong())?.let(file::missing) }; return file.finish() }

    @Test fun aGoodOneIsTaken() {
        assertNull(take(good.toByteArray())); assertEquals(1, file.meta.version); assertEquals(good, String(file.open()!!.readBytes())); assertEquals(good.length.toLong(), file.meta.size)
        assertNull(take((good + " ").toByteArray())); assertEquals(2, file.meta.version); assertEquals("", file.partly)
        val again = GuideFile(tmp.root) { ByteArray(0) }; assertEquals(file.meta, again.meta); assertTrue(again.there)
    }
    @Test fun theSameOneIsNoNews() { take(good.toByteArray()); assertNull(take(good.toByteArray())); assertEquals(1, file.meta.version) }
    @Test fun packedIsToldByItsBytes() { assertNull(take(packed(good.toByteArray()))); assertEquals(listOf(good), seen) }
    @Test fun aBadOneLeavesTheOld() {
        take(good.toByteArray())
        assertEquals("not_a_guide", take("<html></html>".toByteArray())); assertEquals("not_a_guide", take(ByteArray(0)))
        assertEquals("cut", take(good.take(30).toByteArray())); assertEquals("cut", take(packed(ByteArray(9000) { (it * 7919 % 251).toByte() }.let { good.take(30).toByteArray() + it + "</tv>".toByteArray() }).let { it.copyOf(it.size - 200) }))
        assertEquals("cut", file.arrived(good.toByteArray().inputStream(), 5000)); file.finish()
        assertEquals(1, file.meta.version); assertEquals(good, String(file.open()!!.readBytes()))
    }
    @Test fun oneOfTwoIsEnoughAndTheOtherIsTold() {
        val two = good.replace("programme", "channel")
        assertNull(take(null, two.toByteArray())); assertEquals("not_found", file.partly); assertEquals(listOf(two), seen)
        assertNull(take(good.toByteArray(), "x".toByteArray())); assertEquals("not_a_guide", file.partly); assertEquals(good, seen.last())
        assertNull(take(good.toByteArray(), two.toByteArray())); assertEquals("", file.partly); assertEquals("$good|$two", seen.last())
    }
    @Test fun whenAllFailTheFirstReasonIsGiven() { take(good.toByteArray()); assertEquals("not_found", take(null, "x".toByteArray())); assertEquals(1, file.meta.version) }
    @Test fun tooBigUnpacked() {
        val f = GuideFile(File(tmp.root, "b"), 10_000) { ByteArray(1) }
        assertEquals("too_big", f.arrived(packed(("<tv>" + " ".repeat(20_000) + "</tv>").toByteArray()).inputStream(), -1))
        assertEquals("too_big", f.arrived(ByteArray(0).inputStream(), 20_000))
    }
    @Test fun aGuideWithNothingToShowIsNone() { val f = GuideFile(tmp.root) { ByteArray(0) }; assertNull(f.arrived(good.toByteArray().inputStream(), -1)); assertEquals("not_a_guide", f.finish()); assertFalse(f.there) }
    @Test fun aCoreThatGivesUpChangesNothing() { val f = GuideFile(tmp.root) { throw IllegalStateException("x") }; f.arrived(good.toByteArray().inputStream(), -1); assertEquals("io", f.finish()); assertEquals(0, f.meta.version) }
    @Test fun nothingIsLeftLying() { take(good.toByteArray(), "x".toByteArray()); assertEquals(setOf("guide.json", "guide-1.bin"), tmp.root.list()!!.toSet()) }
}
