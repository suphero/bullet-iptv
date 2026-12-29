package ev.iptv.box.data

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * The house's list as the provider gave it. A new one takes the place of the old one only when it is whole.
 * The list holds the subscription: nothing of it is ever logged.
 */
class ListFile(private val dir: File, private val roof: Long = 100L * 1024 * 1024) {
    enum class Outcome { TAKEN, SAME, ASK, EMPTY, NOT_A_LIST, CUT, TOO_BIG, IO, BUSY }
    data class Meta(val version: Int = 0, val size: Long = 0, val sha: String = "", val count: Int = 0)

    private val metaFile = File(dir, "list.json")
    private val new = File(dir, "new.m3u")
    private val waiting = File(dir, "waiting.m3u")
    private var next: Meta? = null
    @Volatile var meta = Meta(); private set
    private val arriving = java.util.concurrent.atomic.AtomicBoolean()
    /** Whether the list can be given: its file may be lost while what is known of it is not. */
    val there get() = meta.let { it.size > 0 && file(it).length() == it.size }
    /** The list itself, null without one. */
    val current: File? get() = meta.let { if (there) file(it) else null }
    /** How many entries the list has that waits for a person's word. */
    val asked get() = synchronized(this) { next?.count }

    init {
        dir.mkdirs()
        try { JSONObject(metaFile.readText()).run { meta = Meta(getInt("version"), getLong("size"), getString("sha"), getInt("count")) } } catch (_: IOException) { } catch (_: JSONException) { }
        if (file(meta).length() != meta.size) meta = Meta(version = meta.version)
        dir.listFiles()?.forEach { if (it.name.endsWith(".m3u") && it != file(meta)) it.delete() }
    }

    /** [announced] is the length the sender gave, or -1. */
    fun take(input: InputStream, announced: Long, sha: String?): Outcome {
        // Only one at a time arrives. Whoever wants the old list meanwhile is not held up.
        if (!arriving.compareAndSet(false, true)) return Outcome.BUSY
        try {
            discard()
            if (announced > roof) return Outcome.TOO_BIG
            val sum = MessageDigest.getInstance("SHA-256"); val lines = Lines(); var size = 0L
            FileOutputStream(new).use { out ->
                val b = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(b); if (n < 0) break
                    size += n; if (size > roof) return Outcome.TOO_BIG
                    out.write(b, 0, n); sum.update(b, 0, n); lines.feed(b, n)
                }
                out.fd.sync()
            }
            val m = Meta(meta.version + 1, size, sum.digest().joinToString("") { "%02x".format(it) }, lines.count)
            if (announced >= 0 && size != announced || sha != null && sha != m.sha) return Outcome.CUT
            // The same rule as the phones' (core/renew.blood): what one side takes, the other must not refuse.
            if (m.count == 0) return if (size > 0 && !lines.isList) Outcome.NOT_A_LIST else Outcome.EMPTY
            if (lines.isOpen) return Outcome.CUT
            return judge(m, announced)
        } catch (_: IOException) { return Outcome.IO } finally { new.delete(); arriving.set(false) }
    }

    /** For [Download]: why it was not taken, in a word. */
    fun fetched(changed: () -> Unit): (InputStream, Long) -> String? = { input, announced ->
        val o = take(input, announced, null)
        if (o == Outcome.TAKEN || o == Outcome.ASK) changed()
        if (o == Outcome.TAKEN || o == Outcome.SAME || o == Outcome.ASK) null else o.name.lowercase()
    }

    @Synchronized private fun judge(m: Meta, announced: Long): Outcome {
        if (m.sha == meta.sha && there) return Outcome.SAME
        if (m.count * 2L < meta.count || announced < 0 && m.count * 100L < meta.count * 95L) {
            if (!new.renameTo(waiting)) return Outcome.IO
            next = m
            return Outcome.ASK
        }
        return if (use(new, m)) Outcome.TAKEN else Outcome.IO
    }

    @Synchronized fun accept(): Boolean { val m = next ?: return false; next = null; return use(waiting, m) }
    @Synchronized fun discard() { next = null; waiting.delete() }

    /** Null without a list. Whoever reads keeps this list, also when another takes its place. */
    @Synchronized fun open(from: Long): InputStream? {
        if (!there || from !in 0..meta.size) return null
        return FileInputStream(file(meta)).apply { channel.position(from) }
    }

    private fun file(m: Meta) = File(dir, "list-${m.version}.m3u")
    private fun use(f: File, m: Meta): Boolean {
        val old = file(meta)
        if (!f.renameTo(file(m))) return false
        val draft = File(dir, "list.json.new")
        FileOutputStream(draft).use { it.write(JSONObject().put("version", m.version).put("size", m.size).put("sha", m.sha).put("count", m.count).toString().toByteArray()); it.fd.sync() }
        if (!draft.renameTo(metaFile)) return false
        meta = m
        old.delete()
        return true
    }

    /** Counts the entries on the way through, and looks at the first line and at whether the last entry has its address. */
    private class Lines {
        var count = 0; private set
        val isList get() = head.toString().removePrefix("\u00EF\u00BB\u00BF").trimStart().startsWith("#EXTM3U")
        var isOpen = false; private set
        private val head = StringBuilder()
        private var web = 0 // how much of "://" this line has matched, or -1 in a line that is no address
        private var at = 0 // how much of the mark this line has matched, or -1
        fun feed(b: ByteArray, n: Int) {
            for (i in 0 until n) {
                val c = b[i].toInt() and 255
                if (head.length < 64) head.append(c.toChar())
                if (c == 10) web = 0
                else if (web == 0 && at == 0 && c == '#'.code) web = -1
                else if (web in 0..2) { web = if (c == WEB[web].code) web + 1 else if (c == ':'.code) 1 else 0; if (web == 3) isOpen = false }
                if (c == 10) at = 0
                else if (at >= 0) { if (c == MARK[at].code) { if (++at == MARK.length) { count++; at = -1; isOpen = true } } else at = -1 }
            }
        }
        private companion object { const val MARK = "#EXTINF"; const val WEB = "://" }
    }
}
