package ev.iptv.box

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import ev.iptv.box.play.Item
import ev.iptv.box.play.Status
import ev.iptv.box.ui.IdleView
import ev.iptv.box.ui.Menu
import ev.iptv.box.ui.PlayerView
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
        idle = IdleView(this, { BoxService.now?.trouble == true }) { BoxService.now?.invite() }
        player = PlayerView(this)
        setContentView(FrameLayout(this).apply { addView(player); addView(idle) })
        player.visibility = View.INVISIBLE
    }

    override fun onStart() { super.onStart(); shown = this; BoxService.now?.attach(this) }
    override fun onStop() { if (shown === this) { shown = null; BoxService.now?.detach(player) }; super.onStop() }

    fun view() = player

    /** A line on the waiting screen for a few seconds. */
    fun tell(text: String) = idle.tell(text)

    fun show(s: Status, next: Item?, countdown: Int?) {
        val on = s.item != null
        player.bar.set(s, next, countdown)
        fill?.let { if (!on || s.item?.key != of) close() else player.panel.menu = Menu(it(s), player.panel.menu) }
        if (on == (idle.visibility == View.GONE)) return
        if (!on) idle.wake()
        idle.visibility = if (on) View.GONE else View.VISIBLE
        player.visibility = if (on) View.VISIBLE else View.INVISIBLE
    }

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

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (idle.visibility != View.GONE) return super.onKeyDown(code, e)
        val k = KEYS[code] ?: return super.onKeyDown(code, e)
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
