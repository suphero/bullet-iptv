package ev.iptv.box.link

import java.io.IOException
import java.io.OutputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Talks to the phones. A connection says who it is first, within [patienceMs]; until then it may send one
 * small message and learns nothing. [handler] and [greeting] are called on the connection's own thread.
 * [broadcast], [drop] and [stop] may be called on any thread and never wait for the network.
 */
class Server(
    private val listening: ServerSocket,
    private val pairing: Pairing,
    private val phones: Phones,
    private val patienceMs: Long = 10_000,
    private val penaltyMs: Long = 1_000,
    /** A receiver of the list that takes nothing for so long loses its place. */
    private val stallMs: Long = 30_000,
    private val silenceMs: Int = 60_000, // phones send `ping` every 20 s
    private val onPaired: (Phone) -> Unit = {},
    private val greeting: () -> JSONObject?,
    /** Takes a connection over for `list_get`, `list_put` and `guide_get`, until it returns. */
    private val transfer: ((JSONObject, InputStream, OutputStream) -> Unit)? = null,
    private val handler: (phone: Phone, message: JSONObject, reply: (JSONObject) -> Unit) -> Unit,
) {
    private val known = LinkedHashSet<Line>() // both oldest first, both guarded by this
    private val strangers = LinkedHashSet<Line>()
    private val carrying = LinkedHashSet<Line>() // lines that give or take the list, guarded by this
    val sending get() = synchronized(this) { carrying.size }
    /** Cuts strangers in time and closes sockets, which with TLS talks to the network. */
    private val helper = Executors.newScheduledThreadPool(2) { r -> Thread(r, "link helper").apply { isDaemon = true } }

    fun start() { thread(name = "accept") { accept() } }

    fun stop() {
        listening.close()
        synchronized(this) { known + strangers + carrying }.forEach { it.close() }
    }

    fun broadcast(message: JSONObject) { val b = message.toString().toByteArray(); lines().forEach { it.send(b) } }
    fun phonesOnline() = lines().size
    private fun lines() = synchronized(this) { known.toList() }

    /** Ends every connection of a phone that was removed. */
    fun drop(id: String) = synchronized(this) { known + carrying }.filter { it.phone?.id == id }.forEach { it.close() }

    private fun accept() {
        while (true) {
            val s = try { listening.accept() } catch (e: IOException) { if (listening.isClosed) return; Thread.sleep(100); continue }
            val line = Line(s)
            admit(line)?.close()
            helper.schedule({ if (synchronized(this) { line in strangers }) line.close() }, patienceMs, TimeUnit.MILLISECONDS)
            thread(name = "phone") { line.run() }
        }
    }

    /** Makes room for a new stranger: when full, the oldest one of the most crowded address goes. */
    @Synchronized private fun admit(line: Line): Line? {
        strangers += line
        if (strangers.size <= STRANGERS) return null
        val crowded = strangers.groupBy { it.from }.values.maxByOrNull { it.size }!!
        return crowded.first().also { strangers -= it }
    }

    /** Moves a line to the phones and returns the older ones that must go for it. */
    @Synchronized private fun welcome(line: Line): List<Line> {
        strangers -= line
        known += line
        val own = known.filter { it.phone?.id == line.phone?.id }.dropLast(LINES_PER_PHONE)
        val rest = (known - own.toSet()).toList()
        return (own + rest.dropLast(LINES)).also { known -= it.toSet() }
    }

    private inner class Line(private val socket: Socket) {
        val from: String? = socket.inetAddress?.hostAddress
        @Volatile var phone: Phone? = null
        private val waiting = ArrayBlockingQueue<ByteArray>(QUEUE)
        @Volatile private var closing = false

        fun run() {
            try {
                socket.tcpNoDelay = true
                val who = introduce() ?: return
                phone = who
                welcome(this).forEach { it.close() }
                if (phones.all().none { it.id == who.id }) return // removed in the meantime
                val writer = thread(name = "to phone") { write() }
                greeting()?.let(::send)
                socket.soTimeout = silenceMs
                while (true) {
                    val m = read(LIMIT) ?: return
                    if (m.optString("t") == "ping") { send(JSONObject().put("t", "pong")); continue }
                    if (transfer != null && m.optString("t").let { it == "list_get" || it == "list_put" || it == "guide_get" }) {
                        // From here on the line belongs to the list: news for all phones must not come between its pieces.
                        synchronized(this@Server) { known -= this }
                        waiting.put(END); writer.join()
                        if (synchronized(this@Server) { carrying.size < TRANSFERS && carrying.add(this) }) try { transfer.invoke(m, socket.getInputStream(), Watched(socket.getOutputStream())) } finally { synchronized(this@Server) { carrying -= this } }
                        return
                    }
                    try { handler(who, m, ::send) } catch (e: Exception) { // also JSONException, which Android checks; its text may quote an address
                        send(JSONObject().put("t", "error").put("n", m.opt("n")).put("why", "failed"))
                    }
                }
            } catch (e: IOException) { // the phone is gone
            } catch (e: Exception) { // whatever one phone does must not end the app
            } catch (e: StackOverflowError) { // JSON nested without end
            } finally { close() }
        }

        /** Closes the line when one piece cannot be handed over in time. Reading has the socket's own limit. */
        private inner class Watched(private val out: OutputStream) : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                val late = helper.schedule({ this@Line.close() }, stallMs, TimeUnit.MILLISECONDS)
                try { out.write(b, off, len) } finally { late.cancel(false) }
            }
            override fun flush() = out.flush()
        }

        private fun introduce(): Phone? {
            val m = read(1024)
            when (m?.optString("t")) {
                "pair" -> if (pairing.take(m.optString("k"))) {
                    val added = phones.add(m.optString("name"))
                    val p = phones.check(added.token) ?: return null
                    say(JSONObject().put("t", "paired").put("id", added.id).put("token", added.token))
                    onPaired(p)
                    return p
                }
                "hello" -> phones.check(m.optString("token"))?.let { say(JSONObject().put("t", "welcome")); return it }
            }
            Thread.sleep(penaltyMs) // makes guessing slow
            say(JSONObject().put("t", "no"))
            return null
        }

        private fun read(limit: Int): JSONObject? =
            Frames.read(socket.getInputStream(), limit)?.let { try { JSONObject(String(it)) } catch (e: org.json.JSONException) { JSONObject() } }

        private fun say(m: JSONObject) = Frames.write(socket.getOutputStream(), m.toString().toByteArray())
        fun send(m: JSONObject) = send(m.toString().toByteArray())

        /** Never waits: a phone that stopped reading is cut and will ask for the state when it is back. */
        fun send(body: ByteArray) { if (!closing && !waiting.offer(body)) close() }

        private fun write() {
            try { while (true) { val b = waiting.take(); if (closing || b === END) return; Frames.write(socket.getOutputStream(), b) } } catch (e: IOException) { close() } catch (e: InterruptedException) { }
        }

        fun close() {
            synchronized(this@Server) { known -= this; strangers -= this }
            closing = true
            helper.execute { try { socket.close() } catch (e: IOException) { } }
            waiting.clear(); waiting.offer(ByteArray(0)) // wakes the writer, which finds the line closing
        }
    }

    private companion object {
        const val LIMIT = 1 shl 20
        const val QUEUE = 32
        const val STRANGERS = 12
        const val LINES = 8
        const val TRANSFERS = 3
        val END = ByteArray(0)
        const val LINES_PER_PHONE = 2
    }
}
