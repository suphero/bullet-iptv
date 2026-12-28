package ev.iptv.box.ui

import ev.iptv.box.play.Phase
import ev.iptv.box.play.Status
import ev.iptv.box.play.Why

/** What the TV says about the stream. */
object Words {
    fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** Null while all is well. */
    fun trouble(s: Status): String? = when (s.phase) {
        Phase.OPENING -> "Açılıyor…"
        Phase.WAITING -> if (s.why == null) "Bekleniyor…" else "Bağlantı koptu, yeniden deneniyor…"
        Phase.FAILED -> when (s.why) {
            Why.NO_NETWORK -> "Kutunun internet bağlantısı yok"
            Why.REFUSED -> "Yayın açılamadı. Başka bir cihazda açık olabilir"
            Why.NOT_FOUND -> "Bu yayın artık yok. Listeyi yenilemeyi dene"
            Why.UNSUPPORTED -> "Kutu bu yayının biçimini oynatamıyor"
            Why.UNAVAILABLE, null -> "Yayın şu an yanıt vermiyor"
        }
        else -> null
    }
}
