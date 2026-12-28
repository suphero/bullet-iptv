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
    private val font by lazy { Typeface.createFromAsset(context.assets, "fonts/BricolageGrotesque-Bold.ttf") }

    /** [body] as in slides.blood. Returns at once. */
    fun order(n: Int, body: ByteArray, done: (ByteArray) -> Unit) = line.execute {
        val f = String(body).split("\n")
        if (f.size != 4) return@execute
        val file = try { Native.picture(f[0].toLong().toInt(), f[1].toLong().toInt(), f[2].toLong().toInt())?.let(PosterLoader::get) } catch (_: Exception) { null } // no message: it may hold the address
        try { done(draw(file, f[3])) } catch (_: OutOfMemoryError) { Log.w("IPTV", "SLIDE $n no memory") }
    }

    fun draw(file: ByteArray?, title: String): ByteArray {
        val all = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(all)
        c.drawColor(GROUND)
        val img = file?.let(::open)
        var x = LEFT
        if (img != null) {
            ground(c, img)
            val at = RectF(LEFT, (H - PICTURE_H) / 2, LEFT + PICTURE_W, (H + PICTURE_H) / 2)
            c.save()
            c.clipPath(Path().apply { addRoundRect(at, 28f, 28f, Path.Direction.CW) })
            c.drawBitmap(img, null, placed(img, at), SMOOTH)
            c.restore()
            img.recycle()
            x += PICTURE_W + 90
        }
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = 88f; color = Color.WHITE }
        val name = StaticLayout.Builder.obtain(title, 0, title.length, ink, (W - LEFT - x).toInt()).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()
        c.save()
        c.translate(x, (H - name.height) / 2f)
        name.draw(c)
        c.restore()
        c.drawBitmap(signature, W - 80f - signature.width, H - 60f - signature.height, null)
        val out = ByteArrayOutputStream()
        all.compress(Bitmap.CompressFormat.JPEG, 86, out)
        all.recycle()
        return out.toByteArray()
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

    /** Fills [at] from the middle of the picture. */
    private fun placed(b: Bitmap, at: RectF): RectF {
        val k = max(at.width() / b.width, at.height() / b.height)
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
        Canvas(small).drawBitmap(now, null, placed(now, RectF(0f, 0f, SMALL_W.toFloat(), SMALL_H.toFloat())), SMOOTH)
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
        val GROUND = Color.rgb(15, 30, 39)
        val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}
