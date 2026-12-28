package ev.iptv.box.link

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/** Four bytes of length, big end first, then that many bytes of UTF-8 JSON. */
object Frames {
    /** Null at the end of the stream, for a cut frame and for one longer than [limit]. */
    fun read(input: InputStream, limit: Int): ByteArray? = try {
        val d = DataInputStream(input)
        val n = d.readInt()
        if (n < 0 || n > limit) null else ByteArray(n).also(d::readFully)
    } catch (e: EOFException) { null }

    /** One write, so that a frame leaves in one packet when it fits. */
    fun write(output: OutputStream, body: ByteArray) {
        output.write(ByteBuffer.allocate(4 + body.size).putInt(body.size).put(body).array())
        output.flush()
    }
}
