package ev.iptv.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

/**
 * Moves the list: from the box, to the box, or from its address, and the programme guide the same way. One thing at a time, on a thread of its own.
 * [tell] takes a LINK_LIST text. The address and the list hold the subscription: nothing of them is ever logged, and a
 * reason is always one word of ours, because exceptions quote addresses.
 */
class Lists(private val context: Context, private val trust: (print: String) -> SSLContext, private val tell: (String) -> Unit) {
    private val mover = Executors.newSingleThreadExecutor()
    private val vault = Vault(context, "list-address")
    private val guides = Vault(context, "guide-address")
    private val guide = File(context.filesDir, "guide.bin")
    @Volatile private var web: HttpURLConnection? = null
    /** How often it was told to stop. A job remembers the number it was asked with, so that a new one does not wake up an old one. */
    private val stops = AtomicInteger()

    /** Of the list in use; runs on the worker. */
    fun tellSha() { Native.listBytes()?.let { tell("sha\n" + hex(it)) } }

    fun order(what: Int, body: String) {
        when (what) {
            GET, PUT -> mover.execute { done(what) { val f = body.split("\n"); if (f.size == 4) Box(f[0], f[1].toInt(), f[2], f[3]).use { if (what == GET) get(it) else put(it) } else "io" } }
            FETCH -> { val mine = stops.get(); mover.execute { done(what) { fetch(mine) } } }
            GUIDE_GET -> mover.execute { done(what) { val f = body.split("\n"); if (f.size == 4) Box(f[0], f[1].toInt(), f[2], f[3]).use(::getGuide) else "io" } }
            GUIDE_FETCH -> { val mine = stops.get(); mover.execute { done(what) { fetchGuide(body, mine) } } }
            GUIDE_ADDRESS -> mover.execute { guides.put(body.toByteArray().takeIf { it.isNotEmpty() }) }
            GUIDE_ENTER -> MainActivity.enterAddress("guide_address", "guide_help") { tell("guide_address\n$it") }
            GUIDE_TELL -> mover.execute { guides.get()?.let { tell("guide_kept\n" + String(it)) } }
            STOP, GUIDE_STOP -> { stops.incrementAndGet(); web?.let { thread { it.disconnect() } } }
            ADDRESS -> mover.execute { vault.put(body.toByteArray().takeIf { it.isNotEmpty() }) }
            ENTER -> if (body.isNotEmpty()) MainActivity.enterAccount { tell("account\n$it") } else MainActivity.enterAddress("list_address", "address_help") { tell("address\n" + it.replace("\n", "").trim()) }
            TELL -> mover.execute { vault.get()?.let { tell("kept\n" + String(it)) } }
        }
    }

    private fun done(what: Int, act: () -> String) {
        val why = try { act() } catch (_: IOException) { "io" } catch (_: JSONException) { "io" } catch (_: RuntimeException) { "io" }
        MainActivity.note("APP list job=$what " + why.replace("\n", " but ").ifEmpty { "ok" })
        tell("done\n$what\n$why")
    }

    /** A second connection to the box: raw pieces would hold up the commands on the first. */
    private inner class Box(host: String, port: Int, print: String, token: String) : AutoCloseable {
        private val raw = Socket().apply { connect(InetSocketAddress(host, port), 5000); soTimeout = 30_000 }
        private val s = try { trust(print).socketFactory.createSocket(raw, host, port, true) } catch (e: IOException) { raw.close(); throw e }
        private val input = DataInputStream(s.inputStream.buffered(1 shl 16))
        init { say(JSONObject().put("t", "hello").put("token", token)); hear("welcome") }
        fun send(b: ByteArray) = s.outputStream.write(ByteBuffer.allocate(4 + b.size).putInt(b.size).put(b).array())
        fun say(m: JSONObject) = send(m.toString().toByteArray())
        fun frame(): ByteArray { val n = input.readInt(); if (n !in 0..(1 shl 20)) throw IOException("length"); return ByteArray(n).also(input::readFully) }
        /** News for all phones may come in between. */
        fun hear(vararg want: String): JSONObject {
            while (true) { val m = JSONObject(String(frame())); val t = m.optString("t"); if (t in want) return m; if (t == "no") throw EOFException() }
        }
        override fun close() { try { raw.close() } catch (_: IOException) {} }
    }

