package ev.iptv.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.view.WindowManager
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import org.bloodlang.ui.BloodView

class MainActivity : Activity() {
    private lateinit var view: BloodView
    private var player: Own? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Said.open { f -> try { assets.open(f).bufferedReader().readText() } catch (_: java.io.IOException) { null } }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        val percent = Math.round(resources.configuration.fontScale * 100)
        BloodView.zoom = BloodView.Zoom { side -> Native.zoom(percent, side) }
        view = BloodView(this, BloodView.Blending.LINEAR, BloodView.SurfaceMode.TRANSLUCENT).apply { id = R.id.blood } // a video lies under it
        view.setDarkStatusBarIcons(false)
        val own = Own(this, { turn, json -> box?.own(turn, json) }) { on ->
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        player = own
        setContentView(FrameLayout(this).apply { for (v in listOf(own.under, view, own.over)) addView(v, MATCH_PARENT, MATCH_PARENT) })
        screen = this
        loader.hashCode()
        worker.execute { loadList() }
        // One link per process, like the pictures: what it tells goes to the screen that is open.
        if (box == null) box = BoxLink(applicationContext) { b -> screen?.let { s -> s.runOnUiThread { s.post(Native.LINK, b) } } }
        box?.open()
        box?.uncast() // a new screen knows nothing of what an earlier one sent to a Chromecast
        if (BuildConfig.MEASURE) asked = Intent(intent)
        opened(intent)
    }

    override fun onStart() { super.onStart(); player?.back(); if (asleep) box?.awake(true); asleep = false }
    /** While the TV plays the connection stays, for the lock screen and the volume keys. What plays here needs none. */
    override fun onStop() { player?.left(RemoteService.here); if (!RemoteService.on || RemoteService.here) { asleep = true; box?.awake(false) }; super.onStop() }
    private var asleep = false
    private val shown get() = hasWindowFocus() || window.decorView.windowVisibility == android.view.View.VISIBLE

    /** iptvbox://pair… from the camera app. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); opened(i) }
    private fun opened(i: Intent) {
        i.data?.takeIf { it.scheme == "iptvbox" }?.let { box?.ask(it.toString()) }
        setIntent(Intent()) // a screen that is made anew does not ask again
        if (BuildConfig.MEASURE) i.getStringExtra("box")?.let { box?.code(it) }
    }
    /** What a measurement asked for at the start; other apps can send such words too, so a normal build ignores them. */
    private var asked = Intent()

    /** The place of the list that waits for an answer. */
    private var askedPlace = 1
    private fun dir(place: Int) = File(filesDir, Lists.named("list", place)).apply { mkdirs() }.path

    /** This place is open now: kept for the next start, and the screen hears it before it gets the list. */
    private fun opened(place: Int) {
        val before = Lists.place
        Lists.place = place
        val kept = File(filesDir, "place")
        if (place != before) try {
            val part = File(filesDir, "place.part")
            part.writeText("$place")
            if (!part.renameTo(kept)) throw IOException()
        } catch (_: IOException) { note("APP place not kept") }
        box?.lists?.run { tellPlace(); if (place != before) changeGuide(before) }
    }

