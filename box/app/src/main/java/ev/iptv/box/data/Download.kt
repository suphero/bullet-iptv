package ev.iptv.box.data

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import kotlin.concurrent.thread

/** Fetches the list from its address. A reason is one word: exceptions quote addresses, so none of their text is used. */
class Download(private val file: ListFile, private val changed: (ListFile.Outcome) -> Unit) {
    /** Returns what stops it. [done] hears why it did not work, or null, on the thread of the download. */
    fun start(url: String, done: (why: String?) -> Unit): () -> Unit {
        val run = Run()
        thread(name = "list") { done(run.go(url)) }
        return run::stop
    }

    private inner class Run {
        /** Closing a connection from outside does not wake every reader, so the reader looks for itself. */
        private inner class Watched(private val from: InputStream) : InputStream() {
            override fun read(): Int { check(); return from.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int { check(); return from.read(b, off, len) }
            private fun check() { if (stopped) throw IOException("stopped") }
        }
        @Volatile private var line: HttpURLConnection? = null
        @Volatile private var stopped = false
        fun stop() { stopped = true; thread { line?.disconnect() } }

        fun go(first: String): String? {
            var url = URL(first)
            try {
                repeat(6) {
                    if (stopped) return "stopped"
                    val c = (url.openConnection() as HttpURLConnection).also { line = it }
                    try {
                        // Redirects by hand: Java does not go from http to https by itself.
                        c.instanceFollowRedirects = false; c.connectTimeout = 15_000; c.readTimeout = 30_000; c.useCaches = false
                        c.setRequestProperty("Accept-Encoding", "identity") // packed, the length would say nothing about the list
                        when (val code = c.responseCode) {
                            200 -> return why(c)
                            301, 302, 303, 307, 308 -> { url = URL(url, c.getHeaderField("Location") ?: return "unavailable"); if (url.protocol != "http" && url.protocol != "https") return "unavailable" }
                            401, 403 -> return "refused"
                            404, 410 -> return "not_found"
                            else -> return if (code == 429) "refused" else "unavailable"
                        }
                    } finally { c.disconnect() }
                }
                return "unavailable"
            } catch (_: UnknownHostException) { return "no_network" } catch (_: IOException) { return if (stopped) "stopped" else "io" } catch (_: Exception) { return "io" }
        }

        private fun why(c: HttpURLConnection): String? {
            val o = file.take(Watched(c.inputStream), c.contentLengthLong, null)
            if (stopped && o == ListFile.Outcome.IO) return "stopped"
            if (o == ListFile.Outcome.TAKEN || o == ListFile.Outcome.ASK) changed(o)
            return if (o == ListFile.Outcome.TAKEN || o == ListFile.Outcome.SAME || o == ListFile.Outcome.ASK) null else o.name.lowercase()
        }
    }
}
