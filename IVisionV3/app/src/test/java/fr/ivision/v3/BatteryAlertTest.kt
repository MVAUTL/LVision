package fr.ivision.v3

import org.junit.Assert.*
import org.junit.Test

class BatteryAlertTest {
    @Test fun thresholdAndRecharge() {
        val a = BatteryAlert("des lunettes")
        a.update(16)
        assertNull(a.phrase())
        a.update(15)
        assertEquals("Batterie faible des lunettes, 15 pour cent.", a.phrase())
        a.delivered()
        listOf(14, 16, 15, 0).forEach { a.update(it); assertNull(a.phrase()) }
        a.update(20)
        a.update(12)
        assertEquals(12, a.pending)
    }

    @Test fun independentLevelsAndMissingCase() {
        val a = BatteryAlert("des lunettes", true)
        val b = BatteryAlert("du boîtier")
        a.update(10)
        b.update(9)
        b.update(null)
        b.update(-1)
        assertNull(a.phrase())
        assertEquals(9, b.pending)
        b.update(30)
        assertNull(b.phrase())
    }
}