    /** Opens the list in use, takes in one that was put beside it, and hands it to the screen. */
    private fun loadList() {
        val given = File(getExternalFilesDir(null), "list.m3u")
        val t0 = System.nanoTime()
        try { File(filesDir, "place").readText().toIntOrNull()?.let { Lists.place = it } } catch (_: IOException) {}
        opened(Lists.place)
        val opened = Native.listOpen(dir(Lists.place))
        // The old list first: what is said about the new one comes after it.
        var ready = opened == 0 && showList()
        if (given.exists()) ready = take(given) || ready else if (!ready) showList()
        box?.lists?.showGuide()
        note("APP home since_start_ms=${android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()}")
        note("APP list opened=$opened ready=$ready ms=${(System.nanoTime() - t0) / 1000000}")
        asked.getStringExtra("tab")?.let { 
            post(Native.OPEN_TAB, byteArrayOf(it.toByte(), if (asked.hasExtra("first")) 1 else if (asked.hasExtra("devices")) 2 else if (asked.hasExtra("play")) 3 else if (asked.hasExtra("recs")) 5 else if (asked.hasExtra("playhere")) 4 else 0) + (asked.getStringExtra("type") ?: "").toByteArray())
         }
        // For measuring: "instead ADDRESS" plays this for every entry and keeps nothing; "press KEY,KEY" presses these from the fifth second on.
        asked.getStringExtra("instead")?.let { Native.instead(it) }
        asked.getStringExtra("press")?.split(",")?.let { keys -> runOnUiThread { keys.forEachIndexed { i, key -> window.decorView.postDelayed({ box?.press(key) }, 5000L + 1000 * i) } } }
        asked.getStringExtra("clips")?.let { runOnUiThread { player?.measure(it.split(","), 20) } }
        // For measuring: moves the page down (0), sideways (1) or both (2) for ten seconds.
        asked.getStringExtra("scroll")?.let { way ->
            runOnUiThread { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            view.postDelayed({ note("APP memory kb=${Debug.getPss()}"); post(Native.SCROLL_TEST, byteArrayOf(way.toByte())) }, 2000)
            view.postDelayed({ note("APP memory kb=${Debug.getPss()}") }, 13000)
        }
    }

    /** Hands the list in use to the screen. This and what follows run on the worker: the list store has one owner. */
    private fun showList(): Boolean {
        val ready = Native.listReady()
        post(if (ready != null) Native.LIST_READY else Native.LIST_MISSING, ready ?: ByteArray(0))
        if (ready != null) box?.lists?.tellSha()
        return ready != null
    }

    private fun news(verdict: Int, counts: LongArray = LongArray(2)) = post(Native.LIST_NEWS,
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(verdict).putLong(counts[0]).putLong(counts[1]).array())

    private fun acceptList(place: Int) {
        if (Native.listAccept(dir(place)) != 0) { news(Native.UNREADABLE); return }
        if (place != Lists.place) opened(place)
        showList()
    }

    /** The list of another place: why not, or "". Nothing is fetched. */
    private fun use(place: Int): String {
        val r = Native.listUse(dir(place))
        note("APP place result=$r")
        if (r != 0) return if (r == 1) "none" else "io"
        Lists.next = -1
        opened(place)
        showList()
        return ""
    }

    /** Judges a file and uses it when it is good; the file is removed. True when it took its place. */
    private fun take(file: File): Boolean {
        val counts = LongArray(2)
        val place = Lists.next.takeIf { it >= 0 } ?: Lists.place
        Lists.next = -1
        askedPlace = place
        val verdict = Native.listOffer(dir(place), file.path, -2, null, counts)
        file.delete()
        note("APP offer verdict=$verdict")
        when (verdict) {
            0 -> acceptList(place)
            -1 -> news(Native.UNREADABLE)
            else -> news(verdict, counts)
        }
        return verdict == 0
    }

    /** The same for one that came over a network, without a word on the screen unless it must be asked. Why not, or "". */
    private fun arrived(file: File, announced: Long, sure: Boolean, place: Int, answer: File?): String {
        val counts = LongArray(2)
        askedPlace = place
        val verdict = Native.listOffer(dir(place), file.path, announced, answer?.path, counts)
        file.delete()
        note("APP arrived verdict=$verdict")
        when (verdict) {
            0 -> acceptList(place)
            1 -> if (sure) acceptList(place) else news(verdict, counts)
            else -> return Lists.WHY.getOrElse(verdict) { "io" }
        }
        return ""
    }

    private fun choose() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try { startActivityForResult(i, CHOSEN) } catch (_: ActivityNotFoundException) { news(Native.UNREADABLE) }
    }

