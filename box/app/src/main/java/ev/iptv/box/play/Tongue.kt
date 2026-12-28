package ev.iptv.box.play

/** The languages a person picked last; no subtitle is null. */
data class Last(val audio: String?, val sub: String?)

/** Which tracks to turn on. A null sound leaves the film's own one, a null subtitle means none. */
data class Choice(val audio: Int?, val sub: Int?)

object Tongue {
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
