package ev.iptv.box.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request

/** Posters and logos. The newest wish comes first, and what went out of sight meanwhile is not fetched. */
class Pictures(context: Context, private val arrived: () -> Unit) {
    private val at = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val kept = object : LruCache<String, Kept>((Runtime.getRuntime().maxMemory() / 4).toInt().coerceAtMost(64 shl 20)) { override fun sizeOf(k: String, v: Kept) = v.b.byteCount }
    /** A picture, how large its file is and how many times smaller it was made. */
    private class Kept(val b: Bitmap, val wide: Int, val high: Int, val by: Int)
    private class Wish(val w: Int, val h: Int, val whole: Boolean)
    /** What could not be had, and when: the network may only have been late. */
    private val lost = HashMap<String, Long>()
    private val lock = Object()
    private val wishes = LinkedHashMap<String, Wish>() // guarded by lock; the last one is the newest
    private val busy = HashSet<String>() // guarded by lock

    init { repeat(4) { thread(name = "pictures", isDaemon = true, priority = Thread.MIN_PRIORITY) { while (true) work() } } }

    /** Null until it is there. It is shown [w] x [h] large, filled or [whole]. One that was made for a smaller place stands in until it is made again. */
    fun get(url: String, w: Int, h: Int, whole: Boolean): Bitmap? {
        val k = kept[url]
        if (k != null && k.by <= smaller(k.wide, k.high, w, h, whole)) return k.b
        lost[url]?.let { if (SystemClock.uptimeMillis() - it < 60_000) return k?.b }
        synchronized(lock) {
            if (url in busy) return k?.b
            val e = wishes.remove(url) // the first episode's picture is often the large one of its series too
            wishes[url] = if (e == null) Wish(w, h, whole) else Wish(maxOf(w, e.w), maxOf(h, e.h), whole && e.whole)
            if (wishes.size > 60) wishes.remove(wishes.keys.first())
            lock.notify()
        }
        return k?.b
    }

    private fun work() {
        val (url, wish) = synchronized(lock) {
            while (wishes.isEmpty()) lock.wait()
            val e = wishes.entries.last(); wishes.remove(e.key); busy += e.key; e.key to e.value
        }
        val b = try { load(url, wish) } catch (_: Exception) { null }
        synchronized(lock) { busy -= url }
        main.post { if (b != null) kept.put(url, b) else { if (lost.size > 5000) lost.clear(); lost[url] = SystemClock.uptimeMillis() }; arrived() }
    }

    private fun load(url: String, wish: Wish): Kept? {
        val data = file(at, url) ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth.toLong() * o.outHeight > 40_000_000) return null
        val wide = o.outWidth; val high = o.outHeight; val by = smaller(wide, high, wish.w, wish.h, wish.whole)
        o.inJustDecodeBounds = false; o.inSampleSize = by
        o.inPreferredConfig = if (o.outMimeType == "image/jpeg") Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeByteArray(data, 0, data.size, o)?.let { it.prepareToDraw(); Kept(it, wide, high, by) }
    }

    companion object {
        /** How many times smaller a picture can be made, by twos, and still not be stretched in its place. */
        fun smaller(wide: Int, high: Int, w: Int, h: Int, whole: Boolean): Int {
            val a = wide / w.coerceAtLeast(1); val d = high / h.coerceAtLeast(1); val most = if (whole) maxOf(a, d) else minOf(a, d)
            var by = 1; while (by * 2 <= most) by *= 2; return by
        }
        private val SIZE = Regex("(?<=://image\\.tmdb\\.org/t/p/w)\\d+(?=/)")
        /** Lists name TMDB's pictures in sizes down to 92 points wide. The same picture is there with 500; larger ones stay. */
        fun sharper(url: String) = SIZE.replace(url) { if (it.value.length < 3 || it.value < "500" && it.value.length == 3) "500" else it.value }
        @Volatile private var web: OkHttpClient? = null
        /** One for all: two caches must not share a folder. */
        private fun web(c: Context) = web ?: synchronized(this) { web ?: OkHttpClient.Builder().cache(Cache(File(c.applicationContext.cacheDir, "pictures"), 150L shl 20)).callTimeout(20, TimeUnit.SECONDS).build().also { web = it } }
        /** The picture as it came; at once when it was fetched before. Not on the screen's own thread. */
        fun file(c: Context, url: String): ByteArray? = web(c).newCall(Request.Builder().url(sharper(url)).build()).execute().use { r ->
            val body = r.body ?: return null
            if (!r.isSuccessful || body.contentLength() > 8 shl 20) return null
            body.source().let { s -> s.request(8L shl 20); s.buffer.readByteArray() }
        }
    }
}
