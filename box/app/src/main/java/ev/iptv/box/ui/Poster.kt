package ev.iptv.box.ui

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
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.max
import kotlin.math.min

/** A film for the waiting screen: where its picture is, its name, and what goes under it. */
class Film(val url: String, val title: String, val more: String)

/** One film as the waiting screen shows it, made beforehand; the same look as the pictures the phones send to a Chromecast. */
class Poster(val ground: Bitmap, val picture: Bitmap, val title: StaticLayout, val more: StaticLayout?) {
    fun free() { ground.recycle(); picture.recycle() }
}

/** Draws for a screen of 1920 by 1080; a larger one enlarges it. Slow: not for the screen's own thread. */
class PosterMaker(context: Context) {
    val heavy: Typeface = Typeface.createFromAsset(context.assets, "fonts/BricolageGrotesque-Bold.ttf")
    val plain: Typeface = Typeface.createFromAsset(context.assets, "fonts/HankenGrotesk-Regular.ttf")

    fun make(file: ByteArray, f: Film): Poster? {
        val img = open(file) ?: return null
        try { return Poster(ground(img), picture(img), title(f.title), if (f.more.isEmpty()) null else words(f.more, plain, 42f, 199, 1)) } finally { img.recycle() }
    }

    fun title(text: String): StaticLayout {
        val size = floatArrayOf(136f, 112f, 92f).firstOrNull { words(text, heavy, it, 255, 9).lineCount <= if (it > 100f) 2 else 3 } ?: 76f
        return words(text, heavy, size, 255, 3)
    }

    fun words(text: String, font: Typeface, size: Float, alpha: Int, most: Int, width: Int = TEXT_W): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = size; color = Color.WHITE; this.alpha = alpha; letterSpacing = if (size > 60) -0.02f else 0f }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, width).setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setLineSpacing(0f, if (size > 60) .95f else 1f).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).build()
    }

    private fun open(file: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(file, 0, file.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth.toLong() * o.outHeight > 40_000_000) return null
        o.inJustDecodeBounds = false; o.inSampleSize = 1
        while (max(o.outWidth, o.outHeight) / o.inSampleSize > 2 * H) o.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(file, 0, file.size, o)
    }

    /** The picture's own colours over all of it, soft, a little stronger than they are, and dark. */
    private fun ground(img: Bitmap): Bitmap {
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
        return small
    }

    /** For the right edge, as high as the screen, coming out of the ground at its left. */
    private fun picture(img: Bitmap): Bitmap {
        val all = Bitmap.createBitmap(PICTURE_W, H, Bitmap.Config.ARGB_8888); val c = Canvas(all)
        val k = max(PICTURE_W.toFloat() / img.width, H.toFloat() / img.height); val w = img.width * k; val h = img.height * k
        val top = (H - h) * 0.2f // little of it is cut at the top
        c.drawBitmap(img, null, RectF((PICTURE_W - w) / 2, top, (PICTURE_W + w) / 2, top + h), SMOOTH)
        val steps = 16
        val shades = IntArray(steps + 1) { val t = it / steps.toFloat(); Color.argb((255 * t * t * (3 - 2 * t)).toInt(), 0, 0, 0) }
        c.drawPaint(Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN); shader = LinearGradient(0f, 0f, FADE, 0f, shades, null, Shader.TileMode.CLAMP) })
        return all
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

    companion object {
        const val W = 1920; const val H = 1080; const val LEFT = 120f; const val TEXT_W = 960; const val PICTURE_W = 800
        private const val SMALL_W = 128; private const val SMALL_H = 72; private const val REACH = 14; private const val FADE = 420f
        val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}
