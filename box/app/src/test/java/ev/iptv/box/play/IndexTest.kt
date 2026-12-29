package ev.iptv.box.play

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import org.junit.Assert.*
import org.junit.Test

class IndexTest {
    private var now = 0L
    private val x = Index { now }

    @Test fun saysHowMuchOfALongIndexIsHere() {
        x.from(9_000); x.begin(9_000, 4_000_000); now = 1_500; x.came(1_000_000); assertEquals(25, x.percent())
        x.came(1_000_000); assertEquals(50, x.percent())
    }
    @Test fun aQuickIndexIsNotSpokenOf() { x.from(0); x.begin(0, 4_000_000); x.came(2_000_000); now = 900; assertNull(x.percent()) }
    @Test fun nothingIsSaidBeforeOneIsAskedFor() { now = 5_000; x.from(0); x.came(9_000); assertNull(x.percent()) }
    @Test fun itNeverPassesTheEnd() { x.from(0); x.begin(0, 1_000_000); now = 2_000; x.came(3_000_000); assertEquals(100, x.percent()) }
    /** After a break the connection begins where the index does, or in its middle. */
    @Test fun aNewConnectionCountsFromItsPlace() {
        x.from(500); x.begin(500, 1_000_000); x.came(900_000); now = 2_000
        x.from(500); assertEquals(0, x.percent()); x.from(400_500); assertEquals(40, x.percent())
    }
    /** With the index at the end the film itself is asked for next, from the front. */
    @Test fun itStaysWholeWhenTheFilmIsAskedFor() { x.from(500_000); x.begin(500_000, 1_000_000); now = 2_000; x.came(1_000_000); x.from(40); assertEquals(100, x.percent()) }
    /** The kind of a file is looked for by several readers, each of which finds the index. */
    @Test fun theSameIndexToldAgainChangesNothing() { x.from(0); x.begin(40, 1_000_000); now = 2_000; x.came(500_040); x.begin(40, 1_000_000); assertEquals(50, x.percent()) }
    @Test fun anotherFilmKnowsNothingOfIt() { x.from(0); x.begin(0, 1_000_000); now = 2_000; x.clear(); assertNull(x.percent()) }

    /** What is told while a reader takes these pieces, each at once; the first of a pair says that the data may end there. */
    private fun read(data: ByteArray, vararg pieces: Pair<Boolean, Int>): List<Pair<Long, Long>> {
        val told = mutableListOf<Pair<Long, Long>>(); var at = 0
        val source = DataReader { b, o, n -> if (at == data.size) C.RESULT_END_OF_INPUT else minOf(n, 1000, data.size - at).also { data.copyInto(b, o, at, at + it); at += it } }
        val got = ByteArray(data.size); var to = 0
        val inner = object : Extractor {
            override fun sniff(input: ExtractorInput) = true
            override fun init(output: ExtractorOutput) {}
            override fun read(input: ExtractorInput, seek: PositionHolder): Int {
                for ((end, n) in pieces) { if (end) assertTrue(input.readFully(got, to, n, true)) else input.readFully(got, to, n); to += n }
                return Extractor.RESULT_CONTINUE
            }
            override fun seek(position: Long, timeUs: Long) {}
            override fun release() {}
        }
        Index.Watched(inner) { at, n -> told += at to n }.read(DefaultExtractorInput(source, 0, data.size.toLong()), PositionHolder())
        assertArrayEquals(data, got)
        return told
    }
    private fun box(kind: String, size: Int) = java.nio.ByteBuffer.allocate(size).putInt(size).put(kind.toByteArray()).array()

    /** An AVI's index is read in one piece. */
    @Test fun aLargePieceReadAtOnceIsAnIndex() = assertEquals(listOf(0L to 300_000L), read(ByteArray(300_000), false to 300_000))
    @Test fun aSmallOneIsNot() = assertEquals(emptyList<Pair<Long, Long>>(), read(ByteArray(8), false to 8))
    /** An MP4's is read table by table, but its own header tells the size of them all. */
    @Test fun theTablesOfAnMp4AreOneIndex() = assertEquals(listOf(8L to 999_992L), read(box("moov", 1_000_000), true to 8, false to 400_000, true to 8, false to 599_984))
    @Test fun aSmallIndexOfAnMp4IsNotSpokenOf() = assertEquals(emptyList<Pair<Long, Long>>(), read(box("moov", 9_000), true to 8, false to 8_992))
    @Test fun thePictureOfAnMp4IsNotItsIndex() = assertEquals(emptyList<Pair<Long, Long>>(), read(box("mdat", 1_000_000), true to 8, true to 999_992))
    /** An index in front is read while the kind of the file is still being looked for. */
    @Test fun anIndexIsSeenWhileSniffing() {
        val told = mutableListOf<Pair<Long, Long>>(); val data = box("ftyp", 32) + box("moov", 1_000_000); var at = 0
        val source = DataReader { b, o, n -> minOf(n, 1000, data.size - at).also { data.copyInto(b, o, at, at + it); at += it } }
        val inner = object : Extractor {
            override fun sniff(input: ExtractorInput): Boolean { val h = ByteArray(8); input.peekFully(h, 0, 8, true); input.advancePeekPosition(24); input.peekFully(h, 0, 8, true); return true }
            override fun init(output: ExtractorOutput) {}
            override fun read(input: ExtractorInput, seek: PositionHolder) = Extractor.RESULT_CONTINUE
            override fun seek(position: Long, timeUs: Long) {}
            override fun release() {}
        }
        assertTrue(Index.Watched(inner) { p, n -> told += p to n }.sniff(DefaultExtractorInput(source, 0, data.size.toLong())))
        assertEquals(listOf(40L to 999_992L), told)
    }
}
