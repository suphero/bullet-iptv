package ev.iptv.box.play

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request

/** The subscription allows one connection: a new request first cuts the one before it, answered or not. */
class OneConnection : Call.Factory {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).eventListener(object : EventListener() {
            override fun callEnd(call: Call) = over(call)
            override fun callFailed(call: Call, ioe: IOException) = over(call)
        }).build()
    private val calls = HashSet<Call>()
    /** HLS asks for its list and its pieces side by side: they do not cut one another, only [cut] ends them. */
    @Volatile var several = false

    @Synchronized override fun newCall(request: Request): Call { if (!several) cut(); return client.newCall(request).also { calls += it } }
    @Synchronized private fun over(call: Call) { calls -= call }

    /** Closes the socket at once, on any thread. */
    @Synchronized fun cut() { val all = calls.toList(); calls.clear(); all.forEach { it.cancel() } }
}
