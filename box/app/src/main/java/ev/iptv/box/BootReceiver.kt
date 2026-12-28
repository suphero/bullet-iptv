package ev.iptv.box

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** Nobody has a remote, so the app comes up by itself. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        BoxService.start(context)
        Awake.toFront(context)
        // Other apps start themselves too and may open over us. Once is enough: later it is the person's choice.
        Handler(Looper.getMainLooper()).postDelayed({ if (MainActivity.shown == null) Awake.toFront(context.applicationContext) }, 15_000)
    }
}
