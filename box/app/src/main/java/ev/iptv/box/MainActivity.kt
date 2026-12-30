package ev.iptv.box

import android.app.Activity
import android.os.Bundle
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import ev.iptv.box.play.Item
import ev.iptv.box.play.Phase
import ev.iptv.box.play.Status
import ev.iptv.box.list.Ask
import ev.iptv.box.list.Card
import ev.iptv.box.list.Text
import ev.iptv.box.ui.Film
import ev.iptv.box.ui.IdleView
import ev.iptv.box.ui.Menu
import ev.iptv.box.ui.PlayerView
import ev.iptv.box.ui.Stage
import ev.iptv.box.ui.Words

class MainActivity : Activity() {
    private lateinit var idle: IdleView
    private lateinit var player: PlayerView

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        words(this)
        setTurnScreenOn(true)
        setShowWhenLocked(true)
        // Asleep, the box leaves the network and nothing but its plug wakes it.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        BoxService.start(this)
        idle = IdleView(this, { BoxService.now?.trouble == true }, { BoxService.now?.fresh() != false }) { BoxService.now?.invite() }
        player = PlayerView(this)
        root = FrameLayout(this).apply { addView(player); addView(idle); addView(digits) }
        setContentView(root)
        player.visibility = View.INVISIBLE
    }

    override fun onStart() { super.onStart(); shown = this; BoxService.now?.attach(this) }
    override fun onStop() { if (shown === this) { shown = null; BoxService.now?.detach(player) }; super.onStop() }

    fun view() = player

    private lateinit var root: FrameLayout
    /** The TV's own pages; there once the service runs. */
    private var browser: Browser? = null
    /** Nobody pressed a key for a while, or the code to pair is wanted: the waiting screen, whose picture does not burn in. */
    private var resting = false
    private val tire = Runnable { rest() }
    private fun rest(pair: Boolean = false) { resting = true; idle.pairing = pair; lay() }
    private fun awake() { resting = false; idle.removeCallbacks(tire); idle.postDelayed(tire, 5 * 60_000); lay() }
    private var playing = false
    private fun lay() {
        val pages = !playing && !resting && browser != null
        player.visibility = if (playing) View.VISIBLE else View.INVISIBLE
        browser?.visibility = if (pages) View.VISIBLE else View.GONE
        idle.visibility = if (playing || pages) View.GONE else View.VISIBLE
    }
    /** The language or something about the list changed. */
    fun settled() { player.invalidate(); idle.invalidate(); browser?.settled() }

    fun serve(s: BoxService) {
        if (browser == null) {
            browser = Browser(this, s, { rest(pair = true) }) { finish() }.also { root.addView(it, 1) }
            // A new box shows its code first: a phone is the easiest way to give it a list.
            if (s.fresh()) rest() else awake()
        }
        player.bar.onAsk = ::air
        s.book.onChange = { new -> browser?.refresh(new); if (new) films(s); air() }; s.book.onTiles = { browser?.tiles() }
        browser?.refresh(true); films(s)
    }
    /** What the waiting screen shows, from the list at hand: other films each time. */
    private fun films(s: BoxService) = s.book.ask({ k ->
        k.ask(Ask.SHOWCASE, kotlin.random.Random.nextInt()).toList().mapNotNull { r ->
            val x = Card.of(k, r) ?: return@mapNotNull null; val b = k.text(Text.BILLING, r)
            Film(s.book.address(x.logoAt, x.logoLen) ?: return@mapNotNull null, b.substringBefore('\n'), b.substringAfter('\n'))
        }
    }) { idle.films = it }

    /** A line on the waiting screen for a few seconds. */
    fun tell(text: String) { idle.tell(text); browser?.toast(text) }

    fun show(s: Status, next: Item?, countdown: Int?) {
        val on = s.item != null
        player.bar.asking = BoxService.now?.remote?.asking == true
        player.bar.set(s, next, countdown)
        if (s.item?.key != aired) { aired = s.item?.key; player.bar.air = null; told = false; air() }
        tellAir()
        fill?.let { if (!on || s.item?.key != of) close() else player.panel.menu = Menu(it(s), player.panel.menu) }
        if (on == playing) return
        playing = on
        if (on) { idle.removeCallbacks(tire); lay() } else { awake(); BoxService.now?.let(::films) }
    }

    /** The channel whose programme was asked for, and whether the bar has shown it once its picture was there. */
    private var aired: String? = null
    private var told = false
    private fun air() {
        val i = hands.status().item ?: return
        if (i.live) BoxService.now?.book?.onAir(i.key) { if (i.key == aired) { player.bar.air = it; tellAir() } }
    }
    /** While a channel opens the bar has other things to say, and it may be gone before the picture comes. */
    private fun tellAir() { if (!told && player.bar.air != null && hands.status().phase == Phase.PLAYING) { told = true; player.bar.poke() } }

    private val hands = object : Keys.Hands {
        private val r get() = BoxService.now?.remote
        override fun status() = r?.status() ?: Status()
        override fun count() = r?.watching?.size ?: 0
        override fun toggle() { r?.toggle() }
        override fun seek(ms: Long) { r?.seek(ms) }
        override fun step(by: Int) { r?.surf(by) }
        override fun stop() { r?.stop() }
        override fun poke() = player.bar.poke()
        override fun aim(ms: Long?) { player.bar.aim = ms }
        override fun tracks() = open { s -> listOf(
            Menu.Column(Said.say("sound"), s.audio.map { t -> Menu.Row(Words.track(t), t.on) { r?.choose(true, t.id) } }),
            Menu.Column(Said.say("subtitles"), if (s.subs.isEmpty()) emptyList() else listOf(Menu.Row(Said.say("off"), s.subs.none { it.on }) { r?.choose(false, -1) }) +
                s.subs.map { t -> Menu.Row(Words.track(t), t.on) { r?.choose(false, t.id) } })) }
        override fun episodes() = open { _ -> listOf(Menu.Column(Said.say("all_episodes"), r?.watching.orEmpty().mapIndexed { i, e ->
            Menu.Row(e.sub.ifEmpty { e.title }, i == r?.at) { close(); r?.jump(i) } })) }
    }
    private val keys = Keys(hands) { ms, f -> val x = Runnable(f); player.postDelayed(x, ms); { player.removeCallbacks(x) } }

    /** What the open panel shows for a state; null while it is closed. */
    private var fill: ((Status) -> List<Menu.Column>)? = null
    private var of: String? = null
    private val tired = Runnable { close() }
    private fun open(columns: (Status) -> List<Menu.Column>) {
        val m = Menu(columns(hands.status()))
        if (m.columns.all { it.rows.isEmpty() }) return player.bar.poke()
        fill = columns; of = hands.status().item?.key; player.panel.menu = m; stay()
    }
    private fun close() { fill = null; player.panel.menu = null; player.removeCallbacks(tired) }
    private fun stay() { player.removeCallbacks(tired); player.postDelayed(tired, 15_000) }

    /** The number of a channel while its digits are pressed, over all pages. */
    private val digits by lazy { TextView(this).apply {
        val u = resources.displayMetrics.heightPixels / 1080f; fun px(n: Int) = (n * u).toInt()
        setTextColor(Stage.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PX, 56 * u); setPadding(px(40), px(16), px(40), px(16)); visibility = View.GONE
        background = GradientDrawable().apply { setColor(0xE6101418.toInt()); cornerRadius = 20 * u }
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { topMargin = px(60); marginEnd = px(96) }
    } }
    private fun number(s: String?) { digits.removeCallbacks(fade); digits.text = s ?: ""; digits.visibility = if (s == null) View.GONE else View.VISIBLE }
    private val fade = Runnable { number(null) }
    private val dial = Dial(::number, ::tune) { ms, f -> val x = Runnable(f); root.postDelayed(x, ms); { root.removeCallbacks(x) } }
    private fun tune(n: Int) {
        val b = browser ?: return
        BoxService.now?.book?.ask({ k -> k.ask(Ask.NUMBERED, n).firstOrNull()?.let { it to k.text(Text.KEY, it) } }) { found ->
            if (found == null) { number(Said.say("tv.no_number", "$n")); digits.postDelayed(fade, 2000) }
            else if (found.second == hands.status().item?.key) player.bar.poke() else b.play(found.first, false)
        }
    }
    /** A digit goes to the PIN that is asked for, or is part of a channel's number. Without numbers in the list nothing happens, and a film is not left for one. */
    private fun digit(d: Int) {
        if (!playing && browser?.digit(d) == true) return
        if (!playing || hands.status().item?.live == true) BoxService.now?.book?.numbered { if (it) dial.digit(d) }
    }

    /** The key that says somebody still watches does nothing else, however long it is held. */
    private var answered = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = KEYS[e.keyCode]
        val d = when (e.keyCode) { in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> e.keyCode - KeyEvent.KEYCODE_0; in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> e.keyCode - KeyEvent.KEYCODE_NUMPAD_0; else -> -1 }
        if (e.action == KeyEvent.ACTION_DOWN) BoxService.now?.remote?.let {
            if (e.repeatCount == 0) answered = it.asking && (k != null || d >= 0)
            it.here()
        }
        if (answered) { if (e.action == KeyEvent.ACTION_UP) answered = false; return true }
        if (d >= 0 && browser != null && (playing || !resting && browser?.writing != true)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && player.panel.menu == null) digit(d)
            if (!playing) { idle.removeCallbacks(tire); idle.postDelayed(tire, 5 * 60_000) }
            return true
        }
        if (k != null && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && dial.press(k)) return true
        if (!playing) {
            val b = browser ?: return super.dispatchKeyEvent(e)
            if (resting) {
                if (k == null) return super.dispatchKeyEvent(e)
                if (e.action == KeyEvent.ACTION_UP) awake() // the key that wakes does nothing else
                return true
            }
            idle.removeCallbacks(tire); idle.postDelayed(tire, 5 * 60_000)
            return b.key(e, k) || super.dispatchKeyEvent(e)
        }
        if (k == null) return super.dispatchKeyEvent(e)
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val m = player.panel.menu ?: run { keys.press(k, e.repeatCount); return true }
        stay()
        if (k == Key.BACK) close() else if (k != Key.OK || e.repeatCount == 0) { m.press(k); player.panel.invalidate() }
        return true
    }

    companion object {
        private val KEYS = mapOf(
            KeyEvent.KEYCODE_DPAD_CENTER to Key.OK, KeyEvent.KEYCODE_ENTER to Key.OK, KeyEvent.KEYCODE_NUMPAD_ENTER to Key.OK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to Key.OK,
            KeyEvent.KEYCODE_DPAD_LEFT to Key.LEFT, KeyEvent.KEYCODE_MEDIA_REWIND to Key.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Key.RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to Key.RIGHT,
            KeyEvent.KEYCODE_DPAD_UP to Key.UP, KeyEvent.KEYCODE_CHANNEL_UP to Key.UP, KeyEvent.KEYCODE_DPAD_DOWN to Key.DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN to Key.DOWN,
            KeyEvent.KEYCODE_BACK to Key.BACK, KeyEvent.KEYCODE_MEDIA_STOP to Key.BACK)
        /** The screen while it is visible; screen thread only. */
        var shown: MainActivity? = null; private set
    }
}
