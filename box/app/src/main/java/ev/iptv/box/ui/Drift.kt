package ev.iptv.box.ui

/** Where the QR code stands each minute: it wanders along the left and right edges so that it does not burn in. */
object Drift {
    fun at(minute: Long, width: Int, height: Int, w: Int, h: Int, edge: Int): Pair<Int, Int> {
        val sway = (minute * 7 % 5).toInt() * 12 // a few steps sideways
        val x = if (minute / 5 % 2 == 0L) width - edge - w - sway else edge + sway
        val room = height - 2 * edge - h
        val y = edge + (room * (minute * 3 % 7) / 6).toInt()
        return x to y
    }
}
