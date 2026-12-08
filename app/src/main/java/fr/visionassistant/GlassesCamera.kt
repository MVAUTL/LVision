package fr.visionassistant

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.PhotoData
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

internal class GlassesCamera(
    private val activity: AppCompatActivity,
    private val scope: CoroutineScope,
    private val foreground: StateFlow<Boolean>,
    private val selected: () -> Boolean,
    private val status: (String) -> Unit,
    private val onFrame: (Bitmap?) -> Unit
) {
    private var session: DeviceSession? = null
    private var streaming: Job? = null
    private var registration: Job? = null
    private var activeStream: Stream? = null

    private var permissionPending = false
    val isConnecting: Boolean get() = permissionPending || registration?.isActive == true

    private val bluetooth = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        permissionPending = false
        if (allowed) connect()
        else onStatus("Autorise les appareils à proximité pour connecter les lunettes.")
    }
    private val camera = activity.registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        permissionPending = false
        result.onSuccess {
            if (it == PermissionStatus.Granted) startStream()
            else onStatus("Autorise la caméra des lunettes dans Meta AI.")
        }.onFailure { error, _ -> onStatus(error.description) }
    }

    private fun onStatus(message: String) {
        if (selected()) status(message)
    }

    fun stop() {
        streaming?.cancel()
    }

    fun cancelConnection() {
        registration?.cancel()
        stop()
    }

    suspend fun captureTo(file: File) {
        val stream = activeStream ?: throw IOException("Caméra des lunettes indisponible.")
        val photo = stream.capturePhoto().fold(
            onSuccess = { it },
            onFailure = { error, _ -> throw IOException(error.description) }
        )
        withContext(Dispatchers.IO) {
            val bitmap = when (photo) {
                is PhotoData.Bitmap -> photo.bitmap
                is PhotoData.HEIC -> decodeUprightPhoto(photo.data.duplicate())
            }
            try {
                file.outputStream().use {
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) {
                        throw IOException("Impossible d’enregistrer la photo des lunettes.")
                    }
                }
            } finally {
                if (photo is PhotoData.HEIC) bitmap.recycle()
            }
        }
    }

    private fun decodeUprightPhoto(buffer: ByteBuffer): Bitmap {
        val bytes = ByteArray(buffer.remaining()).also(buffer::get)
        val exif = try {
            ExifInterface(ByteArrayInputStream(bytes))
        } catch (_: IOException) {
            null
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
        val tag = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        val orientation = Matrix().apply {
            when (tag) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    setRotate(90f)
                    preScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    setRotate(270f)
                    preScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            }
        }
        if (orientation.isIdentity) return bitmap
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, orientation, true)
        } finally {
            bitmap.recycle()
        }
    }

    fun connect() {
        if (!selected() || registration != null || streaming?.isActive == true || permissionPending) return
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(activity, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            permissionPending = true
            bluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        registration = scope.launch {
            try {
                streaming?.join()
                foreground.first { it }
                if (!sdkInitialized) {
                    sdkInitialized = Wearables.initialize(activity.applicationContext).fold(
                        onSuccess = { true },
                        onFailure = { error, _ ->
                            onStatus(error.description)
                            false
                        }
                    )
                    if (!sdkInitialized) return@launch
                }
                if (Wearables.registrationState.value != RegistrationState.REGISTERED) {
                    onStatus("Autorise LVision dans Meta AI, puis reviens ici.")
                    Wearables.startRegistration(activity)
                    val registered = withTimeoutOrNull(120_000L) {
                        Wearables.registrationState.first { it == RegistrationState.REGISTERED }
                    }
                    if (registered == null) {
                        onStatus("Inscription Meta non terminée. Vérifie le mode développeur dans Meta AI.")
                        return@launch
                    }
                    foreground.first { it }
                }
                Wearables.checkPermissionStatus(Permission.CAMERA).fold(
                    onSuccess = {
                        if (it == PermissionStatus.Granted) startStream()
                        else {
                            permissionPending = true
                            camera.launch(Permission.CAMERA)
                        }
                    },
                    onFailure = { error, _ -> onStatus(error.description) }
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                permissionPending = false
                onStatus("Impossible de connecter les lunettes. Vérifie Meta AI et le Bluetooth.")
            } finally {
                registration = null
            }
        }
    }

    private fun startStream() {
        if (!selected() || streaming != null) return
        onStatus("Connexion à la caméra des lunettes…")
        streaming = scope.launch {
            try {
                foreground.first { it }
                val device = Wearables.createSession(AutoDeviceSelector()).fold(
                    onSuccess = { it },
                    onFailure = { error, _ ->
                        onStatus(error.description)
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
                    onStatus("Les lunettes ne répondent pas. Vérifie leur connexion dans Meta AI.")
                    deviceErrors.cancel()
                    return@launch
                }
                val attached = device.addCamera(StreamConfiguration(videoQuality = VideoQuality.LOW, frameRate = 7))
                    .fold(onSuccess = { it }, onFailure = { error, _ -> onStatus(error.description); null })
                if (attached == null) {
                    deviceErrors.cancel()
                    return@launch
                }
                val stream = attached.stream
                activeStream = stream
                val streamState = launch {
                    stream.state.collect { state ->
                        when (state.name) {
                            "PAUSED" -> {
                                onFrame(null)
                                onStatus("Direct en pause sur les lunettes.")
                            }
                            "STREAMING" -> if (selected()) onStatus("Caméra des lunettes en direct")
                            "CLOSED" -> stopStream("Direct des lunettes terminé.")
                        }
                    }
                }
                val streamErrors = launch {
                    stream.errorStream.collect { error ->
                        onStatus(error.description)
                        if (error.toString() == "CRITICAL_STREAM_ERROR") stopStream(error.description)
                    }
                }
                val started = stream.start().fold(
                    onSuccess = { true },
                    onFailure = { error, _ -> onStatus(error.description); false }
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
                            if (stream.state.value.name == "STREAMING" && selected()) onFrame(image)
                        }
                    }
                }
                streamState.cancel()
                streamErrors.cancel()
                deviceErrors.cancel()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onStatus("Impossible de démarrer le direct des lunettes.")
            } finally {
                val device = session
                session = null
                try {
                    device?.stop()
                } finally {
                    streaming = null
                    activeStream = null
                    if (selected()) onFrame(null)
                }
            }
        }
    }

    private fun stopStream(message: String) {
        streaming?.cancel()
        onStatus(message)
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
