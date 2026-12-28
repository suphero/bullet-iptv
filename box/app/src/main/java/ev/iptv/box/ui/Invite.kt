package ev.iptv.box.ui

/** What the QR code says. Every part is an address, a number or base64url, so nothing needs escaping. */
data class Invite(val host: String, val port: Int, val fingerprint: String, val key: String, val id: String) {
    fun text() = "iptvbox://pair?h=$host&p=$port&f=$fingerprint&k=$key&i=$id"
}
