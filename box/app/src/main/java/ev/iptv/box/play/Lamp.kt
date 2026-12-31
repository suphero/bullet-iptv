package ev.iptv.box.play

/**
 * Notices that the TV was turned off. Many TVs leave the HDMI link up then, but no longer answer for its copy protection (HDCP).
 * [read] gives the level of that as MediaDrm counts it: 1 is none, 2 and up are its versions, anything else tells nothing.
 * Only a link that was protected and is not any more says something: many TVs never protect it.
 */
class Lamp(private val read: ((Int) -> Unit) -> Unit, private val later: (Long, () -> Unit) -> (() -> Unit), private val dark: () -> Unit) {
    private var on = false
    private var lit = false
    private var low = 0
    private var round = 0
    private var wait: (() -> Unit)? = null

    /** Looks only while something plays. What begins in the dark was begun from a phone and goes on. */
    fun watch(on: Boolean) {
        if (on == this.on) return
        this.on = on; lit = false; low = 0; round++
        wait?.invoke(); wait = null
        if (on) look()
    }

    private fun look() {
        val mine = round
        read { level -> if (mine == round) { wait = later(EVERY_MS, ::look); saw(level) } }
    }

    private fun saw(level: Int) {
        if (level in 2..99) lit = true
        if (level != 1) { low = 0; return }
        if (lit && ++low == TIMES) { lit = false; low = 0; dark() }
    }

    /** The link is also unprotected for a moment when the picture mode changes: five times in a row, so after 8 to 10 seconds. */
    private companion object { const val EVERY_MS = 2000L; const val TIMES = 5 }
}
