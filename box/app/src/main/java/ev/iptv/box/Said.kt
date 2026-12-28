package ev.iptv.box

import org.json.JSONObject

/** Opens [Said] in the language that a phone chose last. */
fun words(c: android.content.Context) =
    Said.open(c.getSharedPreferences("box", android.content.Context.MODE_PRIVATE).getString("lang", null) ?: "en") { f ->
        try { c.assets.open(f).bufferedReader().readText() } catch (_: java.io.IOException) { null }
    }

/** The texts in the chosen language, from phone/words: one file for each language, English for what another lacks. */
object Said {
    @Volatile var lang = "en"; private set
    @Volatile private var english = JSONObject()
    @Volatile private var chosen = JSONObject()
    private var read: (String) -> String? = { null }

    /** [read] gives the text of a file, or null. Does nothing the second time. */
    @Synchronized fun open(lang: String = this.lang, read: (String) -> String?) {
        if (english.length() > 0) return
        this.read = read
        english = JSONObject(read("en.json") ?: "{}")
        speak(lang)
    }

    @Synchronized fun speak(lang: String) {
        this.lang = lang
        chosen = if (lang == "en") english else JSONObject(read("$lang.json") ?: "{}")
    }

    /** "1 episode", "3 episodes": the text for this many. */
    fun count(key: String, n: Int): String {
        val found = chosen.opt(key) ?: english.opt(key) // a language without such forms has one plain text
        val text = if (found is JSONObject) found.optString(if (n == 1 && found.has("one")) "one" else "other") else found as? String ?: "{0}"
        return text.replace("{0}", "$n")
    }

    fun say(key: String, vararg with: String): String {
        var text = chosen.optString(key).ifEmpty { english.optString(key).ifEmpty { key } }
        with.forEachIndexed { i, it -> text = text.replace("{$i}", it) }
        return text
    }
}
