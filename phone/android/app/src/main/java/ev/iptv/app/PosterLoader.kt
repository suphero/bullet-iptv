package ev.iptv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.http.HttpResponseCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Fetches the posters Blood asked for. [done] gets a POSTER payload. */
class PosterLoader(context: Context, private val done: (ByteArray) -> Unit) {
    init {
        if (HttpResponseCache.getInstalled() == null) HttpResponseCache.install(File(context.cacheDir, "posters"), 200L shl 20)
        repeat(6) {
            thread(isDaemon = true, name = "poster-$it") {
                val rec = IntArray(2)
                while (true) {
                    val url = Native.nextPoster(rec)
                    done(fetch(rec[0], rec[1], url))
                }
            }
        }
    }

    companion object {
        /** By the two bits of the key above the entry's number: a poster, a still, a logo shown whole, a poster for a large place. The host has 16 MB for all. */
        private val SHAPES = arrayOf(Triple(216, 324, false), Triple(256, 144, false), Triple(192, 120, true), Triple(432, 648, false))
        private const val MAX_BYTES = 5 shl 20

        /** The width is 0 when there is no usable picture. */
        private fun fetch(rec: Int, version: Int, url: String?): ByteArray {
            val (W, H, whole) = SHAPES[rec shr 28 and 3]
            val picture = try {
                url?.let(::get)?.let { draw(it, W, H, whole) }
            } catch (_: Exception) { // no message: it may hold the address
                null
            }
            val out = ByteBuffer.allocate(12 + (picture?.byteCount ?: 0)).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(rec)
            if (picture != null) {
                out.putShort(picture.width.toShort()).putShort(picture.height.toShort()).putInt(version)
                picture.copyPixelsToBuffer(out)
                picture.recycle()
            } else out.putInt(0).putInt(version)
            return out.array()
        }

        /** The file at an address, from the cache when it is there. Waits. */
        fun get(url: String): ByteArray? {
            val end = System.nanoTime() + 10_000_000_000
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            try {
                if (c.responseCode != 200) return null
                val body = ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val part = ByteArray(16 shl 10)
                    while (true) {
                        val n = input.read(part)
                        if (n < 0) return body.toByteArray()
                        body.write(part, 0, n)
                        if (body.size() > MAX_BYTES || System.nanoTime() > end) { c.disconnect(); return null }
                    }
                }
            } finally {
                c.errorStream?.close()
            }
        }

        /** Fills [most] x [high] from the middle of the picture, or shows it whole. A picture that is smaller makes them smaller. */
        private fun draw(file: ByteArray, most: Int, high: Int, whole: Boolean): Bitmap? {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(file, 0, file.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            o.inJustDecodeBounds = false
            o.inSampleSize = 1
            while (o.outWidth / (o.inSampleSize * 2) >= most && o.outHeight / (o.inSampleSize * 2) >= high) o.inSampleSize *= 2
            val src = BitmapFactory.decodeByteArray(file, 0, file.size, o) ?: return null
            val grown = if (whole) 1f else max(1f, max(most / src.width.toFloat(), high / src.height.toFloat()))
            val W = max(1, (most / grown).roundToInt())
            val H = max(1, (high / grown).roundToInt())
            val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val across = W / src.width.toFloat()
            val down = H / src.height.toFloat()
            val k = if (whole) min(across, down) else max(across, down)
            val w = src.width * k
            val h = src.height * k
            Canvas(out).apply {
                drawColor(Color.rgb(27, 48, 60))
                drawBitmap(src, null, RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            src.recycle()
            return out
        }
    }
}
