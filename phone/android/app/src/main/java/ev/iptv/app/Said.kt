package ev.iptv.app

import org.json.JSONObject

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

    fun say(key: String, vararg with: String): String {
        var text = chosen.optString(key).ifEmpty { english.optString(key).ifEmpty { key } }
        with.forEachIndexed { i, it -> text = text.replace("{$i}", it) }
        return text
    }
}
