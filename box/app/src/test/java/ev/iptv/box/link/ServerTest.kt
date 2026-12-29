package ev.iptv.box.link

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Over plain sockets on this computer; the box puts TLS underneath. */
class ServerTest {
    private class Memory : Store { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val pairing = Pairing(System::currentTimeMillis)
    private val phones = Phones(Memory())
    private val handled = CopyOnWriteArrayList<String>()
    private val closers = CopyOnWriteArrayList<Thread>()
    /** Remembers which thread closed each connection. */
    private val listening = object : ServerSocket(0, 50, InetAddress.getLoopbackAddress()) {
        override fun accept(): Socket = object : Socket() { override fun close() { closers += Thread.currentThread(); super.close() } }.also { implAccept(it) }
    }
    private val folder = java.nio.file.Files.createTempDirectory("lists").toFile()
    private val file = ev.iptv.box.data.ListFile(folder)
    private var news = 0
    private val guide = ev.iptv.box.data.GuideFile(java.io.File(folder, "guide")) { it.first().readBytes() }
    private val lists = ev.iptv.box.data.ListTransfer(file, guide) { news++ }
    private var line: ev.iptv.box.data.ListTransfer = lists
    private val server = Server(listening, pairing, phones, patienceMs = 700, penaltyMs = 200, silenceMs = 900, stallMs = 900, greeting = { JSONObject().put("t", "state") }, transfer = { m, i, o -> line.serve(m, i, o) }) { phone, m, reply ->
        handled += phone.name + ":" + m.getString("t"); reply(JSONObject().put("t", "ok"))
    }.apply { start() }

    @After fun stop() = server.stop()

    private inner class Client : AutoCloseable {
        val s = Socket(listening.inetAddress, listening.localPort).apply { soTimeout = 3000 }
        fun send(vararg kv: Pair<String, Any>) = apply { Frames.write(s.getOutputStream(), JSONObject(kv.toMap()).toString().toByteArray()) }
        fun raw(vararg b: Int) = apply { s.getOutputStream().write(ByteArray(b.size) { b[it].toByte() }) }
        fun next(): JSONObject? = try { Frames.read(s.getInputStream(), 1 shl 20)?.let { JSONObject(String(it)) } } catch (e: java.net.SocketException) { null }
        fun type() = next()?.getString("t")
        override fun close() = s.close()
    }
    private fun paired(name: String = "A") = Client().send("t" to "hello", "token" to phones.add(name).token).also {
        assertEquals("welcome", it.type()); assertEquals("state", it.type())
    }

    @Test fun aStrangerCannotCommand() = Client().use {
        it.send("t" to "stop"); assertEquals("no", it.type()); assertNull(it.next()); assertEquals(0, handled.size)
    }
    @Test fun anUnpairedCallerGetsNoInvitation() = Client().use {
        it.send("t" to "invite", "n" to 1); assertEquals("no", it.type()); assertNull(it.next()); assertEquals(0, handled.size)
    }
    @Test fun anInvitationPairsOverTheLine() {
        val key = pairing.invite().key
        Client().use { it.send("t" to "pair", "k" to key, "name" to "Mac"); assertEquals("paired", it.type()) }
        Client().use { it.send("t" to "pair", "k" to key, "name" to "X"); assertEquals("no", it.type()) }
    }
    @Test fun pairingGivesATokenThatWorksLater() {
        val key = pairing.current().key
        val token = Client().use {
            it.send("t" to "pair", "k" to key, "name" to "iPhone")
            val m = it.next()!!; assertEquals("paired", m.getString("t")); assertEquals("state", it.type())
            assertEquals("ok", it.send("t" to "pause").type())
            m.getString("token")
        }
        Client().use { it.send("t" to "pair", "k" to key, "name" to "X"); assertEquals("no", it.type()) }
        Client().use { it.send("t" to "hello", "token" to token); assertEquals("welcome", it.type()) }
        assertEquals(listOf("iPhone:pause"), handled)
    }
    @Test fun aWrongTokenIsRefused() = Client().use { it.send("t" to "hello", "token" to "x"); assertEquals("no", it.type()); assertNull(it.next()) }
    @Test fun notJsonIsRefused() = Client().use { Frames.write(it.s.getOutputStream(), "[1".toByteArray()); assertEquals("no", it.type()); assertNull(it.next()) }
    @Test fun aStrangerMayNotSayMuch() = Client().use {
        it.send("t" to "hello", "token" to phones.add("A").token, "more" to "x".repeat(2000)); assertNotEquals("welcome", it.type())
    }
    @Test fun aRefusalTakesTime() = Client().use {
        val t = System.nanoTime(); it.send("t" to "hello", "token" to "x"); it.type(); assertTrue((System.nanoTime() - t) / 1e6 >= 190)
    }
    @Test fun aSlowStrangerIsCutEvenWhileSending() = Client().use {
        val t = System.currentTimeMillis(); it.raw(0, 0, 0, 100)
        val end = runCatching { while (System.currentTimeMillis() - t < 3000) { it.raw(32); Thread.sleep(100) } }
        assertTrue(end.isFailure); assertTrue(System.currentTimeMillis() - t < 2000)
    }
    /** Still open as seen from here. */
    private fun open(c: Client) = try { c.s.soTimeout = 1; c.s.getInputStream().read() >= 0 } catch (e: java.net.SocketTimeoutException) { true } catch (e: java.io.IOException) { false }

