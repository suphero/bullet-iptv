package ev.iptv.box

import ev.iptv.box.data.Lock

/** Who may do what the PIN guards. [ask] shows the keys for one: a title, a note, for how many seconds none is taken, and what is wrong with the one entered, null when it is good. */
class Gate(private val lock: Lock, private val ask: (title: String, note: String, waits: () -> Int, take: (String) -> String?) -> Unit) {
    val on get() = lock.on
    /** The PIN was entered on the settings page that is open. */
    var passed = false; private set
    fun close() { passed = false }

    /** With a PIN, [act] waits for it; without one it is done at once. */
    fun through(act: () -> Unit) {
        if (!lock.on || passed) return act()
        ask(Said.say("tv.pin_enter"), "", lock::waits) { if (!lock.open(it)) Said.say("tv.pin_wrong") else { passed = true; act(); null } }
    }
    /** Entered twice: a slip would lock out the one who chose it. */
    fun choose(note: String = "", done: () -> Unit) {
        if (lock.on && !passed) return
        ask(Said.say("tv.pin_new"), note, { 0 }) { first ->
            ask(Said.say("tv.pin_again"), "", { 0 }) { second -> if (first != second) choose(Said.say("tv.pin_differs"), done) else { lock.set(first); done() }; null }
            null
        }
    }
    fun remove(): Boolean { if (lock.on && !passed) return false; lock.remove(); passed = false; return true }
}
