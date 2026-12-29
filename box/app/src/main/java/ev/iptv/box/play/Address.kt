package ev.iptv.box.play

import java.net.URLDecoder

/**
 * What a player is given to open: an address, and behind it what its server wants to be told, as "http://…|User-Agent=x&Referer=y"
 * with the values escaped (core/extra.blood). Neither is ever logged.
 */
class Address private constructor(val url: String, val headers: Map<String, String>) {
    companion object {
        fun of(text: String): Address {
            val bar = text.indexOf('|'); if (bar < 0 || text.indexOf('=', bar) < 0) return Address(text, emptyMap())
            val said = LinkedHashMap<String, String>()
            for (x in text.substring(bar + 1).split('&')) {
                val eq = x.indexOf('='); if (eq < 1) continue
                val value = try { URLDecoder.decode(x.substring(eq + 1).replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { continue }
                // Anything else in a header makes OkHttp throw.
                if (value.isNotEmpty() && value.all { it in ' '..'~' } && x.substring(0, eq).all { it.isLetter() && it <= 'z' || it == '-' }) said[x.substring(0, eq)] = value
            }
            return Address(text.substring(0, bar), said)
        }
    }
}
