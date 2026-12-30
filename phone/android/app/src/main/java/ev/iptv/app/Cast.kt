package ev.iptv.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** The part in C, android/cast_jni.c. */
object CastWire {
    @Volatile var hear: (Int, String) -> Unit = { _, _ -> }
    init { System.loadLibrary("cast") }
    @JvmStatic external fun start()
    @JvmStatic external fun guest(ip: String)
    @JvmStatic external fun order(turn: Int, body: ByteArray)
    @JvmStatic external fun picture(n: Int, jpeg: ByteArray)
    @JvmStatic external fun pack(body: ByteArray): ByteArray?
    @JvmStatic external fun unpack(from: ByteArray, n: Int, used: IntArray): ByteArray?
    @JvmStatic fun told(turn: Int, text: String) = hear(turn, text)
}

/** Finds the Chromecasts and Samsung TVs on the network, carries Blood's messages to one of them, and runs the server that feeds it. */
class Cast(private val context: Context, private val post: (Int, Int, ByteArray) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val out = Executors.newSingleThreadExecutor()
    private val hosts = HashMap<String, Pair<String, Int>>()
    @Volatile private var line: Line? = null
    @Volatile private var tv: Samsung? = null
    /** What plays there comes from here, and not from another phone. */
    @Volatile private var feeds = false
    private var waiting: Pair<Int, String>? = null
    private val wire by lazy { CastWire.apply { hear = this@Cast::told; start() } }

    private val slides by lazy { Slides(context) }
    private fun told(turn: Int, text: String) {
        if (!text.startsWith("served") && !text.startsWith("from") && text != "all" && !text.startsWith("slide")) CastService.awake(context, false)
        post(SERVED, turn, text.toByteArray())
    }

    private inner class Line(val gen: Int, val id: String, val host: String, val port: Int) {
        val raw = Socket()
        @Volatile var secure: SSLSocket? = null
        private var over = false
        fun end(say: Boolean) {
            val first = synchronized(this) { !over.also { over = true } }
            try { raw.close() } catch (_: IOException) {}
            if (first && say && line === this) {
                main.post { hosts.remove(id) } // it may have another address by now
                post(DOWN, gen, ByteArray(0))
            }
        }
        fun run() {
            try {
                raw.tcpNoDelay = true
                raw.connect(InetSocketAddress(host, port), 5000)
                raw.soTimeout = 5000
                val s = anyone.socketFactory.createSocket(raw, host, port, true) as SSLSocket
                s.startHandshake()
                raw.soTimeout = 0
                secure = s
                if (line !== this) return end(false)
                post(UP, gen, ByteArray(0))
                hear(s)
            } catch (_: IOException) {}
            end(true)
        }
        private fun hear(s: SSLSocket) {
            var b = ByteArray(1 shl 16)
            var n = 0
            val used = IntArray(1)
            while (line === this) {
                if (n == b.size) b = b.copyOf(n * 2)
                val k = s.inputStream.read(b, n, b.size - n)
                if (k < 0) return
                n += k
                while (true) {
                    val m = wire.unpack(b, n, used)
                    if (used[0] < 0) return
                    if (m == null || used[0] == 0) break
                    post(SAID, gen, m)
                    b.copyInto(b, 0, used[0], n)
                    n -= used[0]
                }
            }
        }
    }

    /** Called on the thread that draws: never waits. */
    fun order(op: Int, number: Int, body: ByteArray) {
        when (op) {
            SLIDE -> { CastService.awake(context, true, 20_000); slides.order(number, body) { wire.picture(number, it) } }
            FIND -> main.post { look() }
            DIAL -> { wire.guest(""); main.post { dial(number, String(body)) } } // the film that is ordered next waits for the new address
            SEND -> out.execute {
                tv?.let { if (it.gen == number) tell(it, String(body)); return@execute }
                val l = line
                if (l?.gen == number) wire.pack(body)?.let { m -> try { l.secure?.outputStream?.write(m) } catch (_: IOException) { l.end(true) } }
            }
            // What was just said, a stop, still has to leave.
            HANG_UP -> { main.post { waiting = null }; out.execute { if (tv?.gen == number) tv = null; line?.let { if (it.gen == number) { line = null; it.end(false) } } } }
            SERVE -> { feeds = body.size > 5; if (feeds) CastService.awake(context, true); wire.order(number, body) }
        }
    }

    /** The screen that knew what plays is gone or begins anew: nobody could stop it any more, so the provider's line is closed. */
    fun reset() {
        main.post { waiting = null }
        out.execute { tv?.let { tv = null; if (feeds) it.ask("AVTransport", "Stop", "<InstanceID>0</InstanceID>") }; line?.let { line = null; it.end(false) } }
        CastService.awake(context, false)
        wire.order(-1, "drop".toByteArray())
    }

    private fun dial(gen: Int, id: String) {
        val at = hosts[id]
        if (at == null) {
            waiting = gen to id
            look()
            main.postDelayed({ if (waiting?.first == gen) { waiting = null; post(DOWN, gen, ByteArray(0)) } }, 9000)
            return
        }
        waiting = null
        line?.end(false)
        line = null
        tv = null
        if (id.startsWith(SAMSUNG)) {
            wire.guest(at.first)
            val t = Samsung(gen, at.first)
            tv = t
            Thread({ if (!t.dial()) gone(t, id) else if (tv === t) post(UP, gen, ByteArray(0)) }, "samsung").start()
            return
        }
        val l = Line(gen, id, at.first, at.second)
        line = l
        wire.guest(at.first)
        Thread({ l.run() }, "cast").start()
    }

    /** "service\nquestion\nwhat belongs to it", on the thread [out]. */
    private fun tell(t: Samsung, order: String) {
        val f = order.split("\n", limit = 3)
        if (f.size < 3) return
        val answer = t.ask(f[0], f[1], f[2])
        if (tv !== t) return
        if (answer == null) gone(t, null) else post(SAID, t.gen, "${f[1]}\n$answer".toByteArray())
    }

    private fun gone(t: Samsung, id: String?) {
        if (tv !== t) return
        tv = null
        main.post { hosts.keys.removeAll { if (id != null) it == id else it.startsWith(SAMSUNG) } } // it may have another address by now
        post(DOWN, t.gen, ByteArray(0))
    }

    private fun look() {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return
        val queue = ArrayDeque<NsdServiceInfo>()
        var busy = false; var again = 20
        fun next() {
            val s = queue.removeFirstOrNull() ?: run { busy = false; return }
            busy = true // older systems resolve only one at a time
            @Suppress("DEPRECATION")
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) { main.post { found(r); next() } }
                override fun onResolveFailed(r: NsdServiceInfo, code: Int) {
                    Log.i("IPTV", "CAST resolve failed $code")
                    // A box is being resolved at this moment.
                    if (code == NsdManager.FAILURE_ALREADY_ACTIVE && again-- > 0) main.postDelayed({ queue.addFirst(s); next() }, 200) else main.post { next() }
                }
            })
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) { main.post { queue.add(s); if (!busy) next() } }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) { main.postDelayed({ try { nsd.stopServiceDiscovery(this) } catch (_: IllegalArgumentException) {} }, 8000) }
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        nsd.discoverServices("_googlecast._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        Thread({ Samsung.find { id, name, host -> main.post { found(SAMSUNG + id, name, host, 0) } } }, "samsung-find").start()
    }

    private fun found(r: NsdServiceInfo) {
        fun word(k: String) = r.attributes[k]?.let { String(it) }
        val id = word("id") ?: return
        @Suppress("DEPRECATION")
        val all = if (Build.VERSION.SDK_INT >= 34) r.hostAddresses else listOfNotNull(r.host)
        val host = all.firstNotNullOfOrNull { it as? Inet4Address }?.hostAddress ?: return
        // The first bit says that it has a picture; a loudspeaker has none.
        if (((word("ca")?.toLongOrNull() ?: 0) and 1) == 0L) return
        found(id, word("fn") ?: "Chromecast", host, r.port)
    }

    private fun found(id: String, name: String, host: String, port: Int) {
        hosts[id] = host to port
        post(FOUND, 0, "$id\n${name.replace('\n', ' ')}\n$host".toByteArray())
        waiting?.let { if (it.second == id) dial(it.first, id) }
    }

    companion object {
        const val SAMSUNG = "samsung-"
        const val FOUND = 15; const val UP = 16; const val SAID = 17; const val DOWN = 18; const val SERVED = 19
        const val DIAL = 12; const val SEND = 13; const val HANG_UP = 14; const val SERVE = 15; const val FIND = 16; const val SLIDE = 19
        /** A Chromecast signs its own certificate, and there is nothing to know it by. */
        @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
        private val anyone: SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {}
                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }), null)
        }
    }
}

