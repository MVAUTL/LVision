package fr.visionassistant

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer

class GlassesPreviewActivity : AppCompatActivity() {
    private val scope = MainScope()
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private lateinit var connect: Button
    private var session: DeviceSession? = null
    private var streaming: Job? = null
    private var registration: Job? = null

    private val bluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) connectGlasses()
        else status.text = "Autorise les appareils à proximité pour connecter les lunettes."
    }
    private val camera = registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        result.onSuccess {
            if (it == PermissionStatus.Granted) startStream()
            else status.text = "Autorise la caméra des lunettes dans Meta AI."
        }.onFailure { error, _ -> status.text = error.description }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF10181E.toInt())
        }
        ViewCompat.setOnApplyWindowInsetsListener(layout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val pad = (12 * resources.displayMetrics.density).toInt()
            view.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad)
            insets
        }
        layout.addView(Button(this).apply {
            text = "Retour à LVision"
            isAllCaps = false
            setOnClickListener { finish() }
        })
        preview = ImageView(this).apply {
            contentDescription = "Direct de la caméra des lunettes"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        layout.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply {
            setTextColor(0xFFF4F8FA.toInt())
            textSize = 17f
            text = "Allume les lunettes et vérifie leur connexion dans Meta AI."
            accessibilityLiveRegion = TextView.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        layout.addView(status)
        connect = Button(this).apply {
            text = "Démarrer le direct des lunettes"
            isAllCaps = false
            setOnClickListener {
                if (streaming != null) stopStream("Direct arrêté.")
                else if (Build.VERSION.SDK_INT >= 31 &&
                    ContextCompat.checkSelfPermission(this@GlassesPreviewActivity, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED
                ) bluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
                else connectGlasses()
            }
        }
        layout.addView(connect)
        setContentView(layout)
    }

    private fun connectGlasses() {
        if (registration != null || streaming != null) return
        registration = scope.launch {
            connect.isEnabled = false
            try {
                if (!sdkInitialized) {
                    sdkInitialized = Wearables.initialize(applicationContext).fold(
                        onSuccess = { true },
                        onFailure = { error, _ ->
                            status.text = error.description
                            false
                        }
                    )
                    if (!sdkInitialized) return@launch
                }
                if (Wearables.registrationState.value != RegistrationState.REGISTERED) {
                    status.text = "Autorise LVision dans Meta AI, puis reviens ici."
                    Wearables.startRegistration(this@GlassesPreviewActivity)
                    val registered = withTimeoutOrNull(120_000L) {
                        Wearables.registrationState.first { it == RegistrationState.REGISTERED }
                    }
                    if (registered == null) {
                        status.text = "Inscription Meta non terminée. Vérifie le mode développeur dans Meta AI."
                        return@launch
                    }
                    status.text = "LVision est connecté à Meta AI. Appuie de nouveau pour démarrer le direct."
                    return@launch
                }
                Wearables.checkPermissionStatus(Permission.CAMERA).fold(
                    onSuccess = {
                        if (it == PermissionStatus.Granted) startStream()
                        else camera.launch(Permission.CAMERA)
                    },
                    onFailure = { error, _ -> status.text = error.description }
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                status.text = "Impossible de connecter les lunettes. Vérifie Meta AI et le Bluetooth."
            } finally {
                registration = null
                connect.isEnabled = true
            }
        }
    }

    private fun startStream() {
        if (streaming != null) return
        status.text = "Connexion à la caméra des lunettes…"
        connect.text = "Arrêter le direct"
        streaming = scope.launch {
            try {
                val device = Wearables.createSession(AutoDeviceSelector()).fold(
                    onSuccess = { it },
                    onFailure = { error, _ ->
                        status.text = error.description
                        null
                    }
                ) ?: return@launch
                session = device
                val deviceErrors = launch {
                    device.errors.collect { stopStream(it.description) }
                }
                device.start()
                val ready = withTimeoutOrNull(20_000L) {
                    device.state.first { it == DeviceSessionState.STARTED }
                }
                if (ready == null) {
                    status.text = "Les lunettes ne répondent pas. Vérifie leur connexion dans Meta AI."
                    deviceErrors.cancel()
                    return@launch
                }
                val attached = device.addCamera(StreamConfiguration(videoQuality = VideoQuality.LOW, frameRate = 7))
                    .fold(onSuccess = { it }, onFailure = { error, _ -> status.text = error.description; null })
                if (attached == null) {
                    deviceErrors.cancel()
                    return@launch
                }
                val stream = attached.stream
                val streamState = launch {
                    stream.state.collect { state ->
                        when (state.name) {
                            "PAUSED" -> {
                                preview.setImageDrawable(null)
                                status.text = "Direct en pause sur les lunettes."
                            }
                            "STREAMING" -> status.text = "Caméra des lunettes en direct"
                            "CLOSED" -> stopStream("Direct des lunettes terminé.")
                        }
                    }
                }
                val streamErrors = launch {
                    stream.errorStream.collect { error ->
                        status.text = error.description
                        if (error.toString() == "CRITICAL_STREAM_ERROR") stopStream(error.description)
                    }
                }
                val started = stream.start().fold(
                    onSuccess = { true },
                    onFailure = { error, _ -> status.text = error.description; false }
                )
                if (started) {
                    stream.videoStream.collect { frame ->
                        // Copy the SDK buffer before moving conversion off the UI thread.
                        val width = frame.width
                        val height = frame.height
                        val buffer = frame.buffer.duplicate()
                        if (width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0 &&
                            buffer.remaining() == width * height * 3 / 2
                        ) {
                            val data = ByteArray(buffer.remaining()).also(buffer::get)
                            val image = withContext(Dispatchers.Default) { decodeFrame(data, width, height) }
                            if (stream.state.value.name == "STREAMING") preview.setImageBitmap(image)
                        }
                    }
                }
                streamState.cancel()
                streamErrors.cancel()
                deviceErrors.cancel()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                status.text = "Impossible de démarrer le direct des lunettes."
            } finally {
                val device = session
                session = null
                device?.stop()
                streaming = null
                connect.text = "Démarrer le direct des lunettes"
                preview.setImageDrawable(null)
            }
        }
    }

    private fun stopStream(message: String) {
        streaming?.cancel()
        status.text = message
    }

    override fun onStop() {
        if (streaming != null) stopStream("Direct arrêté. Relance-le pour reprendre.")
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun decodeFrame(data: ByteArray, width: Int, height: Int): Bitmap {
        val lumaSize = width * height
        val vStart = lumaSize + lumaSize / 4
        val pixels = IntArray(lumaSize)
        for (row in 0 until height) {
            for (column in 0 until width) {
                val index = row * width + column
                val chroma = (row / 2) * (width / 2) + column / 2
                val y = 298 * ((data[index].toInt() and 255) - 16).coerceAtLeast(0)
                val u = (data[lumaSize + chroma].toInt() and 255) - 128
                val v = (data[vStart + chroma].toInt() and 255) - 128
                val red = ((y + 409 * v + 128) shr 8).coerceIn(0, 255)
                val green = ((y - 100 * u - 208 * v + 128) shr 8).coerceIn(0, 255)
                val blue = ((y + 516 * u + 128) shr 8).coerceIn(0, 255)
                pixels[index] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        var sdkInitialized = false
    }
}
