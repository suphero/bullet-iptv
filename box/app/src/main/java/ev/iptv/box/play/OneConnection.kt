package ev.iptv.box.play

import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request

/** The subscription allows one connection: a new request first cuts the one before it, answered or not. */
class OneConnection : Call.Factory {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
    private var last: Call? = null

    @Synchronized override fun newCall(request: Request): Call { cut(); return client.newCall(request).also { last = it } }

    /** Closes the socket at once, on any thread. */
    @Synchronized fun cut() { last?.cancel(); last = null }
}
