package ev.iptv.box.play

/** What the remote control needs from the player. */
interface Machine {
    /** Closes what is open at once and opens [item] after [wait]. */
    fun play(item: Item, from: Long, wait: Long = 0)
    fun pause()
    fun resume()
    fun seek(ms: Long)
    fun audio(id: Int)
    fun subtitle(id: Int)
    /** Says nothing by itself: the caller tells the others. */
    fun stop(done: () -> Unit)
    /** Frees the connection of something paused; `resume` opens it again at the same place. */
    fun park()
    fun status(): Status
}

/** 0 to 100. */
interface Loudness { var level: Int }
