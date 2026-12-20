package fr.ivision.v3
import org.junit.Assert.*
import org.junit.Test

class ReadingTest {
    @Test fun isolatedNoise() {assertEquals(-1,ReadingChoice.index(listOf("ARAA","","")))}
    @Test fun shortLabel() {assertEquals(0,ReadingChoice.index(listOf("STOP","Stop.","")))}
    @Test fun document() {assertEquals(1,ReadingChoice.index(listOf("","Bonjour tout le monde","Bonjour")))}
    @Test fun shakeAndCooldown() {
        val g=HeadGesture()
        fun sample(t:Long,rate:Float)=g.sample(t,9.8f,0f,0f,rate,0f,0f)
        assertNull(sample(0,1.3f));assertEquals(HeadGesture.Action.STOP,sample(300,-1.2f))
        assertNull(sample(500,1.3f));assertNull(sample(800,-1.2f))
    }
    @Test fun nod() {
        val g=HeadGesture()
        assertNull(g.sample(0,9.8f,0f,0f,0f,1.5f,0f))
        assertEquals(HeadGesture.Action.REPLAY,g.sample(300,9.8f,0f,0f,0f,-1.2f,0f))
    }
}