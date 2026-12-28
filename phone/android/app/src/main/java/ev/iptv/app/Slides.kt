package ev.iptv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Draws what a Chromecast shows while nothing plays: a film's poster, its name and how much was watched. */
class Slides(private val context: Context) {
    private val line = Executors.newSingleThreadExecutor()
    private val heavy by lazy { Typeface.createFromAsset(context.assets, "fonts/BricolageGrotesque-Bold.ttf") }
    private val plain by lazy { Typeface.createFromAsset(context.assets, "fonts/HankenGrotesk-Regular.ttf") }

    /** [body] as in slides.blood. Returns at once. */
    fun order(n: Int, body: ByteArray, done: (ByteArray) -> Unit) = line.execute {
        val f = String(body).split("\n")
        if (f.size != 7) return@execute
        val file = try { Native.picture(f[0].toLong().toInt(), f[1].toLong().toInt(), f[2].toLong().toInt())?.let(PosterLoader::get) } catch (_: Exception) { null } // no message: it may hold the address
        try { done(draw(file, f[3] == "1", f[4].toInt() / 1000f, f[5], f[6])) } catch (_: OutOfMemoryError) { Log.w("IPTV", "SLIDE $n no memory") }
    }

    fun draw(file: ByteArray?, whole: Boolean, part: Float, title: String, sub: String): ByteArray {
        val all = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(all)
        c.drawColor(GROUND)
        val img = file?.let(::open)
        var x = LEFT
        if (img != null) {
            ground(c, img)
            val h = if (whole) PICTURE_W else PICTURE_H
            val at = RectF(LEFT, (H - h) / 2, LEFT + PICTURE_W, (H + h) / 2)
            c.save()
            c.clipPath(Path().apply { addRoundRect(at, 28f, 28f, Path.Direction.CW) })
            c.drawColor(RAISED)
            c.drawBitmap(img, null, placed(img, if (whole) RectF(at).apply { inset(40f, 40f) } else at, whole), SMOOTH)
            c.restore()
            img.recycle()
            x += PICTURE_W + 90
        }
        val w = (W - LEFT - x).toInt()
        val name = words(title, heavy, 88f, 255, 3, w)
        val more = if (sub.isEmpty()) null else words(sub, plain, 44f, 204, 1, w)
        var y = (H - name.height - (more?.let { it.height + 20 } ?: 0) - (if (part > 0) 58 else 0)) / 2f
        fun put(l: StaticLayout) { c.save(); c.translate(x, y); l.draw(c); c.restore(); y += l.height }
        put(name)
        more?.let { y += 20; put(it) }
        if (part > 0) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.argb(64, 255, 255, 255)
            c.drawRoundRect(x, y + 48, x + 640, y + 58, 5f, 5f, p)
            p.color = AMBER
            c.drawRoundRect(x, y + 48, x + max(640 * min(part, 1f), 10f), y + 58, 5f, 5f, p)
        }
        val out = ByteArrayOutputStream()
        all.compress(Bitmap.CompressFormat.JPEG, 86, out)
        all.recycle()
        return out.toByteArray()
    }

    private fun words(text: String, font: Typeface, size: Float, alpha: Int, most: Int, w: Int): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = size; color = Color.WHITE; this.alpha = alpha }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, w).setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
    }

    private fun open(file: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(file, 0, file.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        o.inJustDecodeBounds = false
        o.inSampleSize = 1
        while (max(o.outWidth, o.outHeight) / o.inSampleSize > 2 * PICTURE_H) o.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(file, 0, file.size, o)
    }

    /** Fills [at] from the middle of the picture, or shows it whole. */
    private fun placed(b: Bitmap, at: RectF, whole: Boolean): RectF {
        val across = at.width() / b.width
        val down = at.height() / b.height
        val k = if (whole) min(across, down) else max(across, down)
        return RectF(at.centerX() - b.width * k / 2, at.centerY() - b.height * k / 2, at.centerX() + b.width * k / 2, at.centerY() + b.height * k / 2)
    }

    /** The picture over all of it, soft and dark. */
    private fun ground(c: Canvas, img: Bitmap) {
        var now = img
        while (now.width > 2 * SMALL_W) { // by halves, so that no part of it is skipped
            val next = Bitmap.createScaledBitmap(now, now.width / 2, max(now.height / 2, 1), true)
            if (now !== img) now.recycle()
            now = next
        }
        val small = Bitmap.createBitmap(SMALL_W, SMALL_H, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(now, null, placed(now, RectF(0f, 0f, SMALL_W.toFloat(), SMALL_H.toFloat()), false), SMOOTH)
        if (now !== img) now.recycle()
        val p = IntArray(SMALL_W * SMALL_H)
        small.getPixels(p, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H)
        repeat(3) {
            for (y in 0 until SMALL_H) soften(p, y * SMALL_W, SMALL_W, 1)
            for (x in 0 until SMALL_W) soften(p, x, SMALL_H, SMALL_W)
        }
        small.setPixels(p, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H)
        c.drawBitmap(small, null, RectF(0f, 0f, W.toFloat(), H.toFloat()), SMOOTH)
        small.recycle()
        c.drawColor(Color.argb(158, 15, 30, 39))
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
        const val SMALL_W = 128; const val SMALL_H = 72; const val REACH = 9
        const val LEFT = 160f; const val PICTURE_W = 480f; const val PICTURE_H = 720f
        val GROUND = Color.rgb(15, 30, 39); val RAISED = Color.rgb(27, 48, 60); val AMBER = Color.rgb(255, 181, 71)
        val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}
