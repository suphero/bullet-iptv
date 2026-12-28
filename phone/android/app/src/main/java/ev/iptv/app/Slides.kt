package ev.iptv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Draws what a Chromecast shows while nothing plays: a film's poster and its name. */
class Slides(private val context: Context) {
    private val line = Executors.newSingleThreadExecutor()
    /** The app's logo and name. */
    private val signature by lazy { context.assets.open("signature.png").use(BitmapFactory::decodeStream)!! }
    private val heavy by lazy { Typeface.createFromAsset(context.assets, "fonts/BricolageGrotesque-Bold.ttf") }
    private val plain by lazy { Typeface.createFromAsset(context.assets, "fonts/HankenGrotesk-Regular.ttf") }

    /** [body] as in slides.blood. Returns at once. */
    fun order(n: Int, body: ByteArray, done: (ByteArray) -> Unit) = line.execute {
        val f = String(body).split("\n")
        if (f.size != 5) return@execute
        val file = try { Native.picture(f[0].toLong().toInt(), f[1].toLong().toInt(), f[2].toLong().toInt())?.let(PosterLoader::get) } catch (_: Exception) { null } // no message: it may hold the address
        try { done(draw(file, f[3], f[4])) } catch (_: OutOfMemoryError) { Log.w("IPTV", "SLIDE $n no memory") }
    }

    /** [more] goes under the title, smaller. Without a file, the words alone. */
    fun draw(file: ByteArray?, title: String, more: String): ByteArray {
        val all = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(all)
        c.drawColor(GROUND)
        file?.let(::open)?.let {
            ground(c, it)
            poster(c, it)
            it.recycle()
        }
        var y = H - 108f
        if (more.isNotEmpty()) {
            val l = words(more, plain, 42f, 199, 1)
            y -= l.height
            put(c, l, y)
            y -= 14
        }
        val size = floatArrayOf(136f, 112f, 92f).firstOrNull { words(title, heavy, it, 255, 9).lineCount <= if (it > 100f) 2 else 3 } ?: 76f
        val l = words(title, heavy, size, 255, 3)
        put(c, l, y - l.height)
        c.drawBitmap(signature, LEFT - 66, 84f, null)
        val out = ByteArrayOutputStream()
        all.compress(Bitmap.CompressFormat.JPEG, 90, out)
        all.recycle()
        return out.toByteArray()
    }

    private fun put(c: Canvas, l: StaticLayout, y: Float) {
        c.save()
        c.translate(LEFT, y)
        l.draw(c)
        c.restore()
    }

    private fun words(text: String, font: Typeface, size: Float, alpha: Int, most: Int): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = size; color = Color.WHITE; this.alpha = alpha; letterSpacing = if (size > 60) -0.02f else 0f }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, TEXT_W).setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setLineSpacing(0f, if (size > 60) 0.86f else 1f).build()
    }

    private fun open(file: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(file, 0, file.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        o.inJustDecodeBounds = false
        o.inSampleSize = 1
        while (max(o.outWidth, o.outHeight) / o.inSampleSize > 2 * H) o.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(file, 0, file.size, o)
    }

    /** The picture's own colours over all of it, soft, a little stronger than they are, and dark. */
    private fun ground(c: Canvas, img: Bitmap) {
        var now = img
        while (now.width > 2 * SMALL_W) { // by halves, so that no part of it is skipped
            val next = Bitmap.createScaledBitmap(now, now.width / 2, max(now.height / 2, 1), true)
            if (now !== img) now.recycle()
            now = next
        }
        val small = Bitmap.createBitmap(SMALL_W, SMALL_H, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(now, null, RectF(0f, 0f, SMALL_W.toFloat(), SMALL_H.toFloat()), SMOOTH)
        if (now !== img) now.recycle()
        val p = IntArray(SMALL_W * SMALL_H)
        small.getPixels(p, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H)
        repeat(3) {
            for (y in 0 until SMALL_H) soften(p, y * SMALL_W, SMALL_W, 1)
            for (x in 0 until SMALL_W) soften(p, x, SMALL_H, SMALL_W)
        }
        for (i in p.indices) {
            val r = Color.red(p[i]); val g = Color.green(p[i]); val b = Color.blue(p[i])
            val grey = (r * 54 + g * 183 + b * 19) / 256
            fun rich(v: Int) = (grey + (v - grey) * 9 / 5).coerceIn(0, 255) * 2 / 5
            p[i] = Color.rgb(rich(r), rich(g), rich(b))
        }
        small.setPixels(p, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H)
        c.drawBitmap(small, null, RectF(0f, 0f, W.toFloat(), H.toFloat()), SMOOTH)
        small.recycle()
    }

    /** The picture at the right edge, as high as the screen, coming out of the ground at its left. */
    private fun poster(c: Canvas, img: Bitmap) {
        val at = RectF(W - PICTURE_W, 0f, W.toFloat(), H.toFloat())
        val k = max(at.width() / img.width, at.height() / img.height)
        val w = img.width * k; val h = img.height * k
        val top = (H - h) * 0.2f // little of it is cut at the top
        c.saveLayer(at, null)
        c.drawBitmap(img, null, RectF(at.centerX() - w / 2, top, at.centerX() + w / 2, top + h), SMOOTH)
        val steps = 16
        val shades = IntArray(steps + 1) { val t = it / steps.toFloat(); Color.argb((255 * t * t * (3 - 2 * t)).toInt(), 0, 0, 0) }
        c.drawRect(at, Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(at.left, 0f, at.left + FADE, 0f, shades, null, Shader.TileMode.CLAMP)
        })
        c.restore()
    }

    /** Each pixel becomes the mean of those up to [REACH] away along a line of [n], [step] apart. */
    private fun soften(p: IntArray, from: Int, n: Int, step: Int) {
        val was = IntArray(n) { p[from + it * step] }
        var r = 0; var g = 0; var b = 0
        fun add(c: Int, k: Int) { r += k * (c shr 16 and 255); g += k * (c shr 8 and 255); b += k * (c and 255) }
        for (i in -REACH..REACH) add(was[i.coerceIn(0, n - 1)], 1)
        val all = 2 * REACH + 1
        for (i in 0 until n) {
            p[from + i * step] = Color.rgb(r / all, g / all, b / all)
            add(was[min(i + REACH + 1, n - 1)], 1)
            add(was[max(i - REACH, 0)], -1)
        }
    }

    private companion object {
        const val W = 1920; const val H = 1080
        const val SMALL_W = 128; const val SMALL_H = 72; const val REACH = 14
        const val LEFT = 120f; const val TEXT_W = 960; const val PICTURE_W = 800f; const val FADE = 420f
        val GROUND = Color.rgb(15, 30, 39)
        val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}
