package com.camperhub.app.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class LocalLinkTest {
    private fun link(name: String, address: String, kind: LinkKind) =
        LocalLink(null, name, InetAddress.getByName(address) as Inet4Address, kind)

    @Test
    fun usesWifiWhenItsInterfaceIsAlsoEnumerated() {
        val wifi = link("wlan0", "192.168.1.10", LinkKind.WIFI)
        val enumerated = link("wlan0", "192.168.1.10", LinkKind.HOTSPOT)
        assertEquals(wifi, selectLocalLink(listOf(wifi), listOf(enumerated)))
    }

    @Test
    fun usesHotspotWhenPresentEvenWithConcurrentWifi() {
        val wifi = link("wlan0", "192.168.1.10", LinkKind.WIFI)
        val hotspot = link("wlan1", "192.168.2.1", LinkKind.HOTSPOT)
        assertEquals(hotspot, selectLocalLink(listOf(wifi), listOf(hotspot)))
        assertEquals(hotspot, selectLocalLink(emptyList(), listOf(hotspot)))
        assertNull(selectLocalLink(emptyList(), emptyList()))
    }

    @Test
    fun doesNotGuessBetweenMultiplePossibleHotspots() {
        val first = link("wlan1", "192.168.2.1", LinkKind.HOTSPOT)
        val second = link("wlan2", "192.168.3.1", LinkKind.HOTSPOT)
        assertNull(selectLocalLink(emptyList(), listOf(first, second)))
    }
}
