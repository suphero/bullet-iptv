package ev.iptv.box.play

import android.media.MediaDrm
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID
import java.util.concurrent.Executors

/** How well the link to the TV is protected now, for [Lamp]; 0 when it cannot be told. Asked on a thread of its own: the answer takes some 10 ms and comes from another process. */
class Hdcp {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var drm: MediaDrm? = null
    private var last = -1

    fun read(got: (Int) -> Unit) { worker.execute { val l = level(); if (l != last) { last = l; Log.i("BOX", "hdcp $l") }; main.post { got(l) } } }
    fun release() { worker.execute(::drop); worker.shutdown() }

    private fun level() = try { (drm ?: MediaDrm(WIDEVINE).also { drm = it }).connectedHdcpLevel } catch (_: Exception) { drop(); 0 } // a box without Widevine, or its process died
    private fun drop() { try { drm?.close() } catch (_: Exception) {}; drm = null }

    private companion object { val WIDEVINE: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed") }
}
