package ev.iptv.box.data

import ev.iptv.box.link.Frames
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Sends the list to a phone or takes one from it, in raw pieces on a connection of its own. */
class ListTransfer(private val file: ListFile, private val changed: (ListFile.Outcome) -> Unit) {
    fun serve(m: JSONObject, input: InputStream, output: OutputStream) {
        fun say(o: JSONObject) = Frames.write(output, o.toString().toByteArray())
        fun no(why: String) = say(JSONObject().put("t", "error").put("why", why))
        if (m.optString("t") == "list_get") {
            val from = m.optLong("from")
            val (meta, stream) = synchronized(file) { file.meta to file.open(from) }
            if (stream == null) return no("none")
            stream.use {
                say(JSONObject().put("t", "list").put("version", meta.version).put("size", meta.size).put("sha", meta.sha))
                val b = ByteArray(PIECE)
                while (true) { val n = it.read(b); if (n < 0) return; Frames.write(output, if (n == b.size) b else b.copyOf(n)) }
            }
        }
        val size = m.optLong("size", -1); val sha = m.optString("sha")
        if (size <= 0 || sha.length != 64) return no("bad")
        say(JSONObject().put("t", "go"))
        val o = file.take(Pieces(input, size), size, sha)
        if (o == ListFile.Outcome.TAKEN || o == ListFile.Outcome.ASK) changed(o)
        if (o == ListFile.Outcome.TAKEN || o == ListFile.Outcome.SAME) say(JSONObject().put("t", "ok")) else no(o.name.lowercase())
    }

    /** The pieces as one stream of [left] bytes. */
    private class Pieces(private val input: InputStream, private var left: Long) : InputStream() {
        private var piece = ByteArray(0); private var at = 0
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            while (at == piece.size) { piece = Frames.read(input, PIECE) ?: throw IOException("ended"); at = 0 }
            val n = minOf(len.toLong(), (piece.size - at).toLong(), left).toInt()
            System.arraycopy(piece, at, b, off, n); at += n; left -= n
            return n
        }
    }
    private companion object { const val PIECE = 256 * 1024 }
}
