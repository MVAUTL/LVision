package fr.ivision.v3

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutTest {
    @Test fun validatedNetworkStartsLive() = assertEquals(Shortcut.LIVE,Shortcut.choose(false,true,true))
    @Test fun noInternetUsesLocalReading() = assertEquals(Shortcut.LOCAL,Shortcut.choose(false,false,false))
    @Test fun captivePortalUsesLocalReading() = assertEquals(Shortcut.LOCAL,Shortcut.choose(false,true,false))
    @Test fun busyAlwaysStops() {
        for(network in listOf(true,false)) assertEquals(Shortcut.STOP,Shortcut.choose(true,network,network))
    }
}