    private fun get(box: Box): String {
        box.say(JSONObject().put("t", "list_get").put("from", 0))
        val head = box.hear("list", "error")
        if (head.getString("t") == "error") return head.optString("why", "io")
        val size = head.getLong("size")
        val file = File(context.cacheDir, "arriving.m3u")
        return box.receive(file, head, MOST) ?: MainActivity.arrived(file, size, sure = true)
    }

    /** What follows [head]; null when it is whole. */
    private fun Box.receive(file: File, head: JSONObject, most: Long): String? {
        val size = head.getLong("size")
        if (size !in 1..most) return "too_big"
        val sum = MessageDigest.getInstance("SHA-256")
        var left = size
        file.outputStream().use { out -> while (left > 0) { val p = frame(); out.write(p); sum.update(p); left -= p.size } }
        if (left != 0L || hex(sum) != head.getString("sha")) { file.delete(); return if (left > 0) "io" else "cut" }
        return null
    }

    private fun put(box: Box): String {
        val list = Native.listBytes() ?: return "empty"
        val size = list.remaining()
        box.say(JSONObject().put("t", "list_put").put("size", size).put("sha", hex(list.duplicate())))
        val go = box.hear("go", "error")
        if (go.getString("t") == "error") return go.optString("why", "io")
        while (list.hasRemaining()) box.send(ByteArray(minOf(PIECE, list.remaining())).also { list.get(it) })
        val end = box.hear("ok", "error")
        return if (end.getString("t") == "ok") "" else end.optString("why", "io")
    }