    /** For the backup, with the system's own picker. The text waits in a file: the app may be stopped while the picker is open. */
    private val waiting get() = File(cacheDir, "backup.json")
    private fun saveFile(name: String, text: String) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, name)
        @Suppress("DEPRECATION")
        try { waiting.writeText(text); startActivityForResult(i, SAVED) } catch (_: ActivityNotFoundException) { box?.file("failed") } catch (_: IOException) { box?.file("failed") }
    }
    private fun readFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        @Suppress("DEPRECATION")
        try { startActivityForResult(i, READ) } catch (_: ActivityNotFoundException) { box?.file("big") }
    }
    private fun saved(to: Uri): String = try {
        contentResolver.openOutputStream(to, "wt")!!.use { out -> waiting.inputStream().use { it.copyTo(out) } }; "saved"
    } catch (_: Exception) { "failed" } finally { waiting.delete() }
    private fun read(from: Uri): String = try {
        val all = java.io.ByteArrayOutputStream()
        contentResolver.openInputStream(from)!!.use { input -> val b = ByteArray(1 shl 16); while (all.size() <= MOST_BACKUP) { val n = input.read(b); if (n < 0) break; all.write(b, 0, n) } }
        if (all.size() > MOST_BACKUP) "big" else "text\n" + all.toString("UTF-8")
    } catch (_: Exception) { "big" }

    @Deprecated("The plain Activity has no other way")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request == SCANNED) {
            if (result == RESULT_OK) data?.getStringExtra("code")?.let { box?.code(it) } else if (result == RESULT_FIRST_USER) box?.noCamera()
            return
        }
        val from = data?.data
        if (request == SAVED || request == READ) { if (result == RESULT_OK && from != null) worker.execute { box?.file(if (request == SAVED) saved(from) else read(from)) }; return }
        if (request != CHOSEN || result != RESULT_OK || from == null) return
        news(Native.TAKING)
        worker.execute {
            val copy = File(cacheDir, "chosen.m3u")
            val whole = try {
                contentResolver.openInputStream(from)?.use { input -> copy.outputStream().use { copyUpTo(input, it) } } != null
            } catch (_: IOException) { false } catch (_: SecurityException) { false }
            if (whole) take(copy) else { copy.delete(); news(Native.UNREADABLE) }
        }
    }

    /** One byte more than the store takes is enough for it to say that the file is too big. */
    private fun copyUpTo(input: InputStream, out: OutputStream) {
        val b = ByteArray(1 shl 16)
        var left = MAX_BYTES + 1
        while (left > 0) {
            val n = input.read(b, 0, minOf(left, b.size.toLong()).toInt())
            if (n < 0) return
            out.write(b, 0, n)
            left -= n
        }
    }

    /** The view takes events only while it is attached. */
    private fun post(code: Int, data: ByteArray) {
        if (!view.postEvent(code, data) && !isDestroyed) view.postDelayed({ post(code, data) }, 20)
    }

    override fun onDestroy() {
        if (screen === this) screen = null
        silence()
        super.onDestroy()
    }
    /** The player ends with its screen, and so do the buttons for it. */
    private fun silence() {
        player?.release(); player = null
        if (RemoteService.here) RemoteService.show(applicationContext, "none", true)
    }

    /** One loader per process; what arrives goes to the screen that is open. */
    private val loader get() = posters ?: PosterLoader(applicationContext) { screen?.view?.postEvent(Native.POSTER, it) }.also { posters = it }

    companion object {
        @Volatile private var screen: MainActivity? = null
        private var posters: PosterLoader? = null
        private val worker = Executors.newSingleThreadExecutor()
        private const val CHOSEN = 1
        private const val SCANNED = 2
        private const val SAVED = 3
        private const val READ = 4
        private const val MOST_BACKUP = 4 shl 20
        @SuppressLint("StaticFieldLeak") // Holds the application, not a screen.
        private var box: BoxLink? = null
        fun link(op: Int, gen: Int, data: ByteArray) { box?.order(op, gen, data) }
        /** Opens the list of another place, on the worker, and waits for it. */
        fun use(place: Int): String {
            val s = screen ?: return "io"
            return try { worker.submit<String> { s.use(place) }.get() } catch (_: java.util.concurrent.ExecutionException) { "io" }
        }
        /** Takes a list that arrived, on the worker, and waits for it. [answer]: what its account said about its series. */
        fun arrived(file: File, announced: Long, sure: Boolean, place: Int, answer: File? = null): String {
            val s = screen ?: return "io"
            return try { worker.submit<String> { s.arrived(file, announced, sure, place, answer) }.get() } catch (_: java.util.concurrent.ExecutionException) { "io" }
        }
        fun enterName(title: String, now: String, done: (String) -> Unit) { screen?.let { s -> s.runOnUiThread { Lists.name(s, title, now, done) } } }
        fun enterAddress(title: String, help: String, done: (String) -> Unit) { screen?.let { s -> s.runOnUiThread { Lists.dialog(s, title, help, done) } } }
        /** Asks for a server, a user name and a password and gives them by line. */
        fun enterAccount(done: (String) -> Unit) { screen?.let { s -> s.runOnUiThread { Lists.account(s, done) } } }
        /** Hands the small programme guide to the screen. */
        fun guide(small: ByteArray) { screen?.post(Native.GUIDE_READY, small) }
        fun press(what: String) { box?.press(what) }
        fun saveFile(name: String, text: String) { screen?.saveFile(name, text) }
        fun readFile() { screen?.readFile() }
        fun own(turn: Int, json: ByteArray) { screen?.player?.order(turn, json) }
        /** The app was swiped away: without a screen nothing answers any more. */
        fun gone() { box?.drop(); screen?.silence() }
        fun uncast() { box?.uncast() }
        /** The TV stopped while nobody looks: the connection is not needed any more. */
        fun quiet() { screen?.let { if (!it.asleep && !it.shown) { it.asleep = true; box?.awake(false) } } }
        private const val MAX_BYTES = 100L * 1024 * 1024
        init { System.loadLibrary("app") }

        fun ask(what: Int) {
            val s = screen ?: return
            when (what) {
                Native.ASK_CHOOSE -> s.runOnUiThread { s.choose() }
                Native.ASK_SCAN -> s.runOnUiThread { @Suppress("DEPRECATION") s.startActivityForResult(Intent(s, ScanActivity::class.java), SCANNED) }
                Native.ASK_ACCEPT -> worker.execute { s.acceptList(s.askedPlace) }
                Native.ASK_PRIVACY, Native.ASK_LICENCES -> s.runOnUiThread {
                    val page = "https://github.com/suphero/bullet-iptv/blob/main/" + if (what == Native.ASK_PRIVACY) "PRIVACY.md" else "THIRD-PARTY-NOTICES.md"
                    try { s.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(page))) } catch (_: android.content.ActivityNotFoundException) {}
                }
                Native.ASK_DISCARD -> worker.execute { Native.listDiscard(s.dir(s.askedPlace)) }
            }
        }

        /** Numbers only: never a name or an address. */
        fun note(line: String) { Log.i("IPTV", line) }
    }
}
