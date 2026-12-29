package ev.iptv.box

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import ev.iptv.box.link.Careful
import ev.iptv.box.link.Announce
import ev.iptv.box.link.Identity
import ev.iptv.box.link.Pairing
import ev.iptv.box.data.Download
import ev.iptv.box.data.GuideDesk
import ev.iptv.box.data.GuideFetch
import ev.iptv.box.data.GuideFile
import ev.iptv.box.data.ListDesk
import ev.iptv.box.data.ListFile
import ev.iptv.box.data.ListTransfer
import ev.iptv.box.data.Lock
import ev.iptv.box.data.Renewal
import ev.iptv.box.data.Shared
import ev.iptv.box.data.Vault
import ev.iptv.box.link.Phones
import ev.iptv.box.link.Server
import ev.iptv.box.link.Store
import ev.iptv.box.list.BloodCore
import ev.iptv.box.list.Book
import ev.iptv.box.list.household
import ev.iptv.box.list.smallGuide
import ev.iptv.box.play.Last
import ev.iptv.box.play.Player
import ev.iptv.box.play.PositionDb
import ev.iptv.box.play.Positions
import ev.iptv.box.ui.Hours
import ev.iptv.box.ui.Invite
import ev.iptv.box.ui.PlayerView
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the link alive while another app, or nothing, is on the screen. */
class BoxService : Service() {
    private val pairing = Pairing(SystemClock::elapsedRealtime)
    private var server: Server? = null
    @Volatile private var gone = false
    /** The link could not be opened yet; the waiting screen says so. */
    @Volatile var trouble = false; private set
    private var announce: Announce? = null
    @Volatile private var fingerprint: String? = null
    private val prefs by lazy { getSharedPreferences("box", MODE_PRIVATE) }
    private val id by lazy { getSharedPreferences("box", MODE_PRIVATE).run { getString("id", null) ?: Pairing.secret(6).also { edit().putString("id", it).apply() } } }
    private val main = Handler(Looper.getMainLooper())
    private lateinit var player: Player
    lateinit var remote: Remote; private set
    private val list by lazy { ListFile(File(filesDir, "list")) }
    /** Screen thread only. */
    private val renewal: Renewal by lazy {
        val download = Download(list.fetched { main.post(desk::tell) })
        Renewal(kept("renewal.json"), Vault(this, "list-address"), System::currentTimeMillis,
            playing = ::playing, fetch = { url, done -> download.start(url) { why -> main.post { done(why) } } }, wait = { guide.busy }) { desk.tell(); main.post(guide::beat) }
    }
    private fun playing() = remote.busy
    /** What ended in the last day is kept only for a list whose channels can be watched after the hour ("past"; known also before the list is read again). A core of its own makes the small guide: whatever a downloaded file does to it, the list on the TV goes on. */
    private val guideFile by lazy { GuideFile(File(filesDir, "guide")) { files -> val c = BloodCore(); try { smallGuide(files, c, System.currentTimeMillis() / 1000, if (prefs.getBoolean("past", false)) Hours.DAY else 0) } finally { c.close() } } }
    val guide: GuideDesk by lazy {
        val fetch = GuideFetch(guideFile)
        GuideDesk(guideFile, kept("guide.json"), Vault(this, "guide-address"), System::currentTimeMillis, ::playing, wait = { renewal.busy },
            fetch = { urls, done -> fetch.start(urls) { why -> main.post { if (why == null) showGuide(); done(why); renewal.beat() } } }) { server?.broadcast(it); MainActivity.shown?.settled() }
    }
    private var shownGuide = -1
    private fun showGuide() { val f = guideFile.current ?: return; if (guideFile.meta.version != shownGuide) { shownGuide = guideFile.meta.version; book.guide(f) } }
    private val desk: ListDesk by lazy { ListDesk(list, renewal) { server?.broadcast(it); MainActivity.shown?.let { a -> readList(); a.settled() } } }
    private lateinit var shared: Shared
    private lateinit var positions: Positions
    private val setup by lazy { Setup(this, remote, renewal, guide, list, phones, book, Lock(kept("pin.json"), System::currentTimeMillis)) }
    fun setup() = setup
    /** No list and nobody paired: as it came. */
    fun fresh() = !list.there && phones.all().isEmpty()

