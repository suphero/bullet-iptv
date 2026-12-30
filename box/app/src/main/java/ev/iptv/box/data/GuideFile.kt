package ev.iptv.box.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** The file's bytes, unpacked when its first bytes are those of gzip, whatever its name says. */
fun unpacked(f: File): InputStream {
    val raw = BufferedInputStream(FileInputStream(f), 64 * 1024)
    try { raw.mark(2); val packed = raw.read() == 0x1f && raw.read() == 0x8b; raw.reset(); return if (packed) GZIPInputStream(raw, 64 * 1024) else raw } catch (e: IOException) { raw.close(); throw e }
}

/**
 * The small programme guide that [make] writes out of the downloaded files. A new one takes the place of the old one
 * only when it is good. [arrived], [missing], [finish] and [drop] are for one thread at a time.
 */
class GuideFile(private val dir: File, private val roof: Long = 100L * 1024 * 1024, /** Null when it would be too big, empty when there is nothing to show. */ private val make: (List<File>) -> ByteArray?) {
    data class Meta(val version: Int = 0, val size: Long = 0, val sha: String = "")
    private val metaFile = File(dir, "guide.json"); private val markFile = File(dir, "marks.json")
    @Volatile var meta = Meta(); private set
    /** Why one of the files was left out of a guide that was taken. */
    @Volatile var partly = ""; private set
    private val parts = ArrayList<File>(); private val reasons = ArrayList<String>()
    val there get() = meta.let { it.size > 0 && file(it).length() == it.size }
    val current: File? get() = meta.let { if (there) file(it) else null }

    init {
        dir.mkdirs()
        try { JSONObject(metaFile.readText()).run { meta = Meta(getInt("version"), getLong("size"), getString("sha")) } } catch (_: IOException) { } catch (_: JSONException) { }
        if (!there) meta = Meta(version = meta.version)
        dir.listFiles()?.forEach { if (it != metaFile && it != markFile && it != file(meta)) it.delete() }
    }

    /** Null when the file can be used. [announced] is the length the sender gave, or -1. */
    fun arrived(input: InputStream, announced: Long): String? {
        val f = File(dir, "part-${parts.size}")
        val why = try { if (announced > roof) "too_big" else save(input, f, announced) ?: look(f) } catch (_: IOException) { "io" }
        if (why == null) parts += f else f.delete()
        return why
    }
    fun missing(why: String) { reasons += why }
    fun drop() { parts.forEach { it.delete() }; parts.clear(); reasons.clear() }

    /** Makes the guide out of what arrived. Null when there is one now. */
    fun finish(): String? {
        try {
            if (parts.isEmpty()) return reasons.firstOrNull() ?: "io"
            val small = try { make(parts.toList()) ?: return "too_big" } catch (_: Exception) { return "io" }
            if (small.isEmpty()) return "not_a_guide"
            val m = Meta(meta.version + 1, small.size.toLong(), MessageDigest.getInstance("SHA-256").digest(small).joinToString("") { "%02x".format(it) })
            if (m.sha != meta.sha || !there) try { use(small, m) } catch (_: IOException) { return "io" }
            partly = reasons.firstOrNull() ?: ""
            return null
        } finally { drop() }
    }

    @Synchronized fun clear() { val m = meta; meta = Meta(m.version); if (m.size > 0) file(m).delete() }
    /** What the senders of the files said to tell them from others, and when they came. The addresses are not to be told from it. */
    fun mark(urls: List<String>, now: Long, marks: List<String>) {
        try { markFile.writeText(JSONObject().put("of", urls.hashCode()).put("at", now).put("marks", JSONArray(marks)).toString()) } catch (_: IOException) { markFile.delete() }
    }
    /** Null when the files have to be fetched anyway: others, a day old, or gone. */
    fun marks(urls: List<String>, now: Long): List<String>? = try {
        val m = JSONObject(markFile.readText()); val all = m.getJSONArray("marks")
        if (there && m.getInt("of") == urls.hashCode() && now - m.getLong("at") in 0 until DAY) List(all.length()) { all.getString(it) } else null
    } catch (_: IOException) { null } catch (_: JSONException) { null }
    @Synchronized fun open(): InputStream? = current?.let(::FileInputStream)

