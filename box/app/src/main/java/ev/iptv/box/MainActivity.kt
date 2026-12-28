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
import ev.iptv.box.ui.PlayerView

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
        if (on == (idle.visibility == View.GONE)) return
        if (!on) idle.wake()
        idle.visibility = if (on) View.GONE else View.VISIBLE
        player.visibility = if (on) View.VISIBLE else View.INVISIBLE
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        val r = BoxService.now?.remote ?: return super.onKeyDown(code, e)
        if (idle.visibility != View.GONE) return super.onKeyDown(code, e)
        when (code) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (e.repeatCount == 0) r.toggle()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> r.skip(-10_000)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> r.skip(10_000)
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP -> r.stop()
            else -> return super.onKeyDown(code, e)
        }
        return true
    }

    companion object {
        /** The screen while it is visible; screen thread only. */
        var shown: MainActivity? = null; private set
    }
}
