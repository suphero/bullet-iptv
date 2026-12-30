package ev.iptv.box.data

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class DownloadTest {
    @get:Rule val tmp = TemporaryFolder()
    private val list = "#EXTM3U\n#EXTINF:-1,A\nhttp://h/1\n#EXTINF:-1,B\nhttp://h/2\n".toByteArray()
    private var encoding: String? = "-"
    private val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/ok") { encoding = it.requestHeaders.getFirst("Accept-Encoding"); it.sendResponseHeaders(200, list.size.toLong()); it.responseBody.write(list); it.close() }
        createContext("/unsized") { it.sendResponseHeaders(200, 0); it.responseBody.write(list); it.close() }
        createContext("/short") { it.sendResponseHeaders(200, 5000); it.responseBody.write(list); it.responseBody.flush(); it.httpContext.server.stop(0) }
        createContext("/moved") { it.responseHeaders.add("Location", "/ok?u=user&p=pass"); it.sendResponseHeaders(302, -1); it.close() }
        createContext("/loop") { it.responseHeaders.add("Location", "/loop"); it.sendResponseHeaders(302, -1); it.close() }
        createContext("/away") { it.responseHeaders.add("Location", "file:///etc/hosts"); it.sendResponseHeaders(302, -1); it.close() }
        createContext("/403") { it.sendResponseHeaders(403, -1); it.close() }
        createContext("/404") { it.sendResponseHeaders(404, -1); it.close() }
        createContext("/500") { it.sendResponseHeaders(500, -1); it.close() }
        createContext("/page") { val b = "<html>".toByteArray(); it.sendResponseHeaders(200, b.size.toLong()); it.responseBody.write(b); it.close() }
        createContext("/slow") { it.sendResponseHeaders(200, list.size.toLong()); try { for (b in list) { it.responseBody.write(b.toInt()); it.responseBody.flush(); Thread.sleep(60) } } catch (_: java.io.IOException) { }; it.close() }
        executor = java.util.concurrent.Executors.newCachedThreadPool(); start()
    }
    private val file by lazy { ListFile(tmp.root) }
    private fun get(path: String): String? { val f = CompletableFuture<String?>(); Download(file.fetched {}).start("http://127.0.0.1:${web.address.port}/$path") { f.complete(it) }; return f.get(4, TimeUnit.SECONDS) }
    @After fun stop() = web.stop(0)

    @Test fun aListIsFetched() { assertNull(get("ok")); assertEquals(2, file.meta.count); assertEquals("identity", encoding) }
    @Test fun withoutALengthToo() { assertNull(get("unsized")); assertEquals(2, file.meta.count) }
    @Test fun redirectsAreFollowed() { assertNull(get("moved")); assertEquals(1, file.meta.version) }
    @Test fun redirectsWithoutEndOrToAFileAreRefused() { assertEquals("unavailable", get("loop")); assertEquals("unavailable", get("away")) }
    @Test fun shorterThanAnnouncedIsRefused() { val why = get("short"); assertTrue("$why", why == "cut" || why == "io"); assertEquals(0, file.meta.version) }
    @Test fun aReasonIsAWordAndNeverTheAddress() {
        assertEquals("refused", get("403?u=secret")); assertEquals("not_found", get("404")); assertEquals("unavailable", get("500")); assertEquals("not_a_list", get("page"))
        val f = CompletableFuture<String?>(); Download(file.fetched {}).start("http://127.0.0.1:1/pass") { f.complete(it) }; assertEquals("io", f.get(4, TimeUnit.SECONDS))
    }
    @Test fun aSmallAnswerIsGivenWholeOrNotAtAll() {
        val at = "http://127.0.0.1:${web.address.port}"
        assertArrayEquals(list, small("$at/ok")); assertArrayEquals(list, small("$at/moved")); assertEquals(0, small("$at/404").size); assertEquals(0, small("").size)
        val t = System.nanoTime(); assertEquals(0, small("$at/slow", 1).size); assertTrue(System.nanoTime() - t < 3_000_000_000)
        assertEquals(0, small("$at/short").size) // this ends the server
    }
    private val guide = "<tv></tv>".toByteArray()
    private fun guides(vararg path: String): Pair<GuideFile, String?> {
        web.createContext("/guide") { it.sendResponseHeaders(200, guide.size.toLong()); it.responseBody.write(guide); it.close() }
        val g = GuideFile(java.io.File(tmp.root, "guide")) { from -> ByteArray(from.size) { 7 } }; val f = CompletableFuture<String?>()
        GuideFetch(g).start(path.map { "http://127.0.0.1:${web.address.port}/$it" }) { f.complete(it) }
        return g to f.get(4, TimeUnit.SECONDS)
    }
    @Test fun aGuideFromTwoAddresses() { val (g, why) = guides("guide", "guide?2"); assertNull(why); assertEquals(2, g.meta.size) }
    @Test fun aGuideFromTheOneThatAnswers() { val (g, why) = guides("404", "guide"); assertNull(why); assertEquals(1, g.meta.size); assertEquals("not_found", g.partly) }
    @Test fun noGuideWithoutAnAnswer() { val (g, why) = guides("403", "page"); assertEquals("refused", why); assertFalse(g.there) }
    @Test fun aGuideCanBeStopped() {
        val g = GuideFile(java.io.File(tmp.root, "guide")) { ByteArray(1) }; val f = CompletableFuture<String?>()
        val stop = GuideFetch(g).start(listOf("slow", "guide").map { "http://127.0.0.1:${web.address.port}/$it" }) { f.complete(it) }
        Thread.sleep(200); stop(); assertEquals("stopped", f.get(1, TimeUnit.SECONDS)); assertFalse(g.there); assertEquals(0, java.io.File(tmp.root, "guide").list()!!.size)
    }
    @Test fun itCanBeStopped() {
        val f = CompletableFuture<String?>(); val stop = Download(file.fetched {}).start("http://127.0.0.1:${web.address.port}/slow") { f.complete(it) }
        Thread.sleep(200); stop(); assertEquals("stopped", f.get(1, TimeUnit.SECONDS)); assertEquals(0, file.meta.version)
    }

    private val told = java.util.Collections.synchronizedList(ArrayList<String>()); private var tag: String? = "1"
    private fun marked(g: GuideFile, look: Boolean, now: Long, vararg path: String): String? {
        val f = CompletableFuture<String?>(); GuideFetch(g) { now }.start(path.map { "http://127.0.0.1:${web.address.port}/$it" }, look) { f.complete(it) }; return f.get(4, TimeUnit.SECONDS)
    }
    private fun tagged() = web.createContext("/tagged") { told += it.requestMethod; tag?.let { t -> it.responseHeaders.add("ETag", t) }
        if (it.requestMethod == "HEAD") it.sendResponseHeaders(200, -1) else { it.sendResponseHeaders(200, guide.size.toLong()); it.responseBody.write(guide) }; it.close() }
    private fun small() = GuideFile(java.io.File(tmp.root, "guide")) { from -> ByteArray(from.size) { 7 } }
    @Test fun aGuideThatDidNotChangeIsNotFetchedAgain() {
        tagged(); val g = small(); val h = 3_600_000L
        assertNull(marked(g, false, h, "tagged", "tagged?2")); assertEquals(listOf("GET", "GET"), told); told.clear()
        assertNull(marked(small(), true, 7 * h, "tagged", "tagged?2")); assertEquals(listOf("HEAD", "HEAD"), told); told.clear()
        tag = "2"; assertNull(marked(g, true, 13 * h, "tagged", "tagged?2")); assertEquals(listOf("HEAD", "GET", "GET"), told); told.clear()
        assertNull(marked(g, true, 14 * h, "tagged")); assertEquals("other addresses", listOf("GET"), told); told.clear()
        assertNull(marked(g, true, 38 * h, "tagged")); assertEquals("a day later", listOf("GET"), told); told.clear()
        g.clear(); assertNull(marked(g, true, 39 * h, "tagged")); assertEquals("gone", listOf("GET"), told); told.clear()
        assertNull(marked(g, false, 39 * h, "tagged")); assertEquals("asked for", listOf("GET"), told)
    }
    @Test fun aSenderThatDoesNotSayIsNotAskedBeforeTheDayIsOver() {
        tagged(); tag = null; val g = small(); marked(g, false, 1, "tagged"); told.clear()
        assertEquals("early", marked(g, true, 7 * 3_600_000L, "tagged")); assertEquals(emptyList<String>(), told)
    }
    @Test fun aGuideWithAFileMissingIsNoneToCompareWith() {
        tagged(); val g = small(); marked(g, false, 1, "tagged", "404"); told.clear()
        assertEquals("early", marked(g, true, 7 * 3_600_000L, "tagged", "404")); assertEquals(emptyList<String>(), told)
    }
}
