package ev.iptv.box.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper

/** Lets paired phones find the box when its address has changed. Says only which box it is. */
class Announce(context: Context, port: Int, id: String) : NsdManager.RegistrationListener {
    private val nsd = context.getSystemService(NsdManager::class.java)

    private val main = Handler(Looper.getMainLooper())
    private val info = NsdServiceInfo().apply { serviceName = "Ev TV"; serviceType = "_iptvbox._tcp"; setPort(port); setAttribute("i", id) }
    @Volatile private var over = false

    init { register() }

    private fun register() {
        if (!over) nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, this)
    }

    fun stop() { over = true; try { nsd.unregisterService(this) } catch (e: IllegalArgumentException) { } } // never registered
    override fun onServiceRegistered(info: NsdServiceInfo) {}
    override fun onServiceUnregistered(info: NsdServiceInfo) {}
    override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { main.postDelayed(::register, 10_000) }
    override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
}
