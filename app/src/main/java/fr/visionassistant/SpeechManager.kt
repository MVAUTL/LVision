package fr.visionassistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.UUID

internal class SpeechManager(context: Context) {
    private val ui = ContextCompat.getMainExecutor(context)
    private var engine: TextToSpeech? = null
    private var available = false
    private var activeId: String? = null
    private var completion: ((Boolean) -> Unit)? = null

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            ui.execute {
                val speech = engine ?: return@execute
                available = status == TextToSpeech.SUCCESS &&
                    speech.setLanguage(Locale.FRANCE) >= TextToSpeech.LANG_AVAILABLE
                speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String) = Unit
                    override fun onDone(utteranceId: String) = finish(utteranceId, true)
                    @Deprecated("Ancien callback Android")
                    override fun onError(utteranceId: String) = finish(utteranceId, false)
                })
            }
        }
    }

    fun speak(text: String, onComplete: (Boolean) -> Unit): Boolean {
        val speech = engine ?: return false
        val spokenText = text
            .replace(webCitation, "")
            .replace(asterisk, "")
            .replace(markdownHeading, "")
            .trim()
        if (!available || spokenText.isEmpty()) return false
        stop()
        val limit = TextToSpeech.getMaxSpeechInputLength()
        val id = UUID.randomUUID().toString()
        activeId = id
        completion = onComplete
        var offset = 0
        while (offset < spokenText.length) {
            val maxEnd = minOf(spokenText.length, offset + limit)
            val end = if (maxEnd == spokenText.length) maxEnd else
                spokenText.lastIndexOf(' ', maxEnd).takeIf { it > offset } ?: maxEnd
            val utterance = spokenText.substring(offset, end).trim()
            if (utterance.isNotEmpty() &&
                speech.speak(utterance, TextToSpeech.QUEUE_ADD, null, "$id:$end:${end == spokenText.length}")
                == TextToSpeech.ERROR
            ) {
                stop()
                return false
            }
            offset = end
        }
        return true
    }

    private fun finish(utterance: String, success: Boolean) {
        ui.execute {
            val id = activeId ?: return@execute
            if (utterance.startsWith("$id:") && (!success || utterance.endsWith(":true"))) {
                val callback = completion
                stop()
                callback?.invoke(success)
            }
        }
    }

    fun stop() {
        activeId = null
        completion = null
        engine?.stop()
    }

    private companion object {
        val webCitation = Regex("\uE200cite[^\uE201]*\uE201")
        val asterisk = Regex("""(?:\\)?[*∗⁎＊﹡✱✳✻](?:[\uFE0E\uFE0F\u20E3])?""")
        val markdownHeading = Regex("""(?m)^[ \t]*#{1,6}[ \t]+""")
    }

    fun close() {
        stop()
        engine?.shutdown()
        engine = null
    }
}
