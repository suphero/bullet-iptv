package ev.iptv.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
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
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

/**
 * Moves the list: from the box, to the box, or from its address. One thing at a time, on a thread of its own.
 * [tell] takes a LINK_LIST text. The address and the list hold the subscription: nothing of them is ever logged, and a
 * reason is always one word of ours, because exceptions quote addresses.
 */
class Lists(private val context: Context, private val trust: (print: String) -> SSLContext, private val tell: (String) -> Unit) {
    private val mover = Executors.newSingleThreadExecutor()
    private val vault = Vault(context, "list-address")
    @Volatile private var web: HttpURLConnection? = null
    @Volatile private var stopped = false

    /** Of the list in use; runs on the worker. */
    fun tellSha() { Native.listBytes()?.let { tell("sha\n" + hex(it)) } }

    fun order(what: Int, body: String) {
        when (what) {
            GET, PUT -> mover.execute { done(what) { val f = body.split("\n"); if (f.size == 4) Box(f[0], f[1].toInt(), f[2], f[3]).use { if (what == GET) get(it) else put(it) } else "io" } }
            FETCH -> { stopped = false; mover.execute { done(what, ::fetch) } }
            STOP -> { stopped = true; thread { web?.disconnect() } }
            ADDRESS -> mover.execute { vault.put(body.toByteArray().takeIf { it.isNotEmpty() }) }
            ENTER -> MainActivity.enterAddress { tell("address\n" + it.replace("\n", "").trim()) }
            TELL -> mover.execute { vault.get()?.let { tell("kept\n" + String(it)) } }
        }
    }

    private fun done(what: Int, act: () -> String) {
        val why = try { act() } catch (_: IOException) { "io" } catch (_: JSONException) { "io" } catch (_: RuntimeException) { "io" }
        MainActivity.note("APP list job=$what " + if (why.isEmpty()) "ok" else why)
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
        if (size !in 1..MOST) return "too_big"
        val file = File(context.cacheDir, "arriving.m3u")
        val sum = MessageDigest.getInstance("SHA-256")
        var left = size
        file.outputStream().use { out -> while (left > 0) { val p = box.frame(); out.write(p); sum.update(p); left -= p.size } }
        if (left != 0L || hex(sum) != head.getString("sha")) { file.delete(); return if (left > 0) "io" else "cut" }
        return MainActivity.arrived(file, size, sure = true)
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

    private fun fetch(): String {
        val url = vault.get()?.let { String(it) } ?: return "io"
        val net = context.getSystemService(ConnectivityManager::class.java)
        val can = net.getNetworkCapabilities(net.activeNetwork) ?: return "no_network"
        if (!can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return "no_wifi"
        val file = File(context.cacheDir, "arriving.m3u")
        try {
            var at = URL(url)
            repeat(6) {
                if (stopped) return "stopped"
                val c = (at.openConnection() as HttpURLConnection).also { web = it }
                try {
                    c.instanceFollowRedirects = false; c.connectTimeout = 15_000; c.readTimeout = 30_000; c.useCaches = false
                    c.setRequestProperty("Accept-Encoding", "identity") // packed, the length would say nothing about the list
                    when (c.responseCode) {
                        200 -> {
                            val size = c.contentLengthLong
                            if (size > MOST) return "too_big"
                            var n = 0L
                            file.outputStream().use { out ->
                                val b = ByteArray(1 shl 16)
                                while (true) { if (stopped) return "stopped"; val k = c.inputStream.read(b); if (k < 0) break; n += k; if (n > MOST) return "too_big"; out.write(b, 0, k) }
                            }
                            return MainActivity.arrived(file, size, sure = false)
                        }
                        301, 302, 303, 307, 308 -> { at = URL(at, c.getHeaderField("Location") ?: return "unavailable"); if (at.protocol != "http" && at.protocol != "https") return "unavailable" }
                        401, 403, 429 -> return "refused"
                        404, 410 -> return "not_found"
                        else -> return "unavailable"
                    }
                } finally { c.disconnect() }
            }
            return "unavailable"
        } catch (_: UnknownHostException) { return "unavailable" } catch (_: IOException) { return if (stopped) "stopped" else "io" } finally { file.delete(); web = null }
    }

    private fun hex(b: ByteBuffer) = hex(MessageDigest.getInstance("SHA-256").apply { update(b) })
    private fun hex(d: MessageDigest) = d.digest().joinToString("") { "%02x".format(it) }

    companion object {
        const val GET = 1; const val PUT = 2; const val FETCH = 3; const val ADDRESS = 4; const val ENTER = 5; const val TELL = 6; const val STOP = 7
        private const val PIECE = 256 * 1024
        private const val MOST = 100L * 1024 * 1024
        /** By the verdicts of the list store. The same list again is as good as a new one. */
        val WHY = listOf("", "", "empty", "not_a_list", "cut", "", "too_big")

        fun dialog(a: Activity, done: (String) -> Unit) {
            val field = EditText(a).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                hint = "http://…"; isSingleLine = true
            }
            val side = (20 * a.resources.displayMetrics.density).toInt()
            val window = AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(Said.say("list_address"))
                .setMessage(Said.say("address_help"))
                .setView(FrameLayout(a).apply { setPadding(side, 0, side, 0); addView(field) })
                .setNegativeButton(Said.say("cancel"), null).setPositiveButton(Said.say("save")) { _, _ -> done(field.text.toString()) }.show()
            // The keyboard's done key is the same as Save.
            field.setOnEditorActionListener { _, _, _ -> window.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); true }
            field.requestFocus()
        }
    }
}
