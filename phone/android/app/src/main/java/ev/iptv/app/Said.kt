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

    /** The first language of the device that phone/words has, like "de", or an empty text. [Said] has to be open. */
    @Synchronized fun device(): String {
        // The system's own list: that of the app is put in another order for its resources.
        val all = android.content.res.Resources.getSystem().configuration.locales
        return first((0 until all.size()).map { all[it].toLanguageTag() })
    }
    /** The first of [tags], like "de-AT", that there is a file for. */
    @Synchronized fun first(tags: List<String>): String = tags.map { it.substringBefore('-') }.firstOrNull { it.isNotEmpty() && read("$it.json") != null } ?: ""

    fun say(key: String, vararg with: String): String {
        var text = chosen.optString(key).ifEmpty { english.optString(key).ifEmpty { key } }
        with.forEachIndexed { i, it -> text = text.replace("{$i}", it) }
        return text
    }
}
