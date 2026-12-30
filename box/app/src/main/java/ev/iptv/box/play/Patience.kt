package ev.iptv.box.play

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.FallbackOptions
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.io.IOException

/**
 * Media3 asks again by itself: at once, then after 1 to 5 s, and it counts from one again whenever a little data came.
 * Here [wait] says how long, or null when the error is final. Asked on the loading thread; the buffer plays on meanwhile.
 */
@OptIn(UnstableApi::class)
class Patience(private val wait: (IOException) -> Long?) : DefaultLoadErrorHandlingPolicy() {
    /** What Media3 itself calls hopeless, such as damaged data, stays so. */
    override fun getRetryDelayMsFor(info: LoadErrorInfo) = super.getRetryDelayMsFor(info).let { if (it == C.TIME_UNSET) it else wait(info.exception) ?: C.TIME_UNSET }
    /** Another variant of the stream would be asked for at once. */
    override fun getFallbackSelectionFor(options: FallbackOptions, info: LoadErrorInfo) = null
    /** An empty buffer does not cut a wait short. */
    override fun getMinimumLoadableRetryCount(type: Int) = Int.MAX_VALUE
}
