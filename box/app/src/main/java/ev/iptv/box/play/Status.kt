package ev.iptv.box.play

/** Something to play. [key] is kind + id + name and survives a new list; [url] is secret and is never written anywhere. */
class Item(val key: String, val title: String, val sub: String, val url: String, val live: Boolean)

enum class Phase { IDLE, OPENING, PLAYING, PAUSED, WAITING, ENDED, FAILED }

enum class Why {
    NO_NETWORK, REFUSED, UNAVAILABLE, NOT_FOUND, UNSUPPORTED;

    companion object {
        /** [status] is the HTTP answer or 0; [transfer] says that loading failed, not decoding. */
        fun of(status: Int, online: Boolean, transfer: Boolean, seen: Boolean = false) = when {
            status == 401 || status == 403 -> REFUSED
            status == 404 || status == 410 -> NOT_FOUND
            status >= 400 -> UNAVAILABLE
            !transfer -> if (seen) UNAVAILABLE else UNSUPPORTED // damaged data in a stream that played is a break
            !online -> NO_NETWORK
            else -> UNAVAILABLE
        }
    }
}

data class Track(val id: Int, val lang: String, val name: String, val on: Boolean)

/** What the phones and the TV show. Times are in milliseconds; [dur] is 0 when unknown or live. */
data class Status(
    val item: Item? = null, val phase: Phase = Phase.IDLE, val why: Why? = null, val pos: Long = 0, val dur: Long = 0,
    val audio: List<Track> = emptyList(), val subs: List<Track> = emptyList(),
    /** There is no picture, as with a radio station. */
    val sound: Boolean = false,
)
