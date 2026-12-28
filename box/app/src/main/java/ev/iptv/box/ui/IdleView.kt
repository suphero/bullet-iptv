package ev.iptv.box.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** The waiting screen. Asks [invite] every second, so a new code or address shows by itself. */
@SuppressLint("ViewConstructor")
class IdleView(context: Context, private val trouble: () -> Boolean, private val invite: () -> Invite?) : View(context) {
    private var shown: Invite? = null
    private var code: Bitmap? = null
    private var news = ""
    private var newsUntil = 0L
    private var calmSince = SystemClock.elapsedRealtime()
    private val pixels = Paint() // no smoothing: the squares stay sharp
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFFB8C4CE.toInt() }
    private val tick = object : Runnable { override fun run() { if (isShown) refresh(); postDelayed(this, 1000) } }

    init { setBackgroundColor(Color.BLACK) }

    /** Something to read for five seconds in place of the usual line. */
    fun tell(text: String) { news = text; newsUntil = SystemClock.elapsedRealtime() + 5000; wake() }
    fun wake() { calmSince = SystemClock.elapsedRealtime(); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); wake(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    private fun refresh() {
        val now = invite()
        if (now != shown) { shown = now; code = now?.let { draw(it.text()) } }
        invalidate()
    }

    private fun draw(text: String): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 3))
        val dots = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(dots, m.width, m.height, Bitmap.Config.RGB_565)
    }

    override fun onDraw(c: Canvas) {
        val t = SystemClock.elapsedRealtime(); val u = height / 1080f
        val dim = if (t - calmSince > DARK_AFTER_MS) 0.35f else 1f // the box never sleeps, so the screen darkens instead
        big.textSize = 52 * u; small.textSize = 28 * u
        big.color = shade(0xFFFFFFFF.toInt(), dim)
        val side = (320 * u).toInt(); val tall = (380 * u).toInt()
        val (x, y) = Drift.at(t / 60_000, width, height, side, tall, (48 * u).toInt())
        val line = if (t < newsUntil) news else "Hazır, telefondan bir şey seç"
        val at = height / 2f + (t / 60_000 * 3 % 7 - 3) * 24 * u
        c.drawText(line, width / 2f, at, big)
        c.drawText(name, width / 2f, at - 90 * u, small) // moves with the line, so nothing burns in
        val q = code
        if (q == null) c.drawText(if (trouble()) "Bağlantı açılamadı, yeniden deneniyor" else "Kutu ağa bağlı değil", x + side / 2f, y + tall / 2f, small)
        else {
            val step = side / q.width; val s = step * q.width // whole pixels per square
            pixels.alpha = (255 * maxOf(dim, 0.6f)).toInt() // still readable by a camera
            c.drawBitmap(q, null, android.graphics.Rect(x, y, x + s, y + s), pixels)
            c.drawText("Eşleştirmek için okut", x + s / 2f, y + s + 40 * u, small)
        }
    }

    private fun shade(color: Int, by: Float) = Color.rgb((Color.red(color) * by).toInt(), (Color.green(color) * by).toInt(), (Color.blue(color) * by).toInt())

    private val name = context.getString(ev.iptv.box.R.string.app)

    private companion object { const val DARK_AFTER_MS = 5 * 60_000L }
}