    /** The list for the TV's own pages. Read when they are first shown, and again when another list came. */
    val book by lazy { Book(::BloodCore, Executors.newSingleThreadExecutor()) { f -> main.post(f) }.also { b -> b.onNews = { arrived = it; news.write(JSONArray(it).toString()); b.house(house()) }; b.onGuides = { urls, past -> prefs.edit().putBoolean("past", past).apply(); guide.fromList(urls) } } }
    private var read = -1
    private val news by lazy { kept("arrived.json") }
    private var arrived: List<String>? = null
    private fun house(): String {
        val a = arrived ?: (try { JSONArray(news.read().ifEmpty { "[]" }).let { a -> List(a.length()) { a.getString(it) } } } catch (_: org.json.JSONException) { emptyList() }).also { arrived = it }
        return household(shared.json(), positions.since(0), a)
    }
    private val tellHouse = Runnable { book.house(house()) }
    private fun readList() { if (list.meta.version != read) { read = list.meta.version; showGuide(); book.read(list.current, house()) } }
    /** What is asked for and is not about playing. */
    private fun answer(m: JSONObject): JSONObject? {
        if (m.optString("t") != "invite") return desk.answer(m) ?: guide.answer(m)
        val link = invite { pairing.invite().key } ?: return JSONObject().put("t", "error").put("why", "busy")
        return JSONObject().put("t", "invited").put("link", link.text())
    }
    private val beat = object : Runnable { override fun run() { beat(); main.postDelayed(this, 300_000) } }
    /** The list goes first when both are due. */
    private fun beat() { renewal.beat(); guide.beat() }
    private val phones by lazy {
        Phones(kept("phones.json"))
    }
    /** A small file that is whole or as it was before. */
    private fun kept(name: String) = Careful(object : Store {
        private val file = AtomicFile(File(filesDir, name))
        override fun read() = try { String(file.readFully()) } catch (e: IOException) { "" }
        override fun write(text: String) {
            val out = file.startWrite()
            try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out); throw e }
        }
    }) { server?.broadcast(JSONObject().put("t", "note").put("why", "full")) }

    /** The screen came to the front or was made anew. */
    fun attach(a: MainActivity) {
        a.view().let { player.show(it.frame, it.surface, it.subtitles); it.size(remote.size) }
        remote.uncovered()
        a.serve(this)
        readList()
        a.show(player.status(), null, null)
    }
    fun detach(v: PlayerView) { player.hide(v.surface); remote.covered() }

    private fun makeRemote() {
        val prefs = getSharedPreferences("box", MODE_PRIVATE)
        player = Player(this)
        shared = Shared(kept("shared.json")); positions = Positions(PositionDb(this), System::currentTimeMillis)
        player.last = prefs.getString("audio", null)?.let { Last(it, prefs.getString("sub", null)) }
        player.onPick = { prefs.edit().putString("audio", it.audio).putString("sub", it.sub).apply() }
        remote = Remote(player, Volume(this, player::gain), phones, positions, shared, ::answer,
            cast = { server?.broadcast(it) }, drop = { pairing.withdraw(); server?.drop(it) }, front = { if (MainActivity.shown == null) Awake.toFront(this) }, able = { Awake.able(Build.VERSION.SDK_INT, MainActivity.shown != null) },
            later = { ms, f -> val r = Runnable(f); main.postDelayed(r, ms); { main.removeCallbacks(r) } })
        player.onChange = remote::changed
        remote.onState = { s, next, left -> MainActivity.shown?.show(s, next, left); beat() }
        remote.onHouse = { main.removeCallbacks(tellHouse); main.postDelayed(tellHouse, 300) }
        remote.onAct = { MainActivity.shown?.view()?.bar?.poke() }
        remote.size = prefs.getInt("size", 1)
        remote.onSpeak = { Said.speak(it); prefs.edit().putString("lang", it).apply(); MainActivity.shown?.settled() }
        remote.onSize = { MainActivity.shown?.view()?.size(it); prefs.edit().putInt("size", it).apply() }
        remote.numbers = {
            val (seen, lost, db) = player.numbers()
            JSONObject().put("seen", seen).put("lost", lost).put("db", db ?: JSONObject.NULL).put("kb", android.os.Debug.getPss())
        }
    }

    /** The first thing a phone hears; asked on its own thread. */
    private fun greeting(): JSONObject? {
        val f = FutureTask { remote.state() }
        main.post(f)
        return try { f.get(2, TimeUnit.SECONDS) } catch (e: TimeoutException) { null }
    }

    /** For the waiting screen: null while there is no network or the port is not open yet. */
    fun invite(): Invite? = invite { pairing.current().key }

    private fun invite(key: () -> String): Invite? {
        val print = fingerprint ?: return null
        val net = getSystemService(ConnectivityManager::class.java)
        val host = net.getLinkProperties(net.activeNetwork)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress } ?: return null
        return Invite(host.hostAddress ?: return null, PORT, print, key(), id)
    }

    override fun onCreate() {
        super.onCreate()
        words(this)
        now = this
        makeRemote()
        MainActivity.shown?.let(::attach) // the first screen is there before the service
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("box", getString(R.string.app), NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "box").setSmallIcon(R.drawable.mark).setContentTitle(getString(R.string.app)).build())
        thread(name = "link") { open() }
        main.postDelayed(beat, 60_000) // the network needs a moment after boot
    }

    /** Right after boot the key store may not be ready, and another app may hold the port: tries until it works. */
    private fun open() {
        var wait = 1000L
        while (!gone) {
            try { listen(); trouble = false; return } catch (e: Exception) { Log.w("BOX", "link not open: ${e.javaClass.simpleName}") }
            trouble = true
            Thread.sleep(wait)
            wait = minOf(wait * 2, 30_000)
        }
    }

    private fun listen() {
        // IPv4 only: a neighbour can take any number of IPv6 addresses.
        val socket = Identity.context().serverSocketFactory.createServerSocket(PORT, 50, InetAddress.getByAddress(ByteArray(4))) as SSLServerSocket
        try {
            socket.enabledProtocols = arrayOf("TLSv1.2")
            val s = Server(socket, pairing, phones, onPaired = { p -> main.post { MainActivity.shown?.tell(Said.say("tv.paired", p.name)) } }, greeting = ::greeting, transfer = ListTransfer(list, guideFile) { main.post(desk::tell) }::serve) { phone, m, reply -> main.post { remote.handle(phone, m, reply) } }
            fingerprint = Identity.fingerprint()
            synchronized(this) {
                if (gone) { socket.close(); return }
                server = s
                announce = Announce(this, PORT, id)
            }
            s.start()
        } catch (e: Exception) { socket.close(); throw e } // or the port would stay taken for every later try
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int) = START_STICKY
    override fun onDestroy() { synchronized(this) { gone = true; server?.stop(); announce?.stop() }; now = null; main.removeCallbacks(beat); remote.stop(); player.release(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PORT = 27800
        /** The running service; screen thread only. */
        var now: BoxService? = null; private set
        fun start(context: Context) { context.startForegroundService(Intent(context, BoxService::class.java)) }
    }
}
