package com.camperhub.app.propane

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MopekaProtocolTest {
    private fun payload(model: Int = 3, rawLevel: Int = 288, quality: Int = 3): ByteArray =
        byteArrayOf(model.toByte(), 91, 60, rawLevel.toByte(), ((rawLevel shr 8) or (quality shl 6)).toByte(), 0, 0, 0, 0, 0)

    @Test
    fun `decodes 20 pound vertical tank with temperature compensation`() {
        assertEquals(MopekaReading(33, 99, 20, 3), MopekaProtocol.decode(payload()))
        assertEquals(0, MopekaProtocol.decode(payload(rawLevel = 10))?.levelPercent)
        assertEquals(100, MopekaProtocol.decode(payload(rawLevel = 1000))?.levelPercent)
    }

    @Test
    fun `rejects unsupported and truncated payloads and hides poor readings`() {
        assertNull(MopekaProtocol.decode(payload(model = 5)))
        assertNull(MopekaProtocol.decode(payload().copyOf(9)))
        assertNull(MopekaProtocol.decode(payload(quality = 1))?.levelPercent)
        assertNull(MopekaProtocol.decode(payload(rawLevel = 0))?.levelPercent)
        assertEquals(33, MopekaProtocol.decode(payload(quality = 2))?.levelPercent)
    }

    @Test
    fun `tracks assignments quality outages and stale deadlines independently`() {
        val tracker = PropaneTracker(listOf(TankConfig(1, "A"), TankConfig(2, "B")))
        val good = MopekaProtocol.decode(payload())!!
        val poor = MopekaProtocol.decode(payload(quality = 1))!!
        tracker.receive("A", good, 1_000)
        tracker.receive("B", poor, 2_000)
        assertEquals("live", tracker.snapshot(1, "scanning", 3_000).status)
        assertEquals("unreliable", tracker.snapshot(2, "scanning", 3_000).status)
        assertNull(tracker.snapshot(2, "scanning", 3_000).levelPercent)
        assertEquals("live", tracker.snapshot(1, "sleeping", 1_861_000).status)
        assertEquals("stale", tracker.snapshot(1, "sleeping", 1_861_001).status)
        assertEquals(33, tracker.snapshot(1, "bluetooth_off", 3_000).levelPercent)
        assertThrows(IllegalArgumentException::class.java) {
            tracker.replace(listOf(TankConfig(1, "A"), TankConfig(2, "A")))
        }
        tracker.replace(listOf(TankConfig(1), TankConfig(2, "B"), TankConfig(3, "C")))
        assertEquals("not_configured", tracker.snapshot(1, "scanning", 3_000).status)
        assertEquals("unreliable", tracker.snapshot(2, "scanning", 3_000).status)
        tracker.replace(listOf(TankConfig(2, "A"), TankConfig(3, "C")))
        assertEquals("waiting", tracker.snapshot(2, "scanning", 3_000).status)
        assertThrows(IllegalArgumentException::class.java) { tracker.snapshot(1, "scanning", 3_000) }
        tracker.replace(emptyList())
        assertEquals(emptyList<TankConfig>(), tracker.configurations())
    }

    @Test
    fun `supports many tanks and rejects duplicate identities`() {
        val tanks = (1L..100L).map { TankConfig(it, "sensor-$it") }
        val tracker = PropaneTracker(tanks)
        val good = MopekaProtocol.decode(payload())!!
        tracker.receive("sensor-100", good, 1_000)
        assertEquals(33, tracker.snapshot(100, "scanning", 1_000).levelPercent)
        assertEquals("waiting", tracker.snapshot(99, "scanning", 1_000).status)
        assertThrows(IllegalArgumentException::class.java) {
            tracker.replace(tanks + TankConfig(100, "another"))
        }
        assertEquals(100, tracker.configurations().size)
    }
}
