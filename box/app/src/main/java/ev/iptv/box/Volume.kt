package ev.iptv.box

import android.content.Context
import android.media.AudioManager
import ev.iptv.box.play.Loudness
import kotlin.math.roundToInt

/** The box's own volume; where that is fixed, [gain] of the player. */
class Volume(context: Context, private val gain: (Float) -> Unit) : Loudness {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    private var asked = 100
    private fun step(level: Int) = (level * most / 100f).roundToInt()

    override var level: Int
        // The box knows only a few steps: what was asked is told back, so that a slider does not jump.
        get() = if (audio.isVolumeFixed) asked else audio.getStreamVolume(AudioManager.STREAM_MUSIC).let { if (step(asked) == it) asked else it * 100 / most }
        set(v) { asked = v; if (audio.isVolumeFixed) gain(v / 100f) else audio.setStreamVolume(AudioManager.STREAM_MUSIC, step(v), 0) }
}
