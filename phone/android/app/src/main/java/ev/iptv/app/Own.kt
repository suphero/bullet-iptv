package ev.iptv.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import ev.iptv.box.play.Item
import ev.iptv.box.play.Phase
import ev.iptv.box.play.Player
import ev.iptv.box.play.Status
import ev.iptv.box.play.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * This device's own player: the one the box has, told what to do by Blood. [under] lies below Blood's screen and holds
 * the picture, [over] above it and holds the subtitles. Main thread only.
 */
@OptIn(UnstableApi::class)
class Own(context: Context, private val tell: (turn: Int, json: ByteArray) -> Unit, private val awake: (Boolean) -> Unit) {
    val under = FrameLayout(context)
    val over = FrameLayout(context)
    private val main = Handler(Looper.getMainLooper())
    private val player = Player(context)
    private val frame = AspectRatioFrameLayout(context)
    private val surface = SurfaceView(context)
    private val subtitles = SubtitleView(context)
    private val box = FrameLayout(context)
    private val density get() = org.bloodlang.ui.BloodView.drawn
    private var turn = 0
    private var open = false

    init {
        under.setBackgroundColor(Color.BLACK)
        frame.addView(surface, MATCH_PARENT, MATCH_PARENT)
        box.addView(frame, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        under.addView(box, MATCH_PARENT, MATCH_PARENT)
        over.addView(subtitles, MATCH_PARENT, MATCH_PARENT)
        subtitles.setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, Typeface.DEFAULT_BOLD))
        subtitles.setApplyEmbeddedStyles(false)
        for (v in listOf<View>(box, frame)) v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> subtitles.post(::settle) }
        surface.visibility = View.GONE
        player.onChange = { say(it) }
        player.steady()
    }

    fun order(turn: Int, json: ByteArray) {
        val o = JSONObject(String(json))
        when (o.getString("t")) {
            "open" -> {
                this.turn = turn
                open = true
                size(o.optInt("size", 1))
                surface.visibility = View.VISIBLE
                player.show(frame, surface, subtitles)
                player.play(Item("own", "", "", o.getString("url"), o.optBoolean("live")), o.optLong("from"))
                main.removeCallbacks(clock); main.postDelayed(clock, 1000)
            }
            "close" -> if (turn == this.turn && open) {
                open = false
                main.removeCallbacks(clock)
                player.stop { }
                player.hide(surface)
                subtitles.setCues(emptyList())
                surface.visibility = View.GONE
                awake(false)
                tell(turn, "{\"t\":\"closed\"}".toByteArray())
            }
            "frame" -> place(o)
            else -> if (turn == this.turn && open) when (o.getString("t")) {
                "pause" -> player.pause()
                "resume" -> player.resume()
                "park" -> player.park()
                "seek" -> player.seek(o.getLong("pos"))
                "audio" -> player.audio(o.getInt("id"))
                "subtitle" -> player.subtitle(o.getInt("id"))
                "subsize" -> size(o.getInt("size"))
            }
        }
    }

    /** For measuring: plays these one after another without sound, `seconds` each, and notes the frames of each. */
    fun measure(urls: List<String>, seconds: Long, turn: Int = 900000) {
        if (urls.isEmpty()) { order(turn - 1, "{\"t\":\"close\"}".toByteArray()); android.util.Log.i("IPTV", "OWN measured"); return }
        player.gain(0f)
        order(turn, JSONObject().put("t", "open").put("url", urls[0]).toString().toByteArray())
        val began = android.os.SystemClock.elapsedRealtime(); var first = 0L
        fun look() { if (player.status().phase == Phase.PLAYING) { first = android.os.SystemClock.elapsedRealtime() - began } else main.postDelayed(::look, 50) }
        look()
        main.postDelayed({
            android.util.Log.i("IPTV", "OWN count first_ms=$first ${player.numbers()} at=${player.status().pos} why=${player.status().why}")
            measure(urls.drop(1), seconds, turn + 1)
        }, seconds * 1000)
    }

    /** The app left the screen: nobody sees the picture, and the sound [goesOn] while [RemoteService] holds the app. */
    fun left(goesOn: Boolean) {
        player.unseen = true
        if (!goesOn && open && player.status().phase in setOf(Phase.PLAYING, Phase.WAITING, Phase.OPENING)) player.pause()
    }
    fun back() { player.unseen = false }

    fun release() { main.removeCallbacks(clock); open = false; player.release() }

    private var chosen = 1
    private fun size(n: Int) { chosen = n.coerceIn(0, 2); settle() }

    /** The subtitles stand on the picture, not on the black around it. A wide picture is small on an upright screen, so there the letters take more of it, as on the iPhone. */
    private fun settle() {
        subtitles.setFractionalTextSize(floatArrayOf(.045f, .058f, .075f)[chosen] * if (box.height > box.width) 1.55f else 1f)
        val x = maxOf(frame.left, 0); val y = maxOf(frame.top, 0); val w = minOf(frame.right, box.width) - x; val h = minOf(frame.bottom, box.height) - y
        if (w <= 0 || h <= 0) return
        val now = subtitles.layoutParams as FrameLayout.LayoutParams
        if (now.width == w && now.height == h && now.leftMargin == box.left + x && now.topMargin == box.top + y) return
        subtitles.layoutParams = FrameLayout.LayoutParams(w, h).apply { leftMargin = box.left + x; topMargin = box.top + y }
    }

    private fun place(o: JSONObject) {
        fun px(k: String) = (o.getDouble(k) * density).toInt()
        box.layoutParams =
            if (o.optInt("full") == 1) FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            else FrameLayout.LayoutParams(px("w"), px("h")).apply { leftMargin = px("x"); topMargin = px("y") }
    }

    private val clock = object : Runnable {
        override fun run() { if (open) { say(player.status()); main.postDelayed(this, 1000) } }
    }

    private fun say(s: Status) {
        if (!open || s.phase == Phase.IDLE) return
        awake(s.phase == Phase.PLAYING || s.phase == Phase.WAITING || s.phase == Phase.OPENING)
        fun list(all: List<Track>) = JSONArray().apply { for (t in all) put(JSONObject().put("id", t.id).put("lang", t.lang).put("name", t.name).put("on", t.on)) }
        tell(turn, JSONObject().put("t", "state").put("phase", s.phase.name.lowercase(java.util.Locale.ROOT)).put("why", s.why?.name?.lowercase(java.util.Locale.ROOT) ?: "")
            .put("sound", s.sound).put("pos", s.pos).put("dur", s.dur).put("audio", list(s.audio)).put("subs", list(s.subs)).toString().toByteArray())
    }
}
