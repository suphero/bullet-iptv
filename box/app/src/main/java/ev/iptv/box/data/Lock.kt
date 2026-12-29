package ev.iptv.box.data

import ev.iptv.box.link.Store
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.json.JSONException
import org.json.JSONObject

/**
 * The PIN for hidden groups, on this box alone. On the disk is only a salted hash; four digits are soon tried through all the
 * same, so five wrong tries cost a minute, and neither they nor the minute are forgotten by a restart. It is never logged.
 */
class Lock(private val store: Store, private val now: () -> Long) {
    private var o = try { JSONObject(store.read().ifEmpty { "{}" }) } catch (_: JSONException) { JSONObject() }
    /** Whether there is a PIN. */
    val on get() = o.has("hash")

    /** Seconds until it may be tried again. */
    fun waits(): Int {
        val left = o.optLong("until") - now()
        if (left <= 0) return 0
        if (left > MINUTE) { put("until", now() + MINUTE); return waits() } // the clock was set back, as right after boot
        return ((left + 999) / 1000).toInt()
    }
    /** False also while it has to wait. */
    fun open(pin: String): Boolean {
        if (!on || waits() > 0) return false
        if (MessageDigest.isEqual(hash(pin, bytes(o.getString("salt"))), bytes(o.getString("hash")))) { if (o.optInt("wrong") > 0) put("wrong", 0); return true }
        val wrong = o.optInt("wrong") + 1
        if (wrong < TRIES) put("wrong", wrong) else { o.put("wrong", 0); put("until", now() + MINUTE) }
        return false
    }
    /** The caller has asked for the old one. */
    fun set(pin: String) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        o = JSONObject().put("salt", text(salt)).put("hash", text(hash(pin, salt))); save()
    }
    fun remove() { o = JSONObject(); save() }

    private fun put(k: String, v: Any) { o.put(k, v); save() }
    private fun save() = store.write(o.toString())
    private fun hash(pin: String, salt: ByteArray) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 10_000, 256)).encoded
    private fun text(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object { const val TRIES = 5; const val MINUTE = 60_000L }
}
