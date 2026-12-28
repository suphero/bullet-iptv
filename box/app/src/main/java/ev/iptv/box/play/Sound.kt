package ev.iptv.box.play

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10

/** Decodes every sound on the box and sends plain stereo to the TV, so that the volume always works. */
@OptIn(UnstableApi::class)
class Sound(context: Context) : DefaultRenderersFactory(context) {
    val meter = Meter()

    // Our decoder first: the box's own one plays AC3 films about 15 dB quieter than everything else.
    init { setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER) }

    @Suppress("DEPRECATION") // the TV's own abilities are left out on purpose
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        val mixer = ChannelMixingAudioProcessor()
        for (n in 1..8) mixer.putChannelMixingMatrix(ChannelMixingMatrix(n, 2, toStereo(n)))
        return DefaultAudioSink.Builder().setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
            .setAudioProcessors(arrayOf(mixer, TeeAudioProcessor(meter))).build()
    }

    companion object {
        /** One row per speaker: how much of it goes left and right. The centre, where people speak, is 3 dB down. */
        fun toStereo(channels: Int): FloatArray {
            val left = floatArrayOf(.7f, 0f); val right = floatArrayOf(0f, .7f); val middle = floatArrayOf(.5f, .5f)
            val low = floatArrayOf(0f, 0f); val backL = floatArrayOf(.35f, 0f); val backR = floatArrayOf(0f, .35f); val back = floatArrayOf(.25f, .25f)
            val rows = when (channels) {
                1 -> listOf(floatArrayOf(1f, 1f))
                2 -> listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))
                3 -> listOf(left, right, middle)
                4 -> listOf(left, right, backL, backR)
                5 -> listOf(left, right, middle, backL, backR)
                6 -> listOf(left, right, middle, low, backL, backR)
                7 -> listOf(left, right, middle, low, back, backL, backR)
                else -> listOf(left, right, middle, low, backL, backR, backL, backR)
            }
            return rows.flatMap { it.toList() }.toFloatArray()
        }
    }

    /** Loudness of what goes to the TV since the last [take]; tells sound from silence without a listener. */
    class Meter : TeeAudioProcessor.AudioBufferSink {
        private var sum = 0.0
        private var count = 0L

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {}
        @Synchronized override fun handleBuffer(buffer: ByteBuffer) {
            val s = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
            var i = 0
            while (i < s.limit()) { val v = s.get(i) / 32768.0; sum += v * v; count++; i += 16 } // a sixteenth is enough
        }
        /** In dB below full scale; null when nothing was played. */
        @Synchronized fun take(): Double? = (if (count == 0L) null else 10 * log10(sum / count + 1e-12)).also { sum = 0.0; count = 0 }
    }
}
