package fr.ivision.v3

import org.junit.Test
import org.junit.Assert.*

class BobyInboxTest {
    private val box=BobyInbox()
    private fun feed(room:String,vararg ids:String) =
        box.update(room,ids.map { BeeperDot.Incoming(it,it) })
    @Test fun skipsHistoryAndKeepsOrder() {
        feed("a","old");assertNull(box.next())
        feed("a","old","one","two");feed("a","one","two")
        assertEquals("one",box.next());assertEquals("two",box.next());assertNull(box.next())
    }
    @Test fun manualResponseIsNotSpokenTwice() {
        feed("a");feed("a","reply");box.handled("reply");feed("a","reply")
        assertNull(box.next())
    }
    @Test fun changingRoomsDropsQueuedText() {
        feed("a");feed("a","private");feed("b","history");assertNull(box.next())
    }
    @Test fun onlySpeakCleanText() {
        assertEquals("Bonjour",BeeperDot.spoken("**Bonjour**\n[[IVISION_APPEL: Marie]]"))
    }
}
