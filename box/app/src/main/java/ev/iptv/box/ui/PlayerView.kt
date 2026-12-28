package ev.iptv.box.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.SurfaceView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView

/** The picture, the subtitles and the bar over them. */
@OptIn(UnstableApi::class)
class PlayerView(context: Context) : FrameLayout(context) {
    val frame = AspectRatioFrameLayout(context)
    val surface = SurfaceView(context)
    val subtitles = SubtitleView(context)
    val bar = InfoBar(context)
    val panel = Panel(context)

    init {
        setBackgroundColor(Color.BLACK)
        frame.addView(surface, MATCH_PARENT, MATCH_PARENT)
        addView(frame, LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        addView(subtitles, MATCH_PARENT, MATCH_PARENT)
        addView(bar, MATCH_PARENT, MATCH_PARENT)
        addView(panel, MATCH_PARENT, MATCH_PARENT)
        panel.visibility = GONE
        subtitles.setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
        subtitles.setApplyEmbeddedStyles(false)
        bar.onShown = { subtitles.setBottomPaddingFraction(if (it) .24f else .07f) }
        subtitles.setBottomPaddingFraction(.07f)
        size(1)
    }

    /** 0 small, 1 normal, 2 large. */
    fun size(n: Int) = subtitles.setFractionalTextSize(floatArrayOf(.045f, .058f, .075f)[n.coerceIn(0, 2)])
}
