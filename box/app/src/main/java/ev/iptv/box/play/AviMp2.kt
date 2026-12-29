package ev.iptv.box.play

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.avi.AviExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser

/**
 * Media3's AVI reader drops MPEG layer 2 sound (tag 0x50) without a word. This shows it the tag of layer 3 (0x55),
 * which is packed the same way, and gives the track its right name afterwards.
 */
@OptIn(UnstableApi::class)
class AviMp2(private val avi: Extractor) : Extractor {
    private var patched = false

    override fun sniff(input: ExtractorInput) = avi.sniff(input)
    override fun init(output: ExtractorOutput) = avi.init(object : ExtractorOutput by output {
        override fun track(id: Int, type: Int): TrackOutput {
            val t = output.track(id, type)
            return object : TrackOutput by t {
                override fun format(f: Format) = t.format(if (patched && f.sampleMimeType == MimeTypes.AUDIO_MPEG) f.buildUpon().setSampleMimeType(MimeTypes.AUDIO_MPEG_L2).build() else f)
                override fun durationUs(us: Long) = t.durationUs(us)
            }
        }
    })
    override fun read(input: ExtractorInput, seek: PositionHolder) = avi.read(object : ExtractorInput by input {
        override fun readFully(target: ByteArray, offset: Int, length: Int) { input.readFully(target, offset, length); if (!patched) patched = patch(target, offset, length) }
    }, seek)
    override fun seek(position: Long, timeUs: Long) = avi.seek(position, timeUs)
    override fun release() = avi.release()

    /** The usual readers, with this one around the AVI reader. [onIndex] hears the place and the size of a large index before it is read. */
    class Factory(private val onIndex: (Long, Long) -> Unit, private val usual: DefaultExtractorsFactory = DefaultExtractorsFactory()) : ExtractorsFactory {
        override fun createExtractors() = wrap(usual.createExtractors())
        override fun createExtractors(uri: Uri, headers: Map<String, List<String>>) = wrap(usual.createExtractors(uri, headers))
        override fun setSubtitleParserFactory(f: SubtitleParser.Factory) = apply { usual.setSubtitleParserFactory(f) }
        private fun wrap(all: Array<Extractor>) = Array(all.size) { when (val x = all[it]) { is AviExtractor -> Index.Watched(AviMp2(x), onIndex); is Mp4Extractor, is FragmentedMp4Extractor -> Index.Watched(x, onIndex); else -> x } }
    }

    companion object {
        /** Changes the tag of the first layer 2 track in a header list; true when there was one. */
        fun patch(b: ByteArray, offset: Int, length: Int): Boolean {
            val end = offset + length
            fun word(at: Int, s: String) = at + 4 <= end && s.indices.all { b[at + it] == s[it].code.toByte() }
            for (i in offset until end - 12) {
                if (!word(i, "strh") || !word(i + 8, "auds")) continue
                for (j in i + 12 until end - 9) if (word(j, "strf")) {
                    if (b[j + 8] == 0x50.toByte() && b[j + 9] == 0.toByte()) { b[j + 8] = 0x55; return true }
                    break
                }
            }
            return false
        }
    }
}