    @Test fun strangersWhoHoldEveryPlaceDoNotKeepAPhoneOut() {
        val crowd = ArrayList<Client>()
        repeat(15) { repeat(12) { crowd += Client() }; paired("P").close() }
        Thread.sleep(100); assertTrue("${crowd.count(::open)}", crowd.count(::open) <= 12)
        crowd.forEach { it.close() }
    }
    @Test fun aStuckPhoneIsCutAndDoesNotHoldTheOthers() {
        val stuck = paired("stuck"); val b = paired("B"); val body = "y".repeat(200_000)
        assertEquals(2, server.phonesOnline())
        val t = System.currentTimeMillis()
        repeat(60) { server.broadcast(JSONObject().put("t", "x").put("d", body)); assertEquals("x", b.type()) }
        assertTrue(System.currentTimeMillis() - t < 5000); Thread.sleep(50)
        assertEquals(1, server.phonesOnline())
        stuck.close(); b.close()
    }
    @Test fun aSilentPhoneIsLetGoAndOneThatPingsStays() {
        val silent = paired("S"); val b = paired("B")
        repeat(6) { Thread.sleep(250); assertEquals("pong", b.send("t" to "ping").type()) }
        assertNull(silent.next()); assertEquals(1, server.phonesOnline()); b.close()
    }
    @Test fun aPhoneThatKeepsComingBackHoldsTwoLinesAndAllPhonesEight() {
        val token = phones.add("loop").token
        val lines = List(30) { Client().send("t" to "hello", "token" to token).also { c -> assertEquals("welcome", c.type()) } }
        Thread.sleep(50); assertEquals(2, server.phonesOnline()); assertEquals("state", lines.last().type())
        val more = List(9) { paired("P$it") }; Thread.sleep(50); assertEquals(8, server.phonesOnline())
        (lines + more).forEach { it.close() }
    }
    /** Closing TLS writes to the network, which Android forbids on the screen's thread. */
    @Test fun nobodyWhoCallsTheServerClosesASocketThemselves() {
        val a = phones.add("A"); val c = Client().send("t" to "hello", "token" to a.token); c.type(); c.type()
        val stuck = paired("stuck"); paired("B")
        repeat(60) { server.broadcast(JSONObject().put("t", "x").put("d", "y".repeat(200_000))) }
        server.drop(a.id); server.stop(); Thread.sleep(200)
        assertTrue(closers.size >= 3); assertFalse(closers.contains(Thread.currentThread())); stuck.close()
    }
    @Test fun aRemovedPhoneIsCutAtOnce() {
        val added = phones.add("C"); val c = Client().send("t" to "hello", "token" to added.token); c.type(); c.type()
        phones.remove(added.id); server.drop(added.id); assertNull(c.next())
        Client().use { it.send("t" to "hello", "token" to added.token); assertEquals("no", it.type()) }
    }
    @Test fun aHandlerThatFailsAnswersWithAnErrorAndKeepsTheLine() {
        val s2 = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val sv = Server(s2, pairing, phones, greeting = { null }) { _, _, _ -> throw Exception("checked, as JSONException is on Android") }.apply { start() }
        val c = Socket(s2.inetAddress, s2.localPort); c.soTimeout = 3000
        fun ask(j: JSONObject): JSONObject { Frames.write(c.getOutputStream(), j.toString().toByteArray()); return JSONObject(String(Frames.read(c.getInputStream(), 9999)!!)) }
        ask(JSONObject().put("t", "hello").put("token", phones.add("D").token))
        repeat(2) { val r = ask(JSONObject().put("t", "pause").put("n", 7)); assertEquals("error", r.getString("t")); assertEquals(7, r.getInt("n")) }
        c.close(); sv.stop()
    }

