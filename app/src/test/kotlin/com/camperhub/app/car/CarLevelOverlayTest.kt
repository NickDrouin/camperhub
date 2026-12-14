package com.camperhub.app.car

import com.camperhub.app.ble.LevelProtocol
import com.camperhub.app.car.CarLevelOverlay.Height.HIGH
import com.camperhub.app.car.CarLevelOverlay.Height.LOW
import com.camperhub.app.car.CarLevelOverlay.Height.NEUTRAL
import com.camperhub.app.car.CarLevelOverlay.Position
import com.camperhub.app.state.LevellingEngine.LevelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLevelOverlayTest {
    private fun overlay(pitch: Double, roll: Double, threshold: Double = 0.2) =
        CarLevelOverlay.from(LevelProtocol.Reading(LevelState.OUT_OF_LEVEL, pitch, roll, threshold))

    @Test
    fun diagonalAndSingleAxisMatchCompanionQuadrants() {
        assertEquals(CarLevelOverlay(HIGH, NEUTRAL, NEUTRAL, LOW, LevelState.OUT_OF_LEVEL), overlay(1.0, 1.0))
        assertEquals(CarLevelOverlay(NEUTRAL, HIGH, LOW, NEUTRAL, LevelState.OUT_OF_LEVEL), overlay(1.0, -1.0))
        assertEquals(CarLevelOverlay(NEUTRAL, LOW, HIGH, NEUTRAL, LevelState.OUT_OF_LEVEL), overlay(-1.0, 1.0))
        assertEquals(CarLevelOverlay(LOW, NEUTRAL, NEUTRAL, HIGH, LevelState.OUT_OF_LEVEL), overlay(-1.0, -1.0))
        assertEquals(CarLevelOverlay(HIGH, HIGH, LOW, LOW, LevelState.OUT_OF_LEVEL), overlay(0.5, 0.2))
        assertEquals(CarLevelOverlay(HIGH, LOW, HIGH, LOW, LevelState.OUT_OF_LEVEL), overlay(0.0, 0.5))
    }

    @Test
    fun thresholdAndUnavailableReadingsDoNotInventHighlights() {
        assertEquals(CarLevelOverlay(NEUTRAL, NEUTRAL, NEUTRAL, NEUTRAL, LevelState.OUT_OF_LEVEL), overlay(-0.2, 0.2))
        assertNull(CarLevelOverlay.from(LevelProtocol.Reading(LevelState.SENSOR_ERROR, 1.0, 1.0, 0.2)))
        assertNull(CarLevelOverlay.from(LevelProtocol.Reading(LevelState.ACCEPTABLE, null, 1.0, 0.2)))
        assertNull(overlay(Double.NaN, 0.0))
        assertNull(overlay(0.0, 0.0, -0.2))
    }

    @Test
    fun guidanceMatchesHighlightedCorners() {
        val diagonal = checkNotNull(overlay(1.0, -1.0))
        assertEquals(Position.FRONT_RIGHT, diagonal.position(HIGH))
        assertEquals(Position.REAR_LEFT, diagonal.position(LOW))
        val front = checkNotNull(overlay(1.0, 0.0))
        assertEquals(Position.FRONT, front.position(HIGH))
        assertEquals(Position.REAR, front.position(LOW))
        assertNull(checkNotNull(overlay(0.0, 0.0)).position(HIGH))
    }
}
