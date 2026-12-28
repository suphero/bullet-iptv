package ev.iptv.box.link

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The keys that let a new phone in: the one inside the QR code, and one a paired phone asked for. Each works once, within five minutes. */
class Pairing(private val now: () -> Long) {
    data class Code(val key: String, val until: Long)

    private var code: Code? = null
    private var before: Code? = null
    private var invitation: Code? = null

    /** What the TV shows. It changes a little before the old key ends, so a code just scanned still works. */
    @Synchronized fun current(): Code {
        code?.let { if (now() < it.until - OVERLAP_MS) return it }
        before = code
        return Code(secret(16), now() + LIFE_MS).also { code = it }
    }

    @Synchronized fun withdraw() { invitation = null }

    /** For a device without a camera. The one asked for before is over. */
    @Synchronized fun invite(): Code = Code(secret(16), now() + LIFE_MS).also { invitation = it }

    /** True once; then every code the TV showed so far is over, or the invitation. Wrong keys change nothing: 128 bits cannot be guessed. */
    @Synchronized fun take(key: String): Boolean {
        val fits = { c: Code? -> c != null && now() < c.until && MessageDigest.isEqual(key.toByteArray(), c.key.toByteArray()) }
        if (fits(invitation)) { invitation = null; return true }
        if (!fits(code) && !fits(before)) return false
        code = null; before = null
        return true
    }

    companion object {
        const val LIFE_MS = 300_000L
        private const val OVERLAP_MS = 30_000L
        private val random = SecureRandom()
        fun secret(bytes: Int): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))
    }
}
