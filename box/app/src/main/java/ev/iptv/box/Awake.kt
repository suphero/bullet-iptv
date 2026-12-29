package ev.iptv.box

import android.content.Context
import android.content.Intent
import android.os.PowerManager

object Awake {
    /** From Android 10 on no app may come over another one by itself. */
    fun able(sdk: Int, inFront: Boolean) = inFront || sdk < 29

    /** Turns the screen on, also from the screen saver, and brings the app over whatever is open. */
    @Suppress("DEPRECATION") // the replacement only works for a screen that is already in front
    fun toFront(context: Context) {
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "box:front").acquire(3000)
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }
}
