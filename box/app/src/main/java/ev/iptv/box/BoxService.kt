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
import ev.iptv.box.data.Expiry
import ev.iptv.box.data.GuideDesk
import ev.iptv.box.data.GuideFetch
import ev.iptv.box.data.GuideFile
import ev.iptv.box.data.ListDesk
import ev.iptv.box.data.ListFile
import ev.iptv.box.data.small
import ev.iptv.box.data.ListTransfer
import ev.iptv.box.data.Lists
import ev.iptv.box.data.Lock
import ev.iptv.box.data.Renewal
import ev.iptv.box.data.Shared
import ev.iptv.box.data.Vault
import ev.iptv.box.link.Phones
import ev.iptv.box.link.Server
import ev.iptv.box.link.Store
import ev.iptv.box.list.BloodCore
import ev.iptv.box.list.Book
import ev.iptv.box.list.coversUrl
import ev.iptv.box.list.endsIn
import ev.iptv.box.list.endsUrl
import ev.iptv.box.list.household
import ev.iptv.box.list.smallGuide
import ev.iptv.box.play.Hdcp
import ev.iptv.box.play.Lamp
import ev.iptv.box.play.Last
import ev.iptv.box.play.Phase
import ev.iptv.box.play.Player
import ev.iptv.box.play.PositionDb
import ev.iptv.box.play.Positions
import ev.iptv.box.play.Spot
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
    private val hdcp = Hdcp()
    private val lamp = Lamp(hdcp::read, { ms, f -> val r = Runnable(f); main.postDelayed(r, ms); { main.removeCallbacks(r) } }) { Log.i("BOX", "the TV went off"); remote.dark() }
    lateinit var remote: Remote; private set
    /** Screen thread only, except [Lists.now]. */
    val lists: Lists by lazy {
        Lists(store("lists.json"), ::playing, { filesDir.usableSpace }, ::wipe, { Said.say("tv.list_n", "$it") }, { ms, f -> main.postDelayed(f, ms) }, ::parts, ::tellLists, ::other)
    }
    /** The first list lives where the only one did. */
    private fun of(id: Int, name: String) = name.substringBefore('.') + (if (id == 1) "" else "-$id") + if ('.' in name) ".json" else ""
    private fun wipe(id: Int) {
        for (d in listOf("list", "guide")) File(filesDir, of(id, d)).deleteRecursively()
        for (f in listOf("renewal.json", "guide.json", "ends.json")) AtomicFile(File(filesDir, of(id, f))).delete()
        Vault(this, of(id, "list-address")).drop(); Vault(this, of(id, "list-guide")).drop()
        if (prefs.contains(of(id, "past"))) prefs.edit().remove(of(id, "past")).apply()
    }
    private fun parts(id: Int): Lists.Parts {
        val list = ListFile(File(filesDir, of(id, "list"))); lateinit var p: Lists.Parts
        /** What the phones hear of a list is about the one in use. */
        fun used() = lists.now.parts === p
        // One small request more after the list, for the covers of its series.
        fun download(url: String) = Download(list.fetched({ small(coversUrl(url)) }) { main.post { if (used()) p.desk.tell() } })
        val renewal = Renewal(kept(of(id, "renewal.json")), Vault(this, of(id, "list-address")), System::currentTimeMillis,
            playing = ::playing, fetch = { url, done -> download(url).start(url) { why -> main.post { done(why); lists.landed(id, why) } } }, wait = { lists.busyBeside(id, false) }, moved = { p.guide.give("") }) { if (used()) p.desk.tell() else tellLists(); main.post(lists::beat) }
        // What ended in the last day is kept only for a list whose channels can be watched after the hour ("past"; known also before the list is read again). A core of its own makes the small guide: whatever a downloaded file does to it, the list on the TV goes on.
        val guideFile = GuideFile(File(filesDir, of(id, "guide"))) { files -> val c = BloodCore(); try { smallGuide(files, c, System.currentTimeMillis() / 1000, if (prefs.getBoolean(of(id, "past"), false)) Hours.DAY else 0) } finally { c.close() } }
        val fetch = GuideFetch(guideFile)
        fun came(done: (String?) -> Unit): (String?) -> Unit = { why -> main.post { if (why == null && used()) showGuide(); done(why); lists.beat() } }
        val guide = GuideDesk(guideFile, kept(of(id, "guide.json")), Vault(this, "guide-address"), System::currentTimeMillis, ::playing, wait = { lists.busyBeside(id, true) },
            fetch = { urls, done -> fetch.start(urls, false, came(done)) }, look = { urls, done -> fetch.start(urls, true, came(done)) }, more = { lists.now.guideMore }, given = Vault(this, of(id, "list-guide"))) { if (used()) { server?.broadcast(it); MainActivity.shown?.settled() } }
        val ends = Expiry(kept(of(id, "ends.json")), renewal::address, System::currentTimeMillis, ::playing, wait = { lists.busyBeside(0, true) }, to = ::endsUrl, fetch = { url, done ->
            var at = 0L
            Download({ from, _ -> endsIn(from).let { n -> if (n >= 0) { at = n; null } else if (n == -2L) "refused" else "odd" } }).start(url) { why -> main.post { done(why, at) } }
        }) { if (used()) p.desk.tell(); main.post(lists::beat) }
        val desk = ListDesk(list, renewal, more = { lists.now.more }, ends = ends) { server?.broadcast(it); tellLists(); MainActivity.shown?.let { a -> readList(); a.settled() } }
        return Lists.Parts(list, renewal, guideFile, guide, desk, ends).also { p = it }
    }
    private var toldLists = ""
    /** The same is not told twice. */
    private fun tellLists() { val o = lists.info(); val s = o.toString(); if (s != toldLists) { toldLists = s; server?.broadcast(o) }; MainActivity.shown?.settled() }
    /** Another list is in use. */
    private fun other() {
        shownGuide = -1
        if (read != -1) { read = -1; book.other() }
        if (MainActivity.shown == null) lists.now.guide.fromList(emptyList()) // nobody reads the list now
        lists.now.desk.tell(); lists.now.guide.tell()
    }
    private fun playing() = remote.busy
    private var shownGuide = -1
    private fun showGuide() { val g = lists.now.guideFile; val f = g.current ?: return; if (g.meta.version != shownGuide) { shownGuide = g.meta.version; book.guide(f) } }
    private lateinit var shared: Shared
    private lateinit var positions: Positions
    private val setup by lazy { Setup(this, remote, lists, phones, book, Lock(kept("pin.json"), System::currentTimeMillis)) }
    fun setup() = setup
    /** No list and nobody paired: as it came. */
    fun fresh() = !lists.now.list.there && phones.all().isEmpty()

    /** The list for the TV's own pages. Read when they are first shown, and again when another list came. */
    val book by lazy { Book(::BloodCore, Executors.newSingleThreadExecutor()) { f -> main.post(f) }.also { b -> b.onNews = { arrived = it; news.write(JSONArray(it).toString()); b.house(house()) }; b.onGuides = { urls, past -> prefs.edit().putBoolean(of(lists.use, "past"), past).apply(); lists.now.guide.fromList(urls) } } }
    private var read = -1
    private val news by lazy { kept("arrived.json") }
    private var arrived: List<String>? = null
    private fun house(): String {
        val a = arrived ?: (try { JSONArray(news.read().ifEmpty { "[]" }).let { a -> List(a.length()) { a.getString(it) } } } catch (_: org.json.JSONException) { emptyList() }).also { arrived = it }
        return household(shared.json(), positions.since(0), a)
    }
    private val tellHouse = Runnable { book.house(house()) }
    private fun readList() { val n = lists.now; if (n.version != read) { read = n.version; showGuide(); book.read(n.list.current, house()) } }
    /** What is asked for and is not about playing. */
    private fun answer(m: JSONObject): JSONObject? {
        if (m.optString("t") != "invite") return lists.answer(m) ?: lists.now.desk.answer(m) ?: lists.now.guide.answer(m)
        val link = invite { pairing.invite().key } ?: return JSONObject().put("t", "error").put("why", "busy")
        return JSONObject().put("t", "invited").put("link", link.text())
    }
    private val beat = object : Runnable { override fun run() { beat(); main.postDelayed(this, 300_000) } }
    /** The list goes first when both are due. */
    private fun beat() = lists.beat()
    private val phones by lazy {
        Phones(kept("phones.json"))
    }
    /** A small file that is whole or as it was before. */
    private fun kept(name: String) = Careful(store(name), ::full)
    private fun full() { server?.broadcast(JSONObject().put("t", "note").put("why", "full")) }
    private fun store(name: String) = object : Store {
        private val file = AtomicFile(File(filesDir, name))
        override fun read() = try { String(file.readFully()) } catch (e: IOException) { "" }
        override fun write(text: String) {
            val out = file.startWrite()
            try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out); throw e }
        }
    }

    /** The screen came to the front or was made anew. */
    fun attach(a: MainActivity) {
        a.view().let { player.show(it.frame, it.surface, it.subtitles); it.size(remote.size); it.bar.prepared = player::prepared }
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
        player.last = prefs.getString("audio", null)?.let { Last(it, prefs.getString("sub", null), prefs.getString("tracks", null)?.let { t -> Spot(prefs.getInt("audioAt", 0), prefs.getInt("subAt", -1).takeIf { n -> n >= 0 }, t) }) }
        player.onPick = { prefs.edit().putString("audio", it.audio).putString("sub", it.sub).putString("tracks", it.spot?.layout).putInt("audioAt", it.spot?.audio ?: 0).putInt("subAt", it.spot?.sub ?: -1).apply() }
        remote = Remote(player, Volume(this, player::gain), phones, positions, shared, ::answer,
            cast = { server?.broadcast(it) }, drop = { pairing.withdraw(); server?.drop(it) }, front = { if (MainActivity.shown == null) Awake.toFront(this) }, able = { Awake.able(Build.VERSION.SDK_INT, MainActivity.shown != null) },
            later = { ms, f -> val r = Runnable(f); main.postDelayed(r, ms); { main.removeCallbacks(r) } })
        player.onChange = remote::changed
        remote.onState = { s, next, left -> MainActivity.shown?.show(s, next, left); lamp.watch(remote.busy && s.phase != Phase.PAUSED); beat() }
        remote.onHouse = { main.removeCallbacks(tellHouse); main.postDelayed(tellHouse, 300) }
        remote.onAct = { MainActivity.shown?.view()?.bar?.poke() }
        remote.size = prefs.getInt("size", 1)
        remote.leave(prefs.getInt("alone", 3))
        remote.onAlone = { prefs.edit().putInt("alone", it).apply() }
        remote.onSpeak = { Said.speak(it); prefs.edit().putString("lang", it).apply(); MainActivity.shown?.settled() }
        remote.onSize = { MainActivity.shown?.view()?.size(it); prefs.edit().putInt("size", it).apply() }
        remote.numbers = {
            val (seen, lost, db) = player.numbers()
            JSONObject().put("seen", seen).put("lost", lost).put("db", db ?: JSONObject.NULL).put("kb", android.os.Debug.getPss())
        }
    }

    private fun receive(name: String): Pair<ListFile?, String?> = FutureTask { lists.receive(name) }.also { main.post(it) }.get()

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
            val s = Server(socket, pairing, phones, onPaired = { p -> main.post { MainActivity.shown?.tell(Said.say("tv.paired", p.name)) } }, greeting = ::greeting, transfer = ListTransfer({ lists.now.run { ListTransfer.From(list, guideFile, more, guideMore) } }, ::receive, { f, ok -> main.post { lists.received(f, ok) } }) { main.post { lists.now.desk.tell() } }::serve) { phone, m, reply -> main.post { remote.handle(phone, m, reply) } }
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
    override fun onDestroy() { synchronized(this) { gone = true; server?.stop(); announce?.stop() }; now = null; main.removeCallbacks(beat); remote.stop(); hdcp.release(); player.release(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PORT = 27800
        /** The running service; screen thread only. */
        var now: BoxService? = null; private set
        fun start(context: Context) { context.startForegroundService(Intent(context, BoxService::class.java)) }
    }
}
