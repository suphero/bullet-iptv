package ev.iptv.box.ui

import ev.iptv.box.Said
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.text.StaticLayout
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import ev.iptv.box.list.OnAir
import ev.iptv.box.play.Item
import ev.iptv.box.play.Phase
import ev.iptv.box.play.Status

/** At most so many lines of a longer text; null without one. The paint has to stay as it is while they are drawn. */
fun broken(s: String, p: TextPaint, w: Int, most: Int): StaticLayout? =
    if (s.isEmpty()) null else StaticLayout.Builder.obtain(s, 0, s.length, p, w).setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END).build()

/** Title, time and trouble along the bottom of the picture. Shows itself for four seconds after a command. */
class InfoBar(context: Context) : View(context) {
    private var status = Status()
    private var next: Item? = null
    private var countdown: Int? = null
    /** Whether anybody still watches; said in place of the title until a key is pressed. */
    var asking = false
    /** Where a jump with the remote would land. */
    var aim: Long? = null
        set(v) { field = v; if (v != null) poke() else invalidate() }
    /** What the channel shows; [onAsk] is told when it may have changed. */
    var air: OnAir? = null
        set(v) { field = v; asked = false; invalidate() }
    var onAsk: () -> Unit = {}
    private var asked = false
    /** How much of a film's index is here, in percent; asked twice a second while the film opens. */
    var prepared: () -> Int? = { null }
    private var until = 0L
    private var out = -1f
    /** Told how high the bar is when it appears, as a part of the picture, and 0 when it goes, so that the subtitles make room. */
    var onShown: (Float) -> Unit = {}
    /** What the present programme is about, broken into lines; made once for each. */
    private var about: StaticLayout? = null
    private var broken: OnAir? = null
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD0D8DE.toInt() }
    private fun about(a: OnAir, u: Float, w: Float): StaticLayout? {
        if (broken !== a) {
            broken = a; small.textSize = 28 * u
            about = broken(a.about, small, w.toInt(), 2)
        }
        return about
    }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shade: Shader? = null

    fun set(s: Status, next: Item?, countdown: Int?) { status = s; this.next = next; this.countdown = countdown; invalidate() }
    fun poke() { until = SystemClock.elapsedRealtime() + 4000; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        broken = null
        // Dark before the first line begins (.77): a news channel has its white band right behind it.
        shade = LinearGradient(0f, h * .66f, 0f, h.toFloat(), intArrayOf(0, 0xBF000000.toInt(), 0xE6000000.toInt()), floatArrayOf(0f, .32f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val i = status.item ?: return
        val left = until - SystemClock.elapsedRealtime()
        val opening = status.phase == Phase.OPENING || status.phase == Phase.WAITING
        val ready = if (opening) prepared() else null
        if (opening) postInvalidateDelayed(500)
        val trouble = Words.trouble(status, ready)
        val on = left > 0 || trouble != null || status.phase == Phase.PAUSED || status.sound || countdown != null || asking
        val now = System.currentTimeMillis() / 1000
        val a = air?.takeIf { i.live && !it.over(now) }
        val u = height / 1080f; val x = 96 * u; val w = width - 2 * x
        val told = if (on && a != null && a.title.isNotEmpty() && trouble == null && countdown == null && !asking) about(a, u, w) else null
        // The lines about the programme push what stands above them up; without them all is where it was.
        val up = if (told == null) 0f else told.height + 14 * u
        val high = if (on) .24f + up / height else 0f
        if (high != out) { val came = out <= 0f && on; out = high; post { onShown(high) }; if (came && i.live && !asked) { asked = true; post(onAsk) } }
        if (!on) return
        if (a == null && air != null && !asked) { asked = true; post(onAsk) }
        if (left > 0) postInvalidateDelayed(minOf(left, 500))
        c.save(); c.translate(0f, -up)
        fill.shader = shade; c.drawRect(0f, height * .66f, width.toFloat(), height + up, fill); fill.shader = null
        line(c, if (asking) Said.say("tv.still") else i.title, x, 890 * u, 46 * u, 0xFFFFFFFF.toInt(), w)
        val under = if (asking) Said.say("tv.still_help") else countdown?.let { Said.say("tv.next_in", next?.title ?: "", "$it") } ?: trouble ?: i.sub
        if (a == null || a.title.isEmpty() || trouble != null || countdown != null || asking) line(c, under, x, 940 * u, 32 * u, 0xFFD0D8DE.toInt(), w)
        else {
            // The times stay whole however long the title is.
            val times = "   ${Words.hour(a.from)} – ${Words.hour(a.to)}"; text.textSize = 32 * u; val tw = text.measureText(times)
            val end = line(c, a.title, x, 940 * u, 32 * u, 0xFFFFFFFF.toInt(), w - tw)
            line(c, times, end, 940 * u, 32 * u, 0xFFD0D8DE.toInt(), tw + 1)
            fill.color = 0x55FFFFFF; c.drawRoundRect(x, 960 * u, x + w, 964 * u, 2 * u, 2 * u, fill)
            fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(x, 960 * u, x + w * ((now - a.from).toFloat() / (a.to - a.from)).coerceIn(0f, 1f), 964 * u, 2 * u, 2 * u, fill)
        }
        c.restore()
        if (told != null) { c.save(); c.translate(x, 978 * u - up); told.draw(c); c.restore() }
        if (ready != null) {
            fill.color = 0x55FFFFFF; c.drawRoundRect(x, 985 * u, x + w, 991 * u, 6 * u, 6 * u, fill)
            fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(x, 985 * u, x + w * ready / 100, 991 * u, 6 * u, 6 * u, fill)
            return
        }
        if (i.live || status.dur <= 0 || status.sound) {
            if (!i.live) return
            val end = line(c, Said.say("live"), x, 1005 * u, 28 * u, 0xFFFF6B5E.toInt(), w)
            if (a != null && a.next.isNotEmpty()) line(c, Said.say("tv.next_at", Words.hour(a.nextFrom), a.next), end + 28 * u, 1005 * u, 28 * u, 0xFFD0D8DE.toInt(), x + w - end - 28 * u)
            return
        }
        val pos = aim ?: status.pos
        val y = 985 * u; val h = (if (aim != null) 12 else 6) * u
        fill.color = 0x55FFFFFF; c.drawRoundRect(x, y, x + w, y + h, h, h, fill)
        fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(x, y, x + w * (pos.toFloat() / status.dur).coerceIn(0f, 1f), y + h, h, h, fill)
        val sign = if (status.phase == Phase.PAUSED) Said.say("tv.paused") else ""
        line(c, "$sign${Words.time(pos)} / ${Words.time(status.dur)}", x, 1032 * u, 28 * u, 0xFFD0D8DE.toInt(), w)
    }

    /** Returns where the text ends. */
    private fun line(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, w: Float): Float {
        text.textSize = size; text.color = color
        val t = TextUtils.ellipsize(s, text, w, TextUtils.TruncateAt.END).toString()
        c.drawText(t, x, y, text)
        return x + text.measureText(t)
    }
}
