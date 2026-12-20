package fr.ivision.v3
import org.junit.Assert.*
import org.junit.Test

class AlertRulesTest {
    @Test fun explicitDecision() {
        assertEquals(true,AlertRules.decision("Oui !"))
        assertEquals(false,AlertRules.decision("Non."))
        listOf("", "oui ?", "oui mais non","je ne sais pas","réponds peut-être").forEach { assertNull(AlertRules.decision(it)) }
    }
    @Test fun filters() {
        assertTrue(AlertRules.important("email",4,false))
        assertTrue(AlertRules.important("msg",3,true))
        assertFalse(AlertRules.important("msg",2,true))
        assertFalse(AlertRules.important("promo",5,false))
    }
}