    private fun fetch(mine: Int): String {
        val url = vault.get()?.let { String(it) } ?: return "io"
        val net = context.getSystemService(ConnectivityManager::class.java)
        val can = net.getNetworkCapabilities(net.activeNetwork) ?: return "no_network"
        if (!can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return "no_wifi"
        val file = File(context.cacheDir, "arriving.m3u")
        return try { download(url, file, mine) { MainActivity.arrived(file, it, sure = false) } } finally { file.delete() }
    }

    /** The guide's files, on any network: from the addresses that the list names, or else the kept ones. */
    private fun fetchGuide(body: String, mine: Int): String {
        // "past N" before the addresses: that many seconds of what is over are kept too.
        val past = if (body.startsWith("past ")) body.substringBefore('\n').drop(5).toLongOrNull() ?: 0 else 0
        val own = if (body.startsWith("past ")) body.substringAfter('\n', "") else body
        val urls = own.ifEmpty { guides.get()?.let { String(it) } ?: return "io" }.split("\n")
        val net = context.getSystemService(ConnectivityManager::class.java)
        if (net.activeNetwork == null) return "no_network"
        val files = mutableListOf<File>()
        var missing = ""
        try {
            urls.forEachIndexed { i, url ->
                val f = File(context.cacheDir, "arriving-$i.xml")
                val why = download(url, f, mine) { "" }
                if (why == "stopped") { f.delete(); return why }
                if (why.isEmpty()) files += f else { f.delete(); if (missing.isEmpty()) missing = why }
            }
            if (files.isEmpty()) return missing
            val why = GUIDE_WHY[Native.guideMake(files.map { it.path }.toTypedArray(), System.currentTimeMillis() / 1000, past, guide.path)]
            if (why.isNotEmpty()) return why
        } finally { files.forEach { it.delete() } }
        tellGuide()
        return if (missing.isEmpty()) "" else "\n$missing"
    }

    private fun getGuide(box: Box): String {
        box.say(JSONObject().put("t", "guide_get"))
        val head = box.hear("guide", "error")
        if (head.getString("t") == "error") return head.optString("why", "io")
        val file = File(context.cacheDir, "arriving.guide")
        box.receive(file, head, MOST_GUIDE)?.let { return it }
        val why = GUIDE_WHY[Native.guideTake(file.path, guide.path)]
        file.delete()
        if (why.isEmpty()) tellGuide()
        return why
    }

    fun showGuide() = mover.execute { if (guide.exists()) tellGuide() }
    private fun tellGuide() {
        val small = try { guide.readBytes() } catch (_: IOException) { return }
        tell("guide_sha\n" + hex(ByteBuffer.wrap(small)))
        MainActivity.guide(small)
    }

    /** Into [file], and [take] with the length its sender announced. Why not, or "". */
    private fun download(url: String, file: File, mine: Int, take: (Long) -> String): String {
        try {
            var at = URL(url)
            repeat(6) {
                val c = (at.openConnection() as HttpURLConnection).also { web = it }
                try {
                    if (stops.get() != mine) return "stopped" // asked after `web` is set: a stop from here on finds the connection
                    c.instanceFollowRedirects = false; c.connectTimeout = 15_000; c.readTimeout = 30_000; c.useCaches = false
                    c.setRequestProperty("Accept-Encoding", "identity") // packed, the length would say nothing about the file
                    when (c.responseCode) {
                        200 -> {
                            val size = c.contentLengthLong
                            if (size > MOST) return "too_big"
                            var n = 0L
                            file.outputStream().use { out ->
                                val b = ByteArray(1 shl 16)
                                while (true) { if (stops.get() != mine) return "stopped"; val k = c.inputStream.read(b); if (k < 0) break; n += k; if (n > MOST) return "too_big"; out.write(b, 0, k) }
                            }
                            return take(size)
                        }
                        301, 302, 303, 307, 308 -> { at = URL(at, c.getHeaderField("Location") ?: return "unavailable"); if (at.protocol != "http" && at.protocol != "https") return "unavailable" }
                        401, 403, 429 -> return "refused"
                        404, 410 -> return "not_found"
                        else -> return "unavailable"
                    }
                } finally { c.disconnect() }
            }
            return "unavailable"
        } catch (_: UnknownHostException) { return "unavailable" } catch (_: IOException) { return if (stops.get() != mine) "stopped" else "io" } finally { web = null }
    }

    private fun hex(b: ByteBuffer) = hex(MessageDigest.getInstance("SHA-256").apply { update(b) })
    private fun hex(d: MessageDigest) = d.digest().joinToString("") { "%02x".format(it) }

    companion object {
        const val GET = 1; const val PUT = 2; const val FETCH = 3; const val ADDRESS = 4; const val ENTER = 5; const val TELL = 6; const val STOP = 7
        const val GUIDE_GET = 8; const val GUIDE_FETCH = 9; const val GUIDE_ADDRESS = 10; const val GUIDE_ENTER = 11; const val GUIDE_TELL = 12; const val GUIDE_STOP = 13
        private const val PIECE = 256 * 1024
        private const val MOST = 100L * 1024 * 1024
        private const val MOST_GUIDE = 8L * 1024 * 1024
        /** By the verdicts of the list store. The same list again is as good as a new one. */
        val WHY = listOf("", "", "empty", "not_a_list", "cut", "", "too_big")
        /** By the verdicts of the guide store. */
        private val GUIDE_WHY = listOf("", "not_a_guide", "cut", "too_big", "io")

        private const val URI = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        private fun field(a: Activity, hint: String, type: Int, last: Boolean) = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_TEXT or type
            imeOptions = (if (last) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT) or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            this.hint = hint; isSingleLine = true
        }
        fun dialog(a: Activity, title: String, help: String, done: (String) -> Unit) = ask(a, title, help, listOf(field(a, "http://…", URI, true)), done)
        fun account(a: Activity, done: (String) -> Unit) = ask(a, "sign_in", "sign_in_long", listOf(
            field(a, Said.say("server"), URI, false), field(a, Said.say("user_name"), InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false),
            field(a, Said.say("password"), InputType.TYPE_TEXT_VARIATION_PASSWORD, true)), done)
        /** The fields' texts by line. */
        private fun ask(a: Activity, title: String, help: String, fields: List<EditText>, done: (String) -> Unit) {
            val side = (20 * a.resources.displayMetrics.density).toInt()
            val window = AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(Said.say(title))
                .setMessage(Said.say(help))
                .setView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(side, 0, side, 0); fields.forEach(::addView) })
                .setNegativeButton(Said.say("cancel"), null).setPositiveButton(Said.say("save")) { _, _ -> done(fields.joinToString("\n") { it.text.toString().replace("\n", "") }) }.show()
            // The keyboard's done key is the same as Save.
            fields.last().setOnEditorActionListener { _, _, _ -> window.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); true }
            fields.first().requestFocus()
        }
    }
}
