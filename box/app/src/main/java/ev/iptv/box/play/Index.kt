package ev.iptv.box.play

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import java.nio.ByteBuffer

/**
 * How much of a film's index has come. Some films have megabytes of it at their very end, and no picture can be shown
 * before all of it is here; a provider that sends slowly makes that half a minute. Told on the loading thread, asked on the screen's.
 */
class Index(private val clock: () -> Long) {
    private var start = 0L
    private var size = 0L
    private var at = 0L
    private var since = 0L
    private var whole = false

    /** A connection opened at this place of the file. */
    @Synchronized fun from(position: Long) { at = position }
    @Synchronized fun came(bytes: Int) { at += bytes; if (size > 0 && at >= start + size) whole = true }
    /** The index lies there. The same one may be told several times. */
    @Synchronized fun begin(position: Long, bytes: Long) {
        if (position == start && bytes == size) return
        start = position; size = bytes; since = clock(); whole = at >= start + size
    }
    @Synchronized fun clear() { size = 0; whole = false }
    /** Null when there is nothing to tell, also during the first second: a quick one needs no words. */
    @Synchronized fun percent(): Int? = when {
        size == 0L || clock() - since < 1000 -> null
        whole -> 100
        else -> ((at - start) * 100 / size).coerceIn(0, 100).toInt()
    }

    /**
     * Tells the place and the size of a large index before it is read. An MP4's header gives it, and its tables are then read one by one;
     * an AVI's index is the one large thing that is read in one piece.
     */
    @OptIn(UnstableApi::class)
    class Watched(private val inner: Extractor, private val onIndex: (Long, Long) -> Unit) : Extractor {
        private var told = false

        /** An index in front of the film is read here already. */
        override fun sniff(input: ExtractorInput) = inner.sniff(object : ExtractorInput by input {
            override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean) =
                input.peekFully(target, offset, length, allowEndOfInput).also { if (it) header(target, offset, length, input.peekPosition) }
        })
        override fun getSniffFailureDetails() = inner.sniffFailureDetails
        override fun init(output: ExtractorOutput) = inner.init(output)
        override fun read(input: ExtractorInput, seek: PositionHolder) = inner.read(object : ExtractorInput by input {
            override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean) =
                input.readFully(target, offset, length, allowEndOfInput).also { if (it) header(target, offset, length, input.position) }
            override fun readFully(target: ByteArray, offset: Int, length: Int) { if (!told) tell(input.position, length.toLong()); input.readFully(target, offset, length) }
        }, seek)
        private fun header(b: ByteArray, offset: Int, length: Int, end: Long) {
            if (length == 8 && String(b, offset + 4, 4, Charsets.ISO_8859_1) == "moov") tell(end, ByteBuffer.wrap(b, offset, 4).int - 8L)
        }
        private fun tell(at: Long, size: Long) { if (size >= LARGE) { told = true; onIndex(at, size) } }
        override fun seek(position: Long, timeUs: Long) = inner.seek(position, timeUs)
        override fun release() = inner.release()
        override fun getUnderlyingImplementation(): Extractor = inner.underlyingImplementation
    }

    private companion object { const val LARGE = 256 shl 10 }
}
