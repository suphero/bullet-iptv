package ev.iptv.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** Reads the code on the TV. Gives it back as "code"; RESULT_FIRST_USER means that the camera may not be used. */
class ScanActivity : ComponentActivity() {
    private val reader = QRCodeReader()
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Said.open { f -> try { assets.open(f).bufferedReader().readText() } catch (_: java.io.IOException) { null } }
        val look = PreviewView(this)
        val dp = resources.displayMetrics.density
        val face = Typeface.createFromAsset(assets, "fonts/HankenGrotesk-SemiBold.ttf")
        val say = TextView(this).apply { text = Said.say("point_the_camera"); textSize = 18f; setTextColor(Color.WHITE); typeface = face; gravity = Gravity.CENTER }
        val close = Button(this).apply { text = Said.say("cancel"); isAllCaps = false; textSize = 17f; setTextColor(Color.WHITE); typeface = face; background = null; setOnClickListener { finish() } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (18 * dp).toInt()
            setPadding(p, p, p, p / 2)
            background = GradientDrawable().apply { setColor(0xDC0F1E27.toInt()); cornerRadius = 14 * dp }
            addView(say); addView(close)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(look)
            addView(card, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (56 * dp).toInt() })
        })
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start(look)
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        this.look = look
    }
    private lateinit var look: PreviewView

    @Deprecated("Enough for one question")
    override fun onRequestPermissionsResult(code: Int, asked: Array<String>, given: IntArray) {
        super.onRequestPermissionsResult(code, asked, given)
        if (given.firstOrNull() == PackageManager.PERMISSION_GRANTED) start(look)
        else if (given.isNotEmpty()) { setResult(RESULT_FIRST_USER); finish() }
    }

    private fun start(look: PreviewView) {
        val coming = ProcessCameraProvider.getInstance(this)
        coming.addListener({
            try {
                val camera = coming.get()
                val preview = Preview.Builder().build().apply { surfaceProvider = look.surfaceProvider }
                val frames = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                frames.setAnalyzer(worker) { it.use(::read) }
                camera.unbindAll()
                camera.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, frames)
            } catch (_: ExecutionException) { finish() } catch (_: IllegalArgumentException) { finish() }
        }, mainExecutor)
    }

    private fun read(frame: ImageProxy) {
        val plane = frame.planes[0]
        val b = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
        if (b.size < plane.rowStride * (frame.height - 1) + frame.width) return
        val rows = if (b.size >= plane.rowStride * frame.height) b else b.copyOf(plane.rowStride * frame.height)
        val light = PlanarYUVLuminanceSource(rows, plane.rowStride, frame.height, 0, 0, frame.width, frame.height, false)
        val text = try {
            reader.decode(BinaryBitmap(HybridBinarizer(light)), mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)).text
        } catch (_: ReaderException) { return } finally { reader.reset() }
        runOnUiThread { if (!isFinishing) { setResult(RESULT_OK, Intent().putExtra("code", text)); finish() } }
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
