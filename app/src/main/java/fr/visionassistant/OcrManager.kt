package fr.visionassistant

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class OcrManager(private val context: Context) {
    private val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognize(photo: File): String {
        val image = withContext(Dispatchers.IO) {
            InputImage.fromFilePath(context, Uri.fromFile(photo))
        }
        return suspendCancellableCoroutine { continuation ->
            client.process(image).addOnCompleteListener { task ->
                when {
                    task.isCanceled -> continuation.cancel()
                    task.isSuccessful -> continuation.resume(task.result.text.trim())
                    else -> continuation.resumeWithException(
                        task.exception ?: IllegalStateException("Échec OCR")
                    )
                }
            }
        }
    }

    fun close() = client.close()
}
