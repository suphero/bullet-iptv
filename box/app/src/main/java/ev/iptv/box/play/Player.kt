package ev.iptv.box.play

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player.Listener
import androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
import androidx.media3.common.Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView

/** Plays one stream at a time and takes a broken one up again. Main thread only. Lives longer than the screen. */
@OptIn(UnstableApi::class)
class Player(private val context: Context) : Machine {
    /** Called when the phase, the item or the tracks change; not for the running time. */
    var onChange: (Status) -> Unit = {}
    /** The languages picked last, and a call when a person picks others. */
    var last: Last? = null
    var onPick: (Last) -> Unit = {}

    /** Nobody looks, as behind a locked phone: without a surface there never is a first picture, so what is ready plays. */
    var unseen = false

    private val main = Handler(Looper.getMainLooper())
    private val connection = OneConnection()
    private val sound = Sound(context)
    private val exo: ExoPlayer
    private var frame: AspectRatioFrameLayout? = null
    private var subtitles: SubtitleView? = null
    private var ratio = 0f

    @Volatile private var item: Item? = null
    private var phase = Phase.IDLE
    private var why: Why? = null
    private var seen = false // this item had a picture
    private var radio = false // it has none, only sound
    @Volatile private var shown = false // this connection had a picture
    private var chosen = false // languages were set since it was opened
    @Volatile private var tries = Tries(::now)
    private var parked = false // paused for long: nothing is open
    @Volatile private var known = 0L // the length, also while nothing is open
    private var resting = false // between two tries: nothing is open
    private var keep = 0L // where to go on after a break
    private var began = 0L
    private var asked = 0L
    @Volatile private var heard = 0L // when data last came
    private val index = Index(::now)
    private val stall = Stall()
    private var choices = listOf<Pair<Tracks.Group, Int>>()

    /**
     * A film that shows a picture goes on from its buffer while its next try waits. Everything else ends in [failed] and is opened anew:
     * a channel, or a film without a length, would be asked for again without any wait once its buffer is empty.
     */
    private val patience = Patience { e -> if (shown && known > 0 && item?.live == false) tries.next(true, reason(e, true)).also { Log.i("BOX", "load broke wait=$it") } else null }

    private val http: OkHttpDataSource.Factory

