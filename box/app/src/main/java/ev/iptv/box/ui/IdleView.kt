package ev.iptv.box.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.StaticLayout
import android.view.View
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import ev.iptv.box.Said
import java.util.concurrent.Executors

/**
 * The waiting screen: films of the list, one after another, with the code to pair with small below the signature, clear of the picture. The code alone,
 * and large, when that is wanted or there is no phone yet. Asks [invite] every second, so a new code or address shows by itself.
 */
@SuppressLint("ViewConstructor")
class IdleView(context: Context, private val trouble: () -> Boolean, private val lonely: () -> Boolean, private val invite: () -> Invite?) : View(context) {
    /** Someone asked for the code. */
    var pairing = false; set(v) { field = v; wake() }
    /** What is shown in turn; then the same ones again in another order. */
    var films: List<Film> = emptyList(); set(v) { field = v; at = 0 }

    private var at = 0
    private var now: Poster? = null
    private var before: Poster? = null
    private var since = 0L
    private var making = false
    private val worker = Executors.newSingleThreadExecutor()
    private val maker by lazy { PosterMaker(context) }
    private val signature by lazy { context.assets.open("signature.png").use(BitmapFactory::decodeStream)!! }

    private var shown: Invite? = null
    private var code: Bitmap? = null
    private var news = ""
    private var newsUntil = 0L
    private var calmSince = SystemClock.elapsedRealtime()
    private val pixels = Paint() // no smoothing: the squares stay sharp
    private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val fade = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bare = Paint().apply { shader = LinearGradient(0f, 0f, 0f, PosterMaker.H.toFloat(), 0xFF16303D.toInt(), 0xFF070E13.toInt(), Shader.TileMode.CLAMP) }
    private val tick = object : Runnable { override fun run() { if (isShown) refresh(); postDelayed(this, 1000) } }

    init { setBackgroundColor(Color.BLACK) }

