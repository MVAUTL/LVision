package fr.visionassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandTest {
    @Test
    fun recognizesFrenchCommands() {
        assertEquals(VoiceCommand.READ, VoiceCommand.from("Lis le texte, s’il te plaît."))
        assertEquals(VoiceCommand.DESCRIBE, VoiceCommand.from("Décris cet objet !"))
        assertEquals(VoiceCommand.DESCRIBE, VoiceCommand.from("Peux-tu décrire cette action ?"))
        assertEquals(VoiceCommand.READ, VoiceCommand.from("Lit-moi ce truc"))
        assertEquals(VoiceCommand.READ, VoiceCommand.from("Qu’est-ce qui est écrit ?"))
        assertEquals(VoiceCommand.DESCRIBE, VoiceCommand.from("Il y a quoi devant moi ?"))
        assertEquals(VoiceCommand.DESCRIBE, VoiceCommand.from("Qu’est-ce que tu vois ?"))
    }

    @Test
    fun recognizesInterruptionsAndEmailDrafts() {
        assertEquals(VoiceCommand.STOP, VoiceCommand.from("Arrête la lecture"))
        assertEquals(VoiceCommand.STOP, VoiceCommand.from("Stop !"))
        assertEquals(VoiceCommand.EMAIL_REPLY, VoiceCommand.from("Réponds au mail que tu viens de lire"))
        assertEquals(VoiceCommand.EMAIL_REPLY, VoiceCommand.from("Prépare un brouillon de courriel"))
        assertNull(VoiceCommand.from("N’envoie pas de mail"))
    }

    @Test
    fun recognizesGenericFollowUpWithoutAssumingEmail() {
        assertEquals(VoiceCommand.FOLLOW_UP, VoiceCommand.from("D’accord."))
        assertEquals("", VoiceCommand.followUpAfter("D accord"))
        assertEquals(VoiceCommand.FOLLOW_UP, VoiceCommand.from("OK !"))
        assertEquals("combien ça coûte ?", VoiceCommand.followUpAfter("OK, combien ça coûte ?"))
        assertNull(VoiceCommand.followUpAfter("Oklahoma"))
        assertNull(VoiceCommand.from("Ouvre Gemini"))
        assertEquals("combien ça coûte ?", VoiceCommand.followUpAfter("D’accord, combien ça coûte ?"))
        assertEquals("réponds au mail", VoiceCommand.followUpAfter("D’accord, réponds au mail"))
        assertNull(VoiceCommand.followUpAfter("Je suis d’accord"))
    }

    @Test
    fun doesNotActOnNegativeOrAmbiguousRequests() {
        assertNull(VoiceCommand.from("Ne lance pas Gemini"))
        assertNull(VoiceCommand.from("Lis le texte et décris la scène"))
        assertNull(VoiceCommand.from("Quel temps fait-il ?"))
    }
}
