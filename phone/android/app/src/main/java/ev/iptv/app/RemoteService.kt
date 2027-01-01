package ev.iptv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Looper
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager

/**
 * What plays, on the lock screen and in the notifications. On the TV: the volume keys move its loudness. On this device itself ([here]): the
 * service is also what lets the player go on when the screen is locked or another app is in front.
 */
class RemoteService : Service() {
    private lateinit var session: MediaSession
    /** While the processor sleeps no ping goes out, and the box hangs up. */
    private val hold by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iptv:remote").apply { setReferenceCounted(false) } }
    private val volume = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 20, 8) {
        override fun onAdjustVolume(by: Int) { if (by != 0) onSetVolumeTo((currentVolume + by).coerceIn(0, 20)) }
        override fun onSetVolumeTo(v: Int) { currentVolume = v; MainActivity.press("level ${v * 5}") }
    }

    override fun onCreate() {
        super.onCreate()
        Said.open { f -> try { assets.open(f).bufferedReader().readText() } catch (_: java.io.IOException) { null } }
        getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(CHANNEL, Said.say("the_tv_is_playing"), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CHANNEL_HERE, Said.say("this_device_is_playing"), NotificationManager.IMPORTANCE_LOW)))
        session = MediaSession(this, "tv").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = MainActivity.press("play")
                override fun onPause() = MainActivity.press("pause")
                override fun onSkipToNext() = MainActivity.press("next")
                override fun onSkipToPrevious() = MainActivity.press("prev")
                override fun onFastForward() = MainActivity.press("on")
                override fun onRewind() = MainActivity.press("back")
                override fun onStop() = MainActivity.press("stop")
                override fun onCustomAction(what: String, more: Bundle?) = MainActivity.press(what)
                override fun onSeekTo(pos: Long) = MainActivity.press("seek $pos")
            })
        }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        i?.getStringExtra("press")?.let { MainActivity.press(it) }
        val f = now.split('\n')
        if (f.size < 7) {
            // Started a moment before nothing played any more: the system still wants to see the notification once.
            if (!front) startForeground(1, Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.mark).build())
            stop()
            return START_NOT_STICKY
        }
        front = true
        val own = here
        if (own != local) {
            local = own
            if (own) session.setPlaybackToLocal(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            else session.setPlaybackToRemote(volume)
        }
        val stop = Said.say(if (own) "stop" else "stop_on_the_tv")
        val playing = f[0] == "playing"
        hold.acquire(if (playing) 4 * 3600_000L else 600_000L)
        val live = f[1] == "1"
        volume.currentVolume = ((f[4].toIntOrNull() ?: 0) + 2) / 5
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, f[5]).putString(MediaMetadata.METADATA_KEY_ARTIST, f[6])
            .putLong(MediaMetadata.METADATA_KEY_DURATION, if (live) -1 else f[3].toLongOrNull() ?: -1).build())
        val can = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            if (live) PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            else PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        // From Android 13 the system draws the buttons from this state, not from the notification's own.
        val state = PlaybackState.Builder().setActions(can)
        if (!live) state.addCustomAction("back", Said.say("back_10_seconds"), android.R.drawable.ic_media_rew)
            .addCustomAction("on", Said.say("forward_10_seconds"), android.R.drawable.ic_media_ff)
        state.addCustomAction("stop", stop, R.drawable.stop)
        session.setPlaybackState(state
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, f[2].toLongOrNull() ?: 0, if (playing) 1f else 0f).build())
        session.isActive = true
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, if (own) CHANNEL_HERE else CHANNEL).setSmallIcon(R.drawable.mark).setContentTitle(f[5]).setContentText(f[6])
            .setContentIntent(open).setOngoing(playing).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(button(if (live) "prev" else "back", if (live) android.R.drawable.ic_media_previous else android.R.drawable.ic_media_rew, if (live) Said.say("previous_channel") else Said.say("back_10_seconds")))
            .addAction(button("toggle", if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) Said.say("pause") else Said.say("resume")))
            .addAction(button(if (live) "next" else "on", if (live) android.R.drawable.ic_media_next else android.R.drawable.ic_media_ff, if (live) Said.say("next_channel") else Said.say("forward_10_seconds")))
            .addAction(button("stop", R.drawable.stop, stop))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2)).build())
        return START_NOT_STICKY
    }

    private fun button(press: String, icon: Int, say: String) = Notification.Action.Builder(Icon.createWithResource(this, icon), say,
        PendingIntent.getService(this, press.hashCode(), Intent(this, RemoteService::class.java).putExtra("press", press), PendingIntent.FLAG_IMMUTABLE)).build()

    private var front = false
    private var local: Boolean? = null
    private fun stop() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    /** Swiped away among the recent apps: the screen that would hear the buttons is gone. */
    override fun onTaskRemoved(i: Intent?) { now = "none"; on = false; MainActivity.gone(); stop() }
    override fun onDestroy() { hold.release(); session.release(); super.onDestroy() }
    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "tv"
        private const val CHANNEL_HERE = "here"
        private var now = "none"
        var on = false; private set
        private var own = false
        /** It shows what this device plays itself. */
        val here get() = on && own

        /** Titles stay in this process: nothing of them goes into an intent. [own]: this device plays it, not a TV. */
        fun show(c: Context, text: String, own: Boolean) {
            val old = now
            now = text
            this.own = own
            // The loudness follows a finger: four times a second is enough for the notification.
            if (on && !later && loudness(old) != loudness(text) && old.still() == text.still()) {
                later = true
                Handler(Looper.getMainLooper()).postDelayed({ later = false; tell(c, now) }, 250)
            } else if (!later || text == "none" || old.still() != text.still()) tell(c, text)
        }
        private var later = false
        private fun loudness(t: String) = t.split('\n').getOrNull(4)
        /** Without the loudness and the place, which goes on by itself. */
        private fun String.still() = split('\n').filterIndexed { i, _ -> i != 4 && i != 2 }

        private fun tell(c: Context, text: String) {
            val i = Intent(c, RemoteService::class.java)
            if (text == "none" && !on) return
            try { if (text == "none") { on = false; c.startService(i); MainActivity.quiet() } else if (on) c.startService(i) else { c.startForegroundService(i); on = true } }
            catch (_: IllegalStateException) { on = false } // Opened from the background: shown when the app is looked at again.
        }
    }
}
