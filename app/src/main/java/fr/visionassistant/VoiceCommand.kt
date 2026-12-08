package fr.visionassistant

import java.text.Normalizer
import java.util.Locale

internal enum class VoiceCommand {
    READ, DESCRIBE, OPEN_ASSISTANT, STOP, EMAIL_REPLY, FOLLOW_UP;

    companion object {
        private val accents = Regex("\\p{M}+")
        private val punctuation = Regex("[^a-z0-9]+")
        private val negation = Regex("\\b(?:pas|jamais|annule|annuler|stop)\\b")
        private val acknowledgment = Regex("^\\s*d\\s*['’]?\\s*accord\\b[\\s,.:;!?-]*", RegexOption.IGNORE_CASE)

        fun followUpAfter(text: String): String? =
            acknowledgment.find(text)?.let { text.substring(it.range.last + 1).trim() }

        private val stopWords = setOf("stop", "arrete", "arrete la lecture", "arrete de lire", "arrete la description", "pause", "tais toi", "interromps la lecture", "interromps la description")
        private val mail = Regex("\\b(?:mail|mails|email|e mail|courriel|message)\\b")
        private val reply = Regex("\\b(?:reponds|repond|repondre|redige|rediger|dicte|dicter|prepare|preparer|ecris|ecrire|envoie|envoyer)\\b")
        private val read = Regex("\\b(?:lis|lit|lire|lecture|dechiffre|dechiffrer|recite)\\b|\\b(?:qu est ce|que) (?:qu )?il y a ecrit\\b|\\b(?:qu est ce qui|que) est ecrit\\b|\\b(?:quel est le texte|qu est ce que ca dit|c est ecrit quoi|il y a quoi d ecrit|ce qui est ecrit)\\b")
        private val describe = Regex("\\b(?:decris|decrit|decrire|description|explique|identifie|reconnais)\\b|\\b(?:quoi|qu est ce) (?:qu )?il y a devant moi\\b|\\b(?:il y a quoi devant moi|ce qu il y a devant moi|montre moi ce que tu vois|qu est ce que je regarde|qu est ce que tu vois|que vois tu|qu est ce que c est|c est quoi|quel est cet objet|dis moi ce que tu vois)\\b")
        private val openAssistant = Regex("\\b(?:ouvre|ouvrir|lance|lancer|demarre|demarrer|active|activer|appelle)\\b")
        private val assistantWakeWords = setOf("gemini", "assistant google", "ok google", "hey google")
        private val assistantName = Regex("\\b(?:gemini|assistant|google)\\b")

        fun from(text: String): VoiceCommand? {
            if (followUpAfter(text) == "") return FOLLOW_UP
            val words = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(accents, "").replace(punctuation, " ").trim()
            if (words in stopWords) return STOP
            if (negation.containsMatchIn(words)) return null
            if (mail.containsMatchIn(words) && reply.containsMatchIn(words)) return EMAIL_REPLY

            val matches = buildList {
                if (read.containsMatchIn(words)) add(READ)
                if (describe.containsMatchIn(words)) add(DESCRIBE)
                if (words in assistantWakeWords ||
                    (assistantName.containsMatchIn(words) && openAssistant.containsMatchIn(words))
                ) add(OPEN_ASSISTANT)
            }
            return matches.singleOrNull()
        }
    }
}
