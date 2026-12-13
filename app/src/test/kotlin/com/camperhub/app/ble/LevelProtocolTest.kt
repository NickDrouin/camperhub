package com.camperhub.app.ble

import com.camperhub.app.state.LevellingEngine.LevelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class LevelProtocolTest {
    @Test
    fun roundTripsStatesValuesAndMissingAnglesInOnePage() {
        for (state in LevelState.entries) {
            val reading = LevelProtocol.Reading(state, -179.999, 0.0, 0.123456789)
            val packet = LevelProtocol.encode(reading)
            assertTrue(packet.size <= 20)
            val decoded = LevelProtocol.decode(packet)
            assertEquals(state, decoded.state)
            assertEquals(-179.999, decoded.pitch!!, 0.00002)
            assertEquals(0.0, decoded.roll!!, 0.0)
            assertEquals(reading.perfectThreshold, decoded.perfectThreshold, 0.0)
        }
        val missing = LevelProtocol.decode(LevelProtocol.encode(
            LevelProtocol.Reading(LevelState.SENSOR_ERROR, null, null, 0.2)
        ))
        assertNull(missing.pitch)
        assertNull(missing.roll)
    }

    @Test
    fun rejectsMalformedPacketsAndInvalidValues() {
        val good = LevelProtocol.encode(LevelProtocol.Reading(LevelState.PERFECT, 0.0, 0.0, 0.2))
        val badVersion = good.clone().apply { this[0] = 2 }
        val badState = good.clone().apply { this[1] = 99 }
        val infiniteAngle = good.clone().apply { ByteBuffer.wrap(this).putFloat(2, Float.POSITIVE_INFINITY) }
        val missingAngle = good.clone().apply { ByteBuffer.wrap(this).putFloat(2, Float.NaN) }
        val invalidThreshold = good.clone().apply { ByteBuffer.wrap(this).putDouble(10, -1.0) }
        for (packet in listOf(good.copyOf(17), badVersion, badState, infiniteAngle, missingAngle, invalidThreshold)) {
            assertThrows(IllegalArgumentException::class.java) { LevelProtocol.decode(packet) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            LevelProtocol.encode(LevelProtocol.Reading(LevelState.PERFECT, Double.NaN, 0.0, 0.2))
        }
    }
}
