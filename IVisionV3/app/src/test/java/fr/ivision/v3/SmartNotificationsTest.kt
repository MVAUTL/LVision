package fr.ivision.v3

import org.junit.Assert.*
import org.junit.Test

class SmartNotificationsTest {
    private fun classify(text:String,level:Int=3) =
        SmartNotifications.classify("msg",level,false,"Messages","Camille",text)

    @Test fun urgentAndPrivate() {
        assertNull(classify("Salut"))
        assertNull(classify("Urgent, code 123 456",4))
        assertNull(classify("Soldes, offre urgente",4))
        assertNull(classify("Urgent",2))
        assertEquals(3,classify("Rappelle-moi")?.priority)
        assertEquals(3,classify("Train annulé")?.priority)
        assertEquals(1,classify("Salut",4)?.priority)
        assertNotNull(SmartNotifications.classify("missed_call",3,false,"Téléphone","Alex",""))
    }
    @Test fun orderAndDeduplication() {
        val q=NotificationQueue()
        val a=classify("Bonjour",4)!!
        val b=classify("Urgent")!!
        q.offer("a",a,0)
        q.offer("b",b,10)
        assertNull(q.poll(200))
        assertEquals(b.speech,q.poll(2000))
        q.offer("c",b,2200)
        assertEquals(a.speech,q.poll(5000))
        assertFalse(q.hasPending())
    }
    @Test fun updatesAndExpiry() {
        val q=NotificationQueue()
        q.offer("a",classify("Bonjour",4)!!,0)
        q.offer("a",classify("Urgent")!!,200)
        assertEquals(classify("Urgent")!!.speech,q.poll(2000))
        q.offer("b",classify("Message",4)!!,3000)
        assertNull(q.poll(124000))
    }
}
