package fr.visionassistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal data class Reading(
    val displayedText: String,
    val spokenText: String,
    val status: String,
    val expectsReply: Boolean = false
)

internal class ReadingCoordinator(private val ocr: OcrManager) {
    suspend fun read(photo: File, key: String?, chatModel: String?, onAnalyzing: () -> Unit): Reading {
        val raw = try {
            ocr.recognize(photo)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (key == null) return offline(photo, raw)

        onAnalyzing()
        val result = try {
            AiVisionService.analyze(key, photo, raw.orEmpty(), requireNotNull(chatModel))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return offline(photo, raw, aiErrorMessage(error))
        }
        val quality = when (result.imageQuality) {
            "good" -> "Qualité de l’image : bonne"
            "limited" -> "Qualité de l’image : limitée"
            else -> "Qualité de l’image : texte illisible"
        }
        val advice = result.advice.take(2)
        val displayed = buildList {
            add(quality)
            if (result.textToRead.isNotEmpty()) add("À lire\n${result.textToRead}")
            if (result.correctedText.isNotEmpty() && result.correctedText != result.textToRead) {
                add("Texte corrigé\n${result.correctedText}")
            }
            if (advice.isNotEmpty()) add("Conseils\n" + advice.joinToString("\n"))
            if (result.uncertainPassages.isNotEmpty()) {
                add("Passages incertains\n" + result.uncertainPassages.joinToString("\n"))
            }
        }.joinToString("\n\n")
        val spoken = (advice + result.textToRead.ifBlank {
            "Je ne peux pas lire ce texte avec suffisamment de certitude."
        }).joinToString(" ")
        return Reading(displayed, spoken, "Analyse IA terminée.")
    }

    suspend fun describeScene(photo: File, key: String, chatModel: String?): Reading {
        return try {
            val description = AiVisionService.describeScene(key, photo, requireNotNull(chatModel))
            Reading(description, description, "Description IA terminée.")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val reason = aiErrorMessage(error)
            val notice = "Description de la scène indisponible."
            val advice = withContext(Dispatchers.Default) { ImageQualityAnalyzer.localAdvice(photo) }
            val message = listOfNotNull(notice, reason, advice).joinToString(" ")
            Reading(message, message, notice)
        }
    }

    suspend fun assist(photo: File, credential: ChatGptCredential, request: String): Reading {
        val raw = try {
            ocr.recognize(photo)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        return try {
            AiVisionService.answerFollowUp(
                credential, "", request, photo = photo, ocr = raw.orEmpty()
            ).toReading()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            offline(photo, raw, aiErrorMessage(error))
        }
    }

    private suspend fun offline(photo: File, raw: String?, warning: String? = null): Reading {
        val advice = withContext(Dispatchers.Default) { ImageQualityAnalyzer.localAdvice(photo) }
        val recognized = raw.orEmpty()
        val status = when {
            raw == null -> "La reconnaissance locale a échoué."
            recognized.isEmpty() -> "Aucun texte reconnu hors ligne."
            else -> "Texte reconnu hors ligne."
        }
        val spoken = listOfNotNull(advice, recognized.ifEmpty { status }).joinToString(" ")
        val displayed = listOfNotNull(advice, recognized.takeIf(String::isNotEmpty)).joinToString("\n\n")
        return Reading(displayed, spoken, listOfNotNull(warning, status).joinToString(" "))
    }
}

internal fun FollowUpAnswer.toReading(): Reading {
    val label = when {
        webUnavailable -> "Recherche Web indisponible pour ce modèle."
        searchedWeb -> "Réponse avec recherche Web."
        else -> "Réponse ChatGPT."
    }
    val display = if (sources.isEmpty()) text else text + "\n\nSources Web\n" + sources.joinToString("\n")
    return Reading(display, text, label, expectsReply)
}
