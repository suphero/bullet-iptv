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
    private val kept = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 4).toInt().coerceAtMost(64 shl 20)) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    /** What could not be had, and when: the network may only have been late. */
    private val lost = HashMap<String, Long>()
    private val lock = Object()
    private val wishes = LinkedHashMap<String, Int>() // guarded by lock; the last one is the newest
    private val busy = HashSet<String>() // guarded by lock

    init { repeat(4) { thread(name = "pictures", isDaemon = true, priority = Thread.MIN_PRIORITY) { while (true) work() } } }

    /** Null until it is there. [w] is how wide it is shown. */
    fun get(url: String, w: Int): Bitmap? {
        kept[url]?.let { return it }
        lost[url]?.let { if (SystemClock.uptimeMillis() - it < 60_000) return null }
        synchronized(lock) {
            if (url in busy) return null
            wishes[url] = maxOf(w, wishes.remove(url) ?: 0) // the first episode's picture is often the large one of its series too
            if (wishes.size > 60) wishes.remove(wishes.keys.first())
            lock.notify()
        }
        return null
    }

    private fun work() {
        val (url, w) = synchronized(lock) {
            while (wishes.isEmpty()) lock.wait()
            val e = wishes.entries.last(); wishes.remove(e.key); busy += e.key; e.key to e.value
        }
        val b = try { load(url, w) } catch (_: Exception) { null }
        synchronized(lock) { busy -= url }
        main.post { if (b != null) kept.put(url, b) else { if (lost.size > 5000) lost.clear(); lost[url] = SystemClock.uptimeMillis() }; arrived() }
    }

    private fun load(url: String, w: Int): Bitmap? {
        val data = file(at, url) ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth.toLong() * o.outHeight > 40_000_000) return null
        var by = 1; while (o.outWidth / (by * 2) >= w) by *= 2
        o.inJustDecodeBounds = false; o.inSampleSize = by
        o.inPreferredConfig = if (o.outMimeType == "image/jpeg") Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeByteArray(data, 0, data.size, o)?.also { it.prepareToDraw() }
    }

    companion object {
        @Volatile private var web: OkHttpClient? = null
        /** One for all: two caches must not share a folder. */
        private fun web(c: Context) = web ?: synchronized(this) { web ?: OkHttpClient.Builder().cache(Cache(File(c.applicationContext.cacheDir, "pictures"), 150L shl 20)).callTimeout(20, TimeUnit.SECONDS).build().also { web = it } }
        /** The picture as it came; at once when it was fetched before. Not on the screen's own thread. */
        fun file(c: Context, url: String): ByteArray? = web(c).newCall(Request.Builder().url(url).build()).execute().use { r ->
            val body = r.body ?: return null
            if (!r.isSuccessful || body.contentLength() > 8 shl 20) return null
            body.source().let { s -> s.request(8L shl 20); s.buffer.readByteArray() }
        }
    }
}
