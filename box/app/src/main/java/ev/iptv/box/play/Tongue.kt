package ev.iptv.box.play

/** The languages a person picked last; no subtitle is null. [spot] is the very tracks, as languages may be missing or the same. */
data class Last(val audio: String?, val sub: String?, val spot: Spot? = null)

/** The places among a film's sounds and subtitles; [layout] tells whether a film has the same ones. */
data class Spot(val audio: Int, val sub: Int?, val layout: String)

/** Which tracks to turn on. A null sound leaves the film's own one, a null subtitle means none. */
data class Choice(val audio: Int?, val sub: Int?)

object Tongue {
    /** The very tracks picked last, if this is the same film or has the same tracks, as the next episode does; else null. */
    fun again(audio: List<Track>, subs: List<Track>, last: Last?): Choice? {
        val s = last?.spot?.takeIf { it.layout == layout(audio, subs) && it.audio in audio.indices } ?: return null
        return Choice(s.audio, s.sub?.takeIf { it in subs.indices })
    }

    fun layout(audio: List<Track>, subs: List<Track>) = listOf(audio, subs).joinToString("\n\n") { all -> all.joinToString("\n") { "${it.lang}\t${it.name}" } }

    /** The last choice if the film has its sound; else Turkish sound; else the film's sound with Turkish subtitles. */
    fun choose(audio: List<String>, subs: List<String>, last: Last?): Choice {
        find(audio, last?.audio)?.let { return Choice(it, find(subs, last?.sub)) }
        find(audio, "tr")?.let { return Choice(it, null) }
        return Choice(null, find(subs, "tr"))
    }

    private fun find(all: List<String>, wanted: String?): Int? {
        if (wanted.isNullOrEmpty()) return null
        return all.indexOfFirst { base(it) == base(wanted) }.takeIf { it >= 0 }
    }

    /** `tr-TR`, `tur` and `tr` are one language. */
    fun base(code: String): String {
        val c = code.lowercase().substringBefore('-').substringBefore('_')
        return if (c.length == 3) long[c] ?: c else c
    }

    private val long: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        for (l in java.util.Locale.getISOLanguages()) runCatching { m[java.util.Locale.forLanguageTag(l).isO3Language] = l }
        m += mapOf("ger" to "de", "fre" to "fr", "dut" to "nl", "gre" to "el", "chi" to "zh", "per" to "fa", "rum" to "ro", "cze" to "cs", "slo" to "sk", "alb" to "sq", "arm" to "hy", "geo" to "ka", "ice" to "is", "mac" to "mk", "may" to "ms")
        m
    }
}
