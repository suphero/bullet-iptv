package ev.iptv.app

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import org.json.JSONException
import org.json.JSONObject

/** Carries questions to one Samsung TV over DLNA and brings back its answers; the same as ios/Samsung.m. Every call here waits, so none belongs on the thread that draws. */
class Samsung(val gen: Int, private val host: String) {
    private var doors: Map<String, URL> = emptyMap()

    /** Whether it is there and can be asked. */
    fun dial(): Boolean = try {
        val about = where()
        val c = about?.openConnection() as HttpURLConnection?
        val text = c?.run { connectTimeout = 5000; readTimeout = 5000; try { inputStream.bufferedReader().readText() } finally { disconnect() } } ?: ""
        doors = text.split("<service>").mapNotNull { part ->
            val name = SERVICES.firstOrNull { between(part, "<serviceType>", "</serviceType>").contains(":$it:") } ?: return@mapNotNull null
            URL(about, between(part, "<controlURL>", "</controlURL>")).takeIf { it.host == host }?.let { name to it }
        }.toMap()
        doors.size == SERVICES.size
    } catch (_: IOException) { false }

    /** Asks the TV itself where its description is, not the whole network. */
    private fun where(): URL? = DatagramSocket().use { s ->
        val tv = InetAddress.getByName(host)
        s.soTimeout = 1500
        val ask = "M-SEARCH * HTTP/1.1\r\nHOST: $host:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n".toByteArray()
        repeat(3) {
            try {
                s.send(DatagramPacket(ask, ask.size, tv, 1900))
                val p = DatagramPacket(ByteArray(2048), 2048)
                s.receive(p)
                if (p.address != tv) return@repeat // it answers from another port than it was asked at
                val line = String(p.data, 0, p.length, Charsets.ISO_8859_1).lines().firstOrNull { it.startsWith("location:", true) }
                val u = line?.let { URL(it.substring(9).trim()) }
                if (u?.host == host) return u
            } catch (_: MalformedURLException) {} catch (_: IOException) {}
        }
        null
    }

    /** The answer as it came, or "error CODE"; null when the TV is gone. */
    fun ask(service: String, what: String, rest: String): String? {
        val door = doors[service] ?: return null
        val kind = "urn:schemas-upnp-org:service:$service:1"
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$what xmlns:u=\"$kind\">$rest</u:$what></s:Body></s:Envelope>".toByteArray()
        return try {
            val c = door.openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 5000
                c.readTimeout = 8000
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                c.setRequestProperty("SOAPACTION", "\"$kind#$what\"")
                c.outputStream.use { it.write(body) }
                if (c.responseCode == 200) c.inputStream.bufferedReader().readText()
                else "error " + between(c.errorStream?.bufferedReader()?.readText() ?: "", "<errorCode>", "</errorCode>").ifEmpty { "0" }
            } finally { c.disconnect() }
        } catch (_: IOException) { null }
    }

    companion object {
        /** Asks the whole network and tells every Samsung TV once: its id, its name and its address. Waits for four seconds.
         *  A TV of 2014 names itself to Android's own search, but keeps silent when it is asked for its address. */
        fun find(found: (String, String, String) -> Unit) {
            val seen = HashSet<String>()
            try {
                DatagramSocket().use { s ->
                    s.soTimeout = 1000
                    val ask = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n".toByteArray()
                    val end = System.nanoTime() + 4_000_000_000
                    var sent = 0
                    while (System.nanoTime() < end) {
                        if (sent < 3) { s.send(DatagramPacket(ask, ask.size, InetAddress.getByName("239.255.255.250"), 1900)); sent++ }
                        val p = DatagramPacket(ByteArray(2048), 2048)
                        try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                        val host = p.address.hostAddress ?: continue
                        if (String(p.data, 0, p.length, Charsets.ISO_8859_1).contains("samsung", true) && seen.add(host)) about(host)?.let { found(it.first, it.second, host) }
                    }
                }
            } catch (_: IOException) {}
        }

        /** The id and the name, the same ones that the iPhone gets from the TV's own notice. */
        private fun about(host: String): Pair<String, String>? = try {
            val c = URL("http://$host:8001/api/v2/").openConnection() as HttpURLConnection
            c.connectTimeout = 2000
            c.readTimeout = 2000
            val j = JSONObject(try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() })
            val id = j.optString("id")
            if (id.isEmpty()) null else id to j.optString("name").ifEmpty { "Samsung TV" }
        } catch (_: IOException) { null } catch (_: JSONException) { null }

        private val SERVICES = listOf("AVTransport", "RenderingControl")
        private fun between(t: String, from: String, to: String): String {
            val a = t.indexOf(from).also { if (it < 0) return "" } + from.length
            val b = t.indexOf(to, a)
            return if (b < 0) "" else t.substring(a, b)
        }
    }
}