    private fun save(input: InputStream, f: File, announced: Long): String? {
        var size = 0L
        FileOutputStream(f).use { out -> val b = ByteArray(64 * 1024); while (true) { val n = input.read(b); if (n < 0) break; size += n; if (size > roof) return "too_big"; out.write(b, 0, n) } }
        return if (announced >= 0 && size != announced) "cut" else null
    }

    /** Reads it to its end: a guide says so at the beginning and closes at the end. */
    private fun look(f: File): String? {
        val b = ByteArray(HEAD); var all = 0L; var tail = ""
        try {
            unpacked(f).use { from ->
                while (true) {
                    var n = 0
                    while (n < b.size) { val k = from.read(b, n, b.size - n); if (k < 0) break; n += k }
                    if (n == 0) break
                    if (all == 0L && "<tv" !in String(b, 0, n, Charsets.ISO_8859_1)) return "not_a_guide"
                    all += n; if (all > roof) return "too_big"
                    tail = (tail + String(b, maxOf(0, n - TAIL), minOf(n, TAIL), Charsets.ISO_8859_1)).takeLast(TAIL)
                }
            }
        } catch (_: IOException) { return "cut" }
        return if (all == 0L) "not_a_guide" else if ("</tv>" !in tail) "cut" else null
    }

    private fun file(m: Meta) = File(dir, "guide-${m.version}.bin")
    @Synchronized private fun use(small: ByteArray, m: Meta) {
        val old = file(meta); val draft = File(dir, "new")
        fun put(b: ByteArray, to: File) { FileOutputStream(draft).use { it.write(b); it.fd.sync() }; if (!draft.renameTo(to)) throw IOException("not kept") }
        put(small, file(m)); put(JSONObject().put("version", m.version).put("size", m.size).put("sha", m.sha).toString().toByteArray(), metaFile)
        meta = m; if (old != file(m)) old.delete()
    }
    private companion object { const val HEAD = 64 * 1024; const val TAIL = 4096; const val DAY = 86_400_000L }
}

/** Fetches the files of a guide, one after the other. */
class GuideFetch(private val file: GuideFile, private val clock: () -> Long = System::currentTimeMillis) {
    /**
     * Returns what stops it. [done] hears why there is no new guide, or null, on a thread of its own. With [look] the files are
     * fetched only when one of them changed; "early" when nobody can say that and the last ones are less than a day old.
     */
    fun start(urls: List<String>, look: Boolean = false, done: (why: String?) -> Unit): () -> Unit {
        val lock = Any(); var stopped = false; var stop: () -> Unit = {}
        val marks = ArrayList<String>()
        fun next(i: Int) {
            synchronized(lock) {
                if (!stopped && i < urls.size) { val d = Download(file::arrived); stop = d.start(urls[i]) { why -> if (why != null) file.missing(why); marks += d.mark; next(i + 1) }; return }
            }
            if (synchronized(lock) { stopped }) { file.drop(); done("stopped") } else done(file.finish().also { if (it == null) file.mark(urls, clock(), if (file.partly.isEmpty()) marks else emptyList()) })
        }
        fun same(i: Int, old: List<String>) {
            synchronized(lock) {
                if (!stopped && i < urls.size) { val d = Download({ _, _ -> null }, look = true); stop = d.start(urls[i]) { if (d.mark == old[i]) same(i + 1, old) else next(0) }; return }
            }
            done(if (synchronized(lock) { stopped }) "stopped" else null)
        }
        val old = if (look) file.marks(urls, clock()) else null
        if (old == null) next(0) else if (old.size != urls.size || "" in old) done("early") else same(0, old)
        return { synchronized(lock) { stopped = true; stop }() }
    }
}
