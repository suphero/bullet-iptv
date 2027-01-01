package ev.iptv.app

import java.io.File
import android.util.Log
import android.util.AtomicFile
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Carries out what the screens ask of the connection to the box and tells them what happens. [tell] takes a LINK event. */
class BoxLink(private val context: Context, private val tell: (ByteArray) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    /** Dials and sends, one after another. */
    private val out = Executors.newSingleThreadExecutor()
    private val vault = Vault(context)
    /** Favourites, hidden groups and places. Names of films are in it: never log it. */
    private val house = AtomicFile(File(context.noBackupFilesDir, "house.json"))
    private val files = Executors.newSingleThreadExecutor()
    @Volatile private var line: Line? = null
    val lists = Lists(context, ::context) { text -> post(LIST, 0, text.toByteArray()) }
    private val cast = Cast(context, ::post)
    private var ticking = false
    private var counting = false

    private inner class Line(val gen: Int, val host: String, val port: Int, val print: String) {
        val raw = Socket()
        @Volatile var secure: SSLSocket? = null
        @Volatile var over = false

        /** Told once, and only while this is still the connection in use. */
        fun end(say: Boolean) {
            val first = synchronized(this) { !over.also { over = true } }
            // Closing the plain socket never waits, unlike closing the secure one.
            try { raw.close() } catch (_: IOException) {}
            if (first && say && line === this) post(CLOSED, gen)
        }

        fun open() {
            try {
                raw.tcpNoDelay = true
                raw.connect(InetSocketAddress(host, port), 5000)
                raw.soTimeout = 5000
                val s = context(print).socketFactory.createSocket(raw, host, port, true) as SSLSocket
                s.startHandshake()
                raw.soTimeout = 0
                secure = s
                if (line !== this) return end(false)
                post(CONNECTED, gen)
                Thread({ hear(s) }, "box-link").start()
            } catch (_: IOException) { end(true) }
        }

        private fun hear(s: SSLSocket) {
            val b = ByteArray(1 shl 16)
            try {
                val input = s.inputStream
                while (!over) {
                    val n = input.read(b)
                    if (n < 0) break
                    if (line === this) post(BYTES, gen, b.copyOf(n))
                }
            } catch (_: IOException) {}
            end(true)
        }
    }

    /** The box signs its own certificate: it is known by its hash alone, never by name or date. */
    @SuppressLint("CustomX509TrustManager")
    private fun context(print: String): SSLContext = SSLContext.getInstance("TLSv1.2").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                val h = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded)
                if (Base64.encodeToString(h, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP) != print) throw CertificateException("another box")
            }
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }), null)
    }

    /** What came of a backup; see APP_LINK_BACKUP in shell.h. */
    fun file(what: String) = post(FILE, 0, what.toByteArray())
    private fun post(kind: Int, gen: Int = 0, body: ByteArray = ByteArray(0)) =
        tell(ByteBuffer.allocate(5 + body.size).order(ByteOrder.LITTLE_ENDIAN).put(kind.toByte()).putInt(gen).put(body).array())

    fun open() {
        val kept = try { house.readFully() } catch (_: IOException) { ByteArray(0) }
        post(HOUSE, 0, "${clock()} ${Said.device()}\n".toByteArray() + kept)
        out.execute { post(OPEN, 0, vault.get() ?: ByteArray(0)) } // empty: there is no box
        if (!counting) { counting = true; minute() } // every new screen comes through here
    }
    fun code(text: String) = post(CODE, 0, ((if ('\n' in text) "" else text) + "\n" + name()).toByteArray())
    /** The same for a code that a link brought: Blood asks the person first. */
    fun ask(text: String) = post(ASK, 0, ((if ('\n' in text) "" else text) + "\n" + name()).toByteArray())
    fun own(turn: Int, json: ByteArray) = post(OWN, turn, json)
    /** Nobody is left who could hear the box. */
    fun drop() { line?.end(false) }
    fun noCamera() = post(NO_CAMERA)
    /** See [Cast.reset]. */
    fun uncast() = cast.reset()
    fun press(what: String) = post(PRESS, 0, what.toByteArray())
    fun awake(on: Boolean) = if (on) post(WAKE, 0, clock().toByteArray()) else post(SLEEP)

    private fun name() = (if (Build.VERSION.SDK_INT >= 25) Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) else null)
        ?.replace('\n', ' ') ?: Build.MODEL

    /** Called by the screens, on the thread that draws: never waits. */
    fun order(op: Int, gen: Int, data: ByteArray) {
        when (op) {
            DIAL -> {
                val f = String(data).split('\n')
                if (f.size != 3) return
                line?.end(false)
                val l = Line(gen, f[0], f[1].toInt(), f[2])
                line = l
                Thread({ l.open() }, "box-dial").start()
                ticks()
            }
            SEND -> out.execute {
                val l = line
                if (l?.gen == gen) try { l.secure?.outputStream?.write(data) } catch (_: IOException) { l.end(true) }
            }
            LISTS -> { ticks(); lists.order(gen, String(data)) }
            HANG_UP -> line?.let { if (it.gen == gen) it.end(false) }
            BROWSE -> main.post { look() }
            KEEP -> out.execute { vault.put(data) }
            FORGET -> out.execute { vault.put(null) }
            KEEP_HOUSE -> files.execute { try { house.startWrite().let { it.write(data); house.finishWrite(it) } } catch (_: IOException) { Log.w("APP", "house not kept") } }
            PLAYER -> { ticks(); main.post { MainActivity.own(gen, data) } }
            in Cast.DIAL..Cast.FIND, Cast.SLIDE -> { ticks(); cast.order(op, gen, data) }
            SPEAK -> Said.speak(String(data))
            BACKUP -> { if (gen == 2) main.post { MainActivity.readFile() } else String(data).let { t -> main.post { MainActivity.saveFile(t.substringBefore('\n'), t.substringAfter('\n')) } } }
            SHARE -> main.post {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, String(data))
                context.startActivity(Intent.createChooser(send, Said.say("send_to_mac")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            LATER -> { ticks(); main.postDelayed({ post(TICK) }, gen.toLong()) }
            NOW -> String(data).let { t -> main.post { RemoteService.show(context, t, gen == 1) } }
        }
    }

    /** One tick a second for Blood's own waiting: a box that does not answer, the countdown to the next episode. */
    private fun ticks() { main.post { if (!ticking) { ticking = true; tick() } } }

    /** The time of day, and how many minutes east of UTC it is here. */
    private fun clock(): String { val now = System.currentTimeMillis(); return "$now ${java.util.TimeZone.getDefault().getOffset(now) / 60_000}" }
    private fun tick() { post(TICK); main.postDelayed(::tick, 1000) }
    /** Without a box or a stream nothing ticks; the programmes on the screen still have to move on. */
    private fun minute() { main.postDelayed({ if (!ticking) post(TICK); minute() }, 60_050 - System.currentTimeMillis() % 60_000) }

    /** Looks for boxes, for a few seconds: one whose address changed, or one to pair with. */
    private fun look() {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val found = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) = resolve(nsd, s)
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) { main.postDelayed({ stop() }, 6000) }
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            private fun stop() { try { nsd.stopServiceDiscovery(this) } catch (_: IllegalArgumentException) {} }
        }
        nsd.discoverServices("_iptvbox._tcp", NsdManager.PROTOCOL_DNS_SD, found)
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, s: NsdServiceInfo, tries: Int = 10): Unit = nsd.resolveService(s, object : NsdManager.ResolveListener {
        override fun onServiceResolved(r: NsdServiceInfo) {
            val id = r.attributes["i"]?.let { String(it) } ?: return
            val host = (r.host as? Inet4Address)?.hostAddress ?: return
            post(FOUND, 0, "$id\n$host\n${r.port}".toByteArray())
        }
        /** Older systems resolve only one at a time, and Chromecasts are looked for at the same moment. */
        override fun onResolveFailed(r: NsdServiceInfo, code: Int) { if (code == NsdManager.FAILURE_ALREADY_ACTIVE && tries > 0) main.postDelayed({ resolve(nsd, s, tries - 1) }, 300) }
    })

    private companion object {
        const val TICK = 0; const val CONNECTED = 1; const val BYTES = 2; const val CLOSED = 3; const val FOUND = 4
        const val OPEN = 5; const val CODE = 6; const val SLEEP = 7; const val WAKE = 8; const val NO_CAMERA = 9; const val PRESS = 10; const val OWN = 11; const val ASK = 12; const val HOUSE = 13; const val LIST = 14; const val LISTS = 11; const val KEEP_HOUSE = 10
        const val DIAL = 1; const val SEND = 2; const val HANG_UP = 3; const val BROWSE = 4; const val KEEP = 5; const val FORGET = 6; const val NOW = 7; const val SHARE = 17; const val SPEAK = 18; const val PLAYER = 8; const val LATER = 20; const val BACKUP = 21; const val FILE = 20
    }
}
