package ev.iptv.box.data

import ev.iptv.box.list.Judge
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
            Judge().use { judge ->
                val copy = FileOutputStream(new).use { out -> Copy(input, out).also { judge.read(it); out.fd.sync() } }
                val (count, verdict) = judge.end(meta.count, announced >= 0)
                val m = Meta(meta.version + 1, copy.size, copy.sum.digest().joinToString("") { "%02x".format(it) }, count)
                if (announced >= 0 && m.size != announced || sha != null && sha != m.sha) return Outcome.CUT
                return when (verdict) {
                    Judge.Verdict.EMPTY -> Outcome.EMPTY
                    Judge.Verdict.NOT_A_LIST -> Outcome.NOT_A_LIST
                    Judge.Verdict.CUT -> Outcome.CUT
                    else -> settle(m, verdict == Judge.Verdict.ASK)
                }
            }
        } catch (_: TooBig) { return Outcome.TOO_BIG
        } catch (_: IOException) { return Outcome.IO
        } catch (_: IllegalStateException) { return Outcome.IO // the core gave up
        } finally { new.delete(); arriving.set(false) }
    }

    private class TooBig : IOException()
    /** Writes to [out] whatever is read from it. */
    private inner class Copy(private val from: InputStream, private val out: FileOutputStream) : InputStream() {
        val sum: MessageDigest = MessageDigest.getInstance("SHA-256"); var size = 0L; private set
        override fun read() = throw UnsupportedOperationException()
        override fun read(b: ByteArray, at: Int, most: Int): Int {
            val n = from.read(b, at, most); if (n <= 0) return n
            size += n; if (size > roof) throw TooBig()
            out.write(b, at, n); sum.update(b, at, n)
            return n
        }
    }

    /** For [Download]: why it was not taken, in a word. */
    fun fetched(changed: () -> Unit): (InputStream, Long) -> String? = { input, announced ->
        val o = take(input, announced, null)
        if (o == Outcome.TAKEN || o == Outcome.ASK) changed()
        if (o == Outcome.TAKEN || o == Outcome.SAME || o == Outcome.ASK) null else o.name.lowercase()
    }

    @Synchronized private fun settle(m: Meta, ask: Boolean): Outcome {
        if (m.sha == meta.sha && there) return Outcome.SAME
        if (ask) {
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
}