    private val text = "#EXTM3U\n" + (1..20_000).joinToString("") { "#EXTINF:-1,Film $it\nhttp://h/$it\n" }
    private fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun Client.put(b: ByteArray, size: Int = b.size, sha: String = sha(b), n: Int = b.size): String? {
        send("t" to "list_put", "size" to size, "sha" to sha); assertEquals("go", type())
        var at = 0; while (at < n) { val k = minOf(200_000, n - at); Frames.write(s.getOutputStream(), b.copyOfRange(at, at + k)); at += k }
        if (n < size) { s.shutdownOutput(); return null }
        return next()?.let { if (it.getString("t") == "ok") "ok" else it.getString("why") }
    }
    /** With a name it becomes another list; the one in use keeps its file, and versions count on from list to list. */
    @Test fun aListWithANameIsANewOne() {
        val other = ev.iptv.box.data.ListFile(java.io.File(folder, "two")); val said = java.util.concurrent.CopyOnWriteArrayList<String>(); var why: String? = null
        line = ev.iptv.box.data.ListTransfer({ ev.iptv.box.data.ListTransfer.From(file, guide, 7, 9) }, { n -> said += n; (if (why == null) other else null) to why }, { f, ok -> assertSame(other, f); said += "$ok" }) { news++ }
        fun give(id: String, b: ByteArray, sha: String = sha(b)): String { val c = paired(id); c.send("t" to "list_put", "name" to "Two", "size" to b.size, "sha" to sha); val t = c.next()!!; if (t.getString("t") != "go") return t.getString("why"); Frames.write(c.s.getOutputStream(), b); return c.next()!!.let { if (it.getString("t") == "ok") "ok" else it.getString("why") }.also { c.close() } }
        val b = "#EXTM3U\n#EXTINF:-1,A\nhttp://h/a\n".toByteArray()
        assertEquals("ok", give("A", b)); assertEquals(listOf("Two", "true"), said); assertEquals(0, news); assertFalse(file.there); assertTrue(other.there)
        assertEquals("cut", give("B", b, "0".repeat(64))); assertEquals("false", said.last())
        why = "full"; assertEquals("full", give("C", b)); assertEquals("Two", said.last())
        file.take(b.inputStream(), b.size.toLong(), null); paired("D").use { it.send("t" to "list_get", "from" to 0); var m = it.next()!!; while (m.getString("t") == "state") m = it.next()!!; assertEquals(8, m.getInt("version")) }
    }
    private fun Client.fetch(from: Int = 0): ByteArray {
        send("t" to "list_get", "from" to from); var m = next()!!; while (m.getString("t") == "state") m = next()!!
        assertEquals("list", m.getString("t")); val out = java.io.ByteArrayOutputStream()
        while (out.size() < m.getInt("size") - from) out.write(Frames.read(s.getInputStream(), 256 * 1024)!!)
        return out.toByteArray()
    }
    @Test fun aListGoesInAndOut() {
        val b = text.toByteArray()
        paired().use { assertEquals("ok", it.put(b)) }; assertEquals(1, news)
        paired("B").use { assertArrayEquals(b, it.fetch()) }; paired("C").use { assertArrayEquals(b.copyOfRange(1000, b.size), it.fetch(1000)) }
    }
    @Test fun aHalfSentListIsNotKept() { val b = text.toByteArray(); paired().use { it.put(b, n = 300_000) }; Thread.sleep(300); assertEquals(0, file.meta.version); assertEquals(0, news) }
    @Test fun aWrongShaIsRefused() { paired().use { assertEquals("cut", it.put(text.toByteArray(), sha = "0".repeat(64))) }; assertEquals(0, file.meta.version) }
    @Test fun anUnpairedPhoneGetsNothing() {
        paired().use { it.put(text.toByteArray()) }
        Client().use { it.send("t" to "list_get", "from" to 0); assertEquals("no", it.type()); assertNull(it.next()) }
        Client().use { c -> server.broadcast(JSONObject().put("t", "shared")); c.send("t" to "shared"); assertEquals("no", c.type()) }
    }
    /** What is told to all phones must not land between the pieces of a list. */
    @Test fun newsStayOutOfAList() {
        val b = text.toByteArray(); paired().use { it.put(b) }
        val run = java.util.concurrent.atomic.AtomicBoolean(true); val noise = Thread { while (run.get()) { server.broadcast(JSONObject().put("t", "state")); Thread.sleep(1) } }.apply { start() }
        try { repeat(5) { paired("N$it").use { c -> assertArrayEquals(b, c.fetch()) } } } finally { run.set(false); noise.join() }
    }
    @Test fun aGuideIsGivenWhole() {
        paired().use { it.send("t" to "guide_get"); var m = it.next()!!; while (m.getString("t") == "state") m = it.next()!!; assertEquals("none", m.getString("why")) }
        val g = "<tv>${"x".repeat(600_000)}</tv>".toByteArray(); assertNull(guide.arrived(g.inputStream(), -1)); assertNull(guide.finish())
        paired().use {
            it.send("t" to "guide_get"); var m = it.next()!!; while (m.getString("t") == "state") m = it.next()!!
            assertEquals("guide", m.getString("t")); assertEquals(1, m.getInt("version")); assertEquals(g.size, m.getInt("size")); assertEquals(guide.meta.sha, m.getString("sha"))
            var got = ByteArray(0); while (true) got += Frames.read(it.s.getInputStream(), 1 shl 20) ?: break
            assertArrayEquals(g, got)
        }
    }
    @Test fun withoutAListThereIsNothingToGet() { paired().use { it.send("t" to "list_get", "from" to 0); assertEquals("error", it.type()) } }