    /** Something to read for five seconds in place of the usual line. */
    fun tell(text: String) { news = text; newsUntil = SystemClock.elapsedRealtime() + 5000; wake() }
    fun wake() { calmSince = SystemClock.elapsedRealtime(); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); wake(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); worker.shutdownNow(); super.onDetachedFromWindow() }

    private val coded get() = pairing || lonely()

    private fun refresh() {
        val i = invite()
        if (i != shown) { shown = i; code = i?.let { draw(it.text()) } }
        if (!coded && !making && films.isNotEmpty() && (now == null || (films.size > 1 && SystemClock.elapsedRealtime() - since >= EACH_MS))) next()
        invalidate()
    }

    /** Fetches and draws the one that comes next. One whose picture cannot be had is passed over. */
    private fun next() {
        if (at >= films.size) { val last = films.last(); films = films.shuffled().let { if (it[0] === last) it.drop(1) + last else it } }
        val f = films[at++]; making = true
        worker.execute {
            val p = try { Pictures.file(context, f.url)?.let { maker.make(it, f) } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            post {
                making = false
                if (p == null) return@post
                before?.free(); before = now; now = p; since = SystemClock.elapsedRealtime(); invalidate()
            }
        }
    }

    private fun draw(text: String): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
        val dots = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(dots, m.width, m.height, Bitmap.Config.RGB_565)
    }

    override fun onDraw(c: Canvas) {
        val t = SystemClock.elapsedRealtime(); val m = t / 60_000
        c.scale(width / PosterMaker.W.toFloat(), height / PosterMaker.H.toFloat())
        // What stands on the screen for long moves a little every minute, so that nothing burns in.
        val dx = (m * 5 % 7 - 3) * 8f; val dy = (m * 3 % 7 - 3) * 8f
        if (coded) invitation(c, dx, dy) else films(c, t, dx, dy)
        c.drawBitmap(signature, PosterMaker.LEFT - 66 + dx, 84 + dy, null)
        val calm = t - calmSince // the box never sleeps, so the screen darkens instead
        if (coded) { if (calm > 5 * 60_000L) c.drawColor(0x66000000) } // still readable by a camera
        else if (calm > 60 * 60_000L) c.drawColor(0xA6000000.toInt())
    }

    private fun films(c: Canvas, t: Long, dx: Float, dy: Float) {
        val p = now; val old = before
        if (p == null) { c.drawPaint(bare); put(c, maker.words(line(t), maker.heavy, 64f, 255, 3), dx, BOTTOM + dy); return }
        val part = ((t - since) / FADE_MS.toFloat()).coerceIn(0f, 1f)
        if (old != null && part < 1f) { one(c, old, 255, dx, dy, 1 - part * 2); one(c, p, (255 * part).toInt(), dx, dy, part * 2 - 1); postInvalidateOnAnimation() }
        else { if (old != null) { old.free(); before = null }; one(c, p, 255, dx, dy, 1f) }
        code?.let { small(c, it, dx, dy) }
        // Beside the code; the line is only there while it says something new, or for a moment after waking.
        if (t < newsUntil || t - calmSince < HINT_MS || trouble()) {
            val aside = code?.let { side(it) + 2 * RIM + 36 } ?: 0
            val l = maker.words(line(t), maker.plain, 34f, 199, 4, PosterMaker.TEXT_W - aside)
            put(c, l, dx + aside, dy + if (aside == 0) 240f else CARD_TOP + (aside - 36 + l.height) / 2f)
        }
    }
    /** [words]: how much of its text is there; the old one's goes before the new one's comes. */
    private fun one(c: Canvas, p: Poster, alpha: Int, dx: Float, dy: Float, words: Float) {
        fade.alpha = alpha
        c.drawBitmap(p.ground, null, ALL, fade)
        c.drawBitmap(p.picture, (PosterMaker.W - PosterMaker.PICTURE_W).toFloat(), 0f, fade)
        if (words <= 0) return
        val layer = if (words < 1) c.saveLayerAlpha(0f, 300f, 1200f, 1080f, (255 * words).toInt()) else c.save()
        var y = BOTTOM + dy
        p.more?.let { put(c, it, dx, y); y -= it.height + 14 }
        put(c, p.title, dx, y)
        c.restoreToCount(layer)
    }
    private fun side(q: Bitmap) = SMALL / q.width * q.width // whole pixels per square
    /** In the empty part between the signature and the film's name: the right side is the picture's. */
    private fun small(c: Canvas, q: Bitmap, dx: Float, dy: Float) {
        val s = side(q); val left = PosterMaker.LEFT.toInt() + RIM + dx.toInt(); val top = CARD_TOP + RIM + dy.toInt()
        c.drawRoundRect(RectF(left - RIM.toFloat(), top - RIM.toFloat(), left + s + RIM.toFloat(), top + s + RIM.toFloat()), 20f, 20f, card)
        c.drawBitmap(q, null, Rect(left, top, left + s, top + s), pixels)
    }
    private fun put(c: Canvas, l: StaticLayout, dx: Float, bottom: Float) { c.save(); c.translate(PosterMaker.LEFT + dx, bottom - l.height); l.draw(c); c.restore() }

    private fun line(t: Long) = if (t < newsUntil) news else if (trouble()) Said.say("tv.no_link") else Said.say("tv.ready")

    private fun invitation(c: Canvas, dx: Float, dy: Float) {
        c.drawPaint(bare)
        val q = code; val t = SystemClock.elapsedRealtime()
        val below = maker.words(if (t < newsUntil) news else if (q == null) (if (trouble()) Said.say("tv.no_link") else Said.say("tv.off_network")) else Said.say("tv.scan_help") + (if (lonely()) "\n\n" + Said.say("tv.alone_help") else ""), maker.plain, 42f, 199, 7)
        val title = maker.title(Said.say("tv.scan")); val y = 540 + (title.height + 24 + below.height) / 2f + dy
        put(c, below, dx, y); put(c, title, dx, y - below.height - 24)
        if (q == null) return
        val step = 480 / q.width; val s = step * q.width; val left = 1300 + dx.toInt(); val top = 540 - s / 2 + dy.toInt() // whole pixels per square
        c.drawRoundRect(RectF(left - 48f, top - 48f, left + s + 48f, top + s + 48f), 36f, 36f, card)
        c.drawBitmap(q, null, Rect(left, top, left + s, top + s), pixels)
    }

    private companion object {
        const val EACH_MS = 12_000L; const val FADE_MS = 900L; const val HINT_MS = 20_000L; const val BOTTOM = 972f; const val SMALL = 230
        const val RIM = 22; const val CARD_TOP = 208
        val ALL = RectF(0f, 0f, PosterMaker.W.toFloat(), PosterMaker.H.toFloat())
    }
}
