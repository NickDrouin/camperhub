package com.camperhub.app.car

import com.camperhub.app.ble.LevelProtocol
import com.camperhub.app.ble.StatusReceiver
import com.camperhub.app.state.LevellingEngine.LevelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLevelPresentationTest {
    private val device = StatusReceiver.Device("test", null, -40)
    private val reading = LevelProtocol.Reading(LevelState.PERFECT, 0.0, -1.2, 0.2)
    private val connected = StatusReceiver.State(
        connection = StatusReceiver.Connection.CONNECTED,
        device = device,
        reading = reading,
        snapshotStartedAtElapsedMillis = 100,
        freshness = StatusReceiver.Freshness.FRESH
    )

    @Test
    fun hostModeHidesOldCompanionReading() {
        val result = CarLevelPresentation.from(false, connected, 100)
        assertEquals(CarLevelPresentation.Connection.HOST_MODE, result.connection)
        assertEquals("--", result.pitch)
        assertNull(result.level)
        assertNull(result.overlay)
    }

    @Test
    fun setupAndPermissionStatesAreExplicit() {
        assertEquals(CarLevelPresentation.Connection.SELECT_HOST,
            CarLevelPresentation.from(true, StatusReceiver.State(), 100).connection)
        assertEquals(CarLevelPresentation.Connection.PERMISSION,
            CarLevelPresentation.from(true, StatusReceiver.State(error = StatusReceiver.Error.PERMISSION_REQUIRED), 100).connection)
        assertEquals(CarLevelPresentation.Connection.BLUETOOTH_UNAVAILABLE,
            CarLevelPresentation.from(true, StatusReceiver.State(error = StatusReceiver.Error.BLUETOOTH_UNAVAILABLE), 100).connection)
    }

    @Test
    fun freshReadingIncludesRealZeroAndLevelState() {
        val result = CarLevelPresentation.from(true, connected, 3_099)
        assertEquals("0.0°", result.pitch)
        assertEquals("-1.2°", result.roll)
        assertEquals(LevelState.PERFECT, result.level)
        assertEquals(CarLevelPresentation.Connection.CONNECTED, result.connection)
        assertFalse(result.outdated)
    }

    @Test
    fun expiredFutureAndDisconnectedReadingsRemainVisibleButOutdated() {
        for ((state, now) in listOf(
            connected to 3_100L,
            connected to 99L,
            connected.copy(connection = StatusReceiver.Connection.DISCONNECTED) to 100L,
            connected.copy(freshness = StatusReceiver.Freshness.STALE) to 100L
        )) {
            val result = CarLevelPresentation.from(true, state, now)
            assertEquals("0.0°", result.pitch)
            assertTrue(result.outdated)
            assertNull(result.level)
            assertNull(result.overlay)
        }
        assertEquals(CarLevelPresentation.Connection.DISCONNECTED,
            CarLevelPresentation.from(true, connected.copy(connection = StatusReceiver.Connection.DISCONNECTED), 100).connection)
    }

    @Test
    fun unavailableAnglesAreNotZero() {
        val state = connected.copy(reading = LevelProtocol.Reading(LevelState.SENSOR_UNAVAILABLE, null, null, 0.2))
        val result = CarLevelPresentation.from(true, state, 100)
        assertEquals("--", result.pitch)
        assertEquals("--", result.roll)
        assertEquals(LevelState.SENSOR_UNAVAILABLE, result.level)
        assertNull(result.overlay)
    }
}