    /** A phone whose pairing is removed gets no more of the list, also in the middle of it. */
    @Test fun unpairingEndsARunningTransfer() {
        val p = phones.add("B")
        val c = Client().send("t" to "hello", "token" to p.token); assertEquals("welcome", c.type()); assertEquals("state", c.type())
        c.send("t" to "list_put", "size" to 5000, "sha" to "0".repeat(64)); assertEquals("go", c.type())
        phones.remove(p.id); server.drop(p.id)
        val t = System.currentTimeMillis()
        assertNull(c.next()); assertTrue(System.currentTimeMillis() - t < 500) // silence alone would end it after 900
    }
    /** It would keep one of the three places for ever. */
    @Test fun aSilentReceiverLosesItsPlace() {
        val big = ("#EXTM3U\n" + (1..400_000).joinToString("") { "#EXTINF:-1,F$it\nhttp://h/$it\n" }).toByteArray()
        assertEquals(ev.iptv.box.data.ListFile.Outcome.TAKEN, file.take(big.inputStream(), big.size.toLong(), null))
        val c = paired().send("t" to "list_get", "from" to 0) // and never reads
        Thread.sleep(300); assertEquals(1, server.sending)
        val end = System.currentTimeMillis() + 3000
        while (server.sending > 0 && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals(0, server.sending); c.close()
    }
}