    init {
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF) // its log would hold addresses
        http = OkHttpDataSource.Factory(connection).setTransferListener(object : TransferListener {
            override fun onTransferInitializing(s: DataSource, d: DataSpec, net: Boolean) {}
            override fun onTransferStart(s: DataSource, d: DataSpec, net: Boolean) { heard = now(); index.from(d.position) }
            override fun onBytesTransferred(s: DataSource, d: DataSpec, net: Boolean, n: Int) { heard = now(); index.came(n) }
            override fun onTransferEnd(s: DataSource, d: DataSpec, net: Boolean) {}
        })
        exo = ExoPlayer.Builder(context, sound).setMediaSourceFactory(DefaultMediaSourceFactory(http, AviMp2.Factory(index::begin)).setLoadErrorHandlingPolicy(patience))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            // The usual 144 MB would not fit into the 160 MB that the box gives an app.
            .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(48 shl 20).setPrioritizeTimeOverSizeThresholds(false).build()).build()
        exo.addListener(object : Listener {
            override fun onRenderedFirstFrame() {
                if (item == null || shown) return
                Log.i("BOX", "play first_ms=${now() - began} again=$seen")
                seen = true; shown = true
                look()
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) { ratio = size.width * size.pixelWidthHeightRatio / size.height; frame?.setAspectRatio(ratio) }
            }
            override fun onCues(cues: CueGroup) { subtitles?.setCues(cues.cues) }
            override fun onTracksChanged(tracks: Tracks) { if (item != null && !tracks.isEmpty) found(tracks) }
            /** A call or an assistant took the sound: the person starts it again, not the system. */
            override fun onPlaybackSuppressionReasonChanged(reason: Int) { if (reason == PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) pause() }
            override fun onPlaybackStateChanged(state: Int) = look()
            /** Another app took the sound for good, or the TV was unplugged: a channel must not keep its connection then either. */
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) { if (!ready && reason != PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) pause(); look() }
            override fun onPlayerError(e: PlaybackException) = failed(e)
        })
    }

    /** The screen came: draws there from now on. */
    fun show(frame: AspectRatioFrameLayout, surface: SurfaceView, subtitles: SubtitleView) {
        this.frame = frame; this.subtitles = subtitles
        if (ratio > 0) frame.setAspectRatio(ratio)
        exo.setVideoSurfaceView(surface)
    }

    /** The screen is gone. */
    fun hide(surface: SurfaceView) { exo.clearVideoSurfaceView(surface); frame = null; subtitles = null }

    override fun play(item: Item, from: Long, wait: Long) {
        close()
        this.item = item
        seen = false; radio = false; audioAt = null; subAt = null; tries = Tries(::now); why = null; choices = emptyList(); ratio = 0f
        keep = if (item.live) 0 else from
        asked = now() + wait
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        exo.playWhenReady = true
        if (item.live && !exo.playWhenReady) return // the sound was refused, and [pause] parked it
        if (wait > 0) { resting = true; main.postDelayed(::open, wait) } else open()
        enter(Phase.OPENING)
    }

    override fun pause() {
        val i = item ?: return
        exo.pause()
        // Going on starts at what is on air anyway, so the connection is of no use meanwhile.
        if (i.live && phase != Phase.FAILED) { cut(); resting = false; parked = true; enter(Phase.PAUSED) }
    }

    /** Also the "try again" after a failure or the end. */
    override fun resume() {
        val i = item ?: return
        if (phase == Phase.FAILED) return play(i, keep)
        if (phase == Phase.ENDED) exo.seekTo(0)
        if (parked || (i.live && phase == Phase.PAUSED)) {
            exo.playWhenReady = true
            if (i.live && !exo.playWhenReady) return
            tries = Tries(::now); asked = now()
            cut(); open()
            return enter(Phase.OPENING)
        }
        exo.play()
    }

    override fun seek(ms: Long) {
        if (item?.live != false) return
        val to = ms.coerceIn(0, exo.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE)
        keep = to
        if (!resting && !parked && phase != Phase.FAILED) exo.seekTo(to)
    }

    override fun audio(id: Int) { pick(C.TRACK_TYPE_AUDIO, id); picked() }
    override fun subtitle(id: Int) { pick(C.TRACK_TYPE_TEXT, id); picked() }

    /** [done] is called once the connection is closed, so that a phone may open its own. */
    override fun park() {
        if (item == null || resting || parked || phase == Phase.FAILED) return
        parked = true
        cut()
    }

    override fun stop(done: () -> Unit) { close(); item = null; choices = emptyList(); why = null; done() }

    /** The player's own volume, for boxes whose volume is fixed. */
    fun gain(v: Float) { exo.volume = v }

    /** Keeps the processor and the Wi-Fi awake while it plays: a phone's screen may be off. */
    fun steady() = exo.setWakeMode(C.WAKE_MODE_NETWORK)

    fun release() { close(); exo.release() }

    override fun status() = Status(item, phase, why, position(), length(), tracks(C.TRACK_TYPE_AUDIO), tracks(C.TRACK_TYPE_TEXT), radio)

    /** How much of the index is here, in percent, while a film cannot begin without it. */
    fun prepared(): Int? = if (shown) null else index.percent()

    /** Numbers for measuring: pictures shown and lost, and the loudness since the last call. */
    fun numbers(): Triple<Int, Int, Double?> {
        val v = exo.videoDecoderCounters?.apply { ensureUpdated() }
        return Triple(v?.renderedOutputBufferCount ?: 0, v?.droppedBufferCount ?: 0, sound.meter.take())
    }

    private fun open() {
        shown = false; resting = false; parked = false; chosen = false; began = now(); stall.reset()
        // Asked for from the start: changing it later interrupts the sound.
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setPreferredAudioLanguages(*listOfNotNull(last?.audio?.ifEmpty { null }, "tr").distinct().toTypedArray()).build()
        // An address of a kind that this player does not know throws here.
        try {
            val a = Address.of(item!!.url); val at = Uri.parse(a.url); val m = MediaItem.fromUri(at); val hls = Util.inferContentType(at) == C.CONTENT_TYPE_HLS
            connection.several = hls
            // The factory adds its User-Agent to the headers and does not look for one there.
            http.setUserAgent(a.headers["User-Agent"] ?: AGENT).setDefaultRequestProperties(a.headers - "User-Agent")
            // The start of a live HLS list is its oldest piece, not what is on air.
            if (hls && item!!.live) exo.setMediaItem(m) else exo.setMediaItem(m, keep)
        } catch (e: RuntimeException) { main.post { broke(Why.UNSUPPORTED) }; return }
        exo.prepare()
        main.postDelayed(watch, STEP)
    }

    /** Ends the connection before anything else is opened. */
    private fun cut() {
        main.removeCallbacksAndMessages(null)
        exo.stop()
        exo.clearMediaItems()
        connection.cut()
        index.clear()
        subtitles?.setCues(emptyList())
    }

    private fun close() { phase = Phase.IDLE; resting = false; parked = false; known = 0; cut() }

    private val watch = object : Runnable { override fun run() { main.postDelayed(this, STEP); look() } }

    private fun look() {
        val i = item ?: return
        if (resting || parked || phase == Phase.FAILED || phase == Phase.IDLE || exo.playbackState == ExoPlayer.STATE_IDLE) return
        val kinds = exo.currentTracks.groups
        val sound = Retry.soundAlone(exo.playbackState == ExoPlayer.STATE_READY, kinds.any { it.type == C.TRACK_TYPE_AUDIO }, kinds.any { it.type == C.TRACK_TYPE_VIDEO })
        if (!shown && (sound || (unseen && exo.playbackState == ExoPlayer.STATE_READY))) {
            Log.i("BOX", "play first_ms=${now() - began} sound only")
            seen = true; shown = true; radio = sound
        }
        if (!shown && Retry.tooLong(now() - began, now() - maxOf(began, heard))) return broke(if (exo.totalBufferedDuration > 0) Why.UNSUPPORTED else Why.UNAVAILABLE)
        if (exo.playbackState == ExoPlayer.STATE_ENDED) {
            if (Retry.cutShort(exo.currentPosition, length(), i.live) && (i.live || !tries.over(exo.currentPosition))) return broke(Why.UNAVAILABLE)
            return enter(Phase.ENDED)
        }
        if (!shown || !i.live || !exo.playWhenReady) stall.reset()
        else if (stall.stands(now(), place(), heard)) { Log.i("BOX", "stands still quiet=${now() - heard} buffer=${exo.totalBufferedDuration}"); return broke(Why.UNAVAILABLE) }
        if (shown) keep = if (i.live) 0 else exo.currentPosition
        tries.plays(exo.isPlaying, heard)
        enter(when {
            !shown && !seen -> Phase.OPENING
            !exo.playWhenReady -> Phase.PAUSED
            !shown || exo.playbackState == ExoPlayer.STATE_BUFFERING -> Phase.WAITING
            else -> Phase.PLAYING
        })
    }

    private fun failed(e: PlaybackException) {
        if (item != null) broke(reason(e.cause, e.errorCode in 2000..2999)) // 2xxx is loading
    }

    private fun reason(e: Throwable?, transfer: Boolean): Why {
        val status = generateSequence(e) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode ?: 0
        val online = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        return Why.of(status, online, transfer, seen)
    }

    private fun broke(reason: Why) {
        val wait = tries.next(seen, reason, now() - asked)
        Log.i("BOX", "broke why=$reason attempt=${tries.attempt} wait=$wait")
        cut()
        why = reason
        if (wait == null) { why = tries.reason(reason); return enter(Phase.FAILED) }
        resting = true
        phase = Phase.WAITING
        main.postDelayed(::open, wait)
        onChange(status())
    }

    private fun enter(next: Phase) {
        if (next == phase) return
        phase = next
        if (next == Phase.PLAYING) why = null
        onChange(status())
    }

    private fun found(tracks: Tracks) {
        choices = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_TEXT }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
        if (!chosen) {
            chosen = true
            val a = tracks(C.TRACK_TYPE_AUDIO); val s = tracks(C.TRACK_TYPE_TEXT)
            val same = Tongue.again(a, s, last)
            same?.audio?.let { if (!a[it].on) pick(C.TRACK_TYPE_AUDIO, a[it].id) }
            (same ?: Tongue.choose(a.map { it.lang }, s.map { it.lang }, last)).sub?.let { pick(C.TRACK_TYPE_TEXT, s[it].id) }
        }
        onChange(status())
    }

    private fun tracks(type: Int) = choices.mapIndexedNotNull { id, (g, i) ->
        val f = g.getTrackFormat(i)
        if (g.type == type) Track(id, f.language ?: "", f.label ?: "", g.isTrackSelected(i)) else null
    }

    private fun pick(type: Int, id: Int) {
        val c = choices.getOrNull(id)?.takeIf { it.first.type == type }
        if (c == null && !(id < 0 && type == C.TRACK_TYPE_TEXT)) return
        val p = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, c == null)
        if (c != null) p.setOverrideForType(TrackSelectionOverride(c.first.mediaTrackGroup, c.second))
        exo.trackSelectionParameters = p.build()
        val at = tracks(type).indexOfFirst { it.id == id }.takeIf { it >= 0 }
        if (type == C.TRACK_TYPE_AUDIO) audioAt = at else subAt = at
    }

    private var audioAt: Int? = null // the places of what was picked, among its kind
    private var subAt: Int? = null

    /** A person chose: remembers it for this film, should it be opened anew, and for the next one. */
    private fun picked() {
        val a = tracks(C.TRACK_TYPE_AUDIO); val s = tracks(C.TRACK_TYPE_TEXT)
        val at = audioAt ?: a.indexOfFirst { it.on }
        val l = Last(a.getOrNull(at)?.lang, subAt?.let { s.getOrNull(it) }?.lang, Spot(at, subAt, Tongue.layout(a, s)))
        last = l; onPick(l)
    }

    private fun position() = when {
        item == null || item!!.live -> 0
        shown && !resting && !parked && phase != Phase.FAILED -> exo.currentPosition
        else -> keep
    }
    /** The place in the stream itself: a live HLS list moves along, and the place in it stays the same. */
    private fun place(): Long {
        val t = exo.currentTimeline
        return exo.currentPosition - if (t.isEmpty) 0 else t.getPeriod(exo.currentPeriodIndex, Timeline.Period()).positionInWindowMs
    }
    private fun length(): Long {
        if (item?.live != false) return 0
        if (exo.duration != C.TIME_UNSET) known = exo.duration
        return known
    }
    private fun now() = SystemClock.elapsedRealtime()

    private companion object {
        const val STEP = 500L
        val AGENT: String? = System.getProperty("http.agent")
    }
}
