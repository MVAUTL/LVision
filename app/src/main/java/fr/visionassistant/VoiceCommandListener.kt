package fr.visionassistant

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

internal class VoiceCommandListener(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    fun start(
        onPhrase: (String?) -> Unit,
        onError: (String) -> Unit,
        onSilence: (() -> Unit)? = null,
        onPartial: ((String) -> Unit)? = null,
        onMicrophoneBusy: (() -> Unit)? = null,
        preferOnDevice: Boolean = true
    ) {
        stop()
        val useOnDevice = preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!useOnDevice && !SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("La reconnaissance vocale Android est indisponible.")
            return
        }

        try {
            val session = if (useOnDevice) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            recognizer = session
            session.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    if (recognizer !== session) return
                    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    stop()
                    onPhrase(phrase)
                }

                override fun onError(error: Int) {
                    if (recognizer !== session) return
                    stop()
                    if (useOnDevice && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                        error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                        error == SpeechRecognizer.ERROR_CLIENT)
                    ) {
                        start(onPhrase, onError, onSilence, onPartial, onMicrophoneBusy, preferOnDevice = false)
                        return
                    }
                    if (onMicrophoneBusy != null && (error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_CLIENT)
                    ) {
                        onMicrophoneBusy()
                        return
                    }
                    if (onSilence != null && (error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    ) {
                        onSilence()
                        return
                    }
                    onError(when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Je n’ai pas entendu de commande. Réessaie."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Autorise le microphone pour la commande vocale."
                        SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                            "Le micro est occupé. Réessaie dans un instant."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "La reconnaissance vocale est indisponible sur ce réseau."
                        else -> "Le microphone ou la reconnaissance vocale est indisponible. Réessaie."
                    })
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) {
                    if (recognizer !== session) return
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.let { onPartial?.invoke(it) }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            session.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, onPartial != null)
            })
        } catch (_: RuntimeException) {
            stop()
            onError("Impossible de démarrer la reconnaissance vocale.")
        }
    }

    fun stop() {
        val session = recognizer ?: return
        recognizer = null
        session.cancel()
        session.destroy()
    }
}