/** Keeps the app and the Wi-Fi awake while a TV lives on this device. */
class CastService : Service() {
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    override fun onBind(i: Intent?): IBinder? = null
    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        Said.open { f -> try { assets.open(f).bufferedReader().readText() } catch (_: java.io.IOException) { null } }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("cast", "TV", NotificationManager.IMPORTANCE_LOW))
        startForeground(2, Notification.Builder(this, "cast").setSmallIcon(R.drawable.mark).setContentTitle(Said.say("casting_to_tv")).build())
        cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bullet:cast").apply { acquire() }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bullet:cast").apply { acquire() }
    }
    override fun onStartCommand(i: Intent?, flags: Int, id: Int) = START_NOT_STICKY
    /** Swiped away among the recent apps. */
    override fun onTaskRemoved(i: Intent?) { MainActivity.uncast() }
    override fun onDestroy() { cpu?.release(); wifi?.release() }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        private var last = 0
        /** [rest]: how long after the last call it may sleep again. */
        fun awake(c: Context, on: Boolean, rest: Long = if (on) 0 else 5000) {
            main.post {
                val mine = ++last
                val i = Intent(c, CastService::class.java)
                if (on) try { c.startForegroundService(i) } catch (_: IllegalStateException) {} // from behind another app, when it already runs
                if (rest > 0) main.postDelayed({ if (mine == last) c.stopService(i) }, rest) // the next episode or picture may follow at once
            }
        }
    }
}
