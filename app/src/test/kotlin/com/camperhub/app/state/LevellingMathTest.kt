package com.camperhub.app.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LevellingMathTest {
    private fun rotation(axis: Vector3, degrees: Double): Rotation {
        val unit = axis.unit()
        val halfAngle = Math.toRadians(degrees) / 2.0
        return Rotation(cos(halfAngle), unit.x * sin(halfAngle), unit.y * sin(halfAngle), unit.z * sin(halfAngle))
    }

    private fun assertVector(expected: Vector3, actual: Vector3) {
        assertEquals(expected.x, actual.x, 1e-8)
        assertEquals(expected.y, actual.y, 1e-8)
        assertEquals(expected.z, actual.z, 1e-8)
    }

    @Test
    fun `relative rotation recovers arbitrary mounting independently of initial heading`() {
        val reference = rotation(Vector3(0.0, 0.0, 1.0), 123.0) *
            rotation(Vector3(1.0, 0.0, 0.0), 8.0)
        val mount = rotation(Vector3(1.0, 2.0, -3.0), 127.0)
        val recovered = LevellingMath.mountRotation(reference, reference * mount)
        val camperGravity = Vector3(0.1, 0.2, 0.97).unit()
        val phoneGravity = mount.inverse().rotate(camperGravity)

        assertVector(camperGravity, recovered.rotate(phoneGravity))
    }

    @Test
    fun `pitch and roll follow camper sign convention`() {
        val pitch = Math.toRadians(7.0)
        val roll = Math.toRadians(11.0)
        val noseHigh = LevellingMath.angles(Vector3(0.0, sin(pitch), cos(pitch)), LevellingMath.up)
        val rightLow = LevellingMath.angles(Vector3(-sin(roll), 0.0, cos(roll)), LevellingMath.up)
        assertEquals(7.0, noseHigh.pitch, 1e-8)
        assertEquals(0.0, noseHigh.roll, 1e-8)
        assertEquals(0.0, rightLow.pitch, 1e-8)
        assertEquals(11.0, rightLow.roll, 1e-8)
        assertEquals(-7.0, LevellingMath.angles(Vector3(0.0, -sin(pitch), cos(pitch)), LevellingMath.up).pitch, 1e-8)
        assertEquals(-11.0, LevellingMath.angles(Vector3(sin(roll), 0.0, cos(roll)), LevellingMath.up).roll, 1e-8)
    }

    @Test
    fun `calibration removes level offset and preserves relative tilt`() {
        val reference = Vector3(0.1, -0.2, 1.0).unit()
        val levelCorrection = Rotation.between(reference, LevellingMath.up)
        val target = Vector3(0.0, sin(Math.toRadians(4.0)), cos(Math.toRadians(4.0)))
        val tilted = levelCorrection.inverse().rotate(target)

        assertEquals(0.0, LevellingMath.angles(reference, reference).pitch, 1e-8)
        assertEquals(0.0, LevellingMath.angles(reference, reference).roll, 1e-8)
        assertEquals(4.0, LevellingMath.angles(tilted, reference).pitch, 1e-8)
        assertVector(LevellingMath.up, Rotation.between(Vector3(0.0, 0.0, -1.0), LevellingMath.up).rotate(Vector3(0.0, 0.0, -1.0)))
    }

    @Test
    fun `threshold boundaries include both axes and are configurable`() {
        val thresholds = LevelThresholds(0.2, 0.5)
        assertEquals(LevellingEngine.LevelState.PERFECT, thresholds.classify(LevelAngles(0.2, -0.2)))
        assertEquals(LevellingEngine.LevelState.ACCEPTABLE, thresholds.classify(LevelAngles(0.5, 0.0)))
        assertEquals(LevellingEngine.LevelState.OUT_OF_LEVEL, thresholds.classify(LevelAngles(0.0, -0.50001)))
        assertEquals(LevellingEngine.LevelState.PERFECT, LevelThresholds(1.0, 2.0).classify(LevelAngles(0.9, 0.0)))
        assertThrows(IllegalArgumentException::class.java) { LevelThresholds(0.5, 0.2) }
        assertThrows(IllegalArgumentException::class.java) { LevelThresholds(Double.NaN, 0.5) }
    }

    @Test
    fun `filter initializes without bias and responds within one second`() {
        val filter = GravityFilter()
        val first = Vector3(0.0, 0.0, 1.0)
        val change = Vector3(0.0, sin(Math.toRadians(10.0)), cos(Math.toRadians(10.0)))
        assertVector(first, filter.update(first, 1_000_000_000))
        var result = first
        for (i in 1..30) {
            result = filter.update(change, 1_000_000_000L + i * 20_000_000L)
        }
        assertEquals(10.0, LevellingMath.angles(result, first).pitch, 0.2)
        assertThrows(IllegalArgumentException::class.java) { filter.update(change, 1_600_000_000L) }
        assertThrows(IllegalArgumentException::class.java) { filter.update(Vector3(0.0, 0.0, 0.0), 1_620_000_000L) }
    }

    @Test
    fun `filter reduces alternating sensor jitter`() {
        val filter = GravityFilter()
        val angle = Math.toRadians(1.0)
        filter.update(LevellingMath.up, 1_000_000_000L)
        var result = LevellingMath.up
        for (i in 1..100) {
            val direction = if (i % 2 == 0) 1.0 else -1.0
            result = filter.update(
                Vector3(0.0, direction * sin(angle), cos(angle)),
                1_000_000_000L + i * 20_000_000L
            )
        }
        assertEquals(0.0, LevellingMath.angles(result, LevellingMath.up).pitch, 0.1)
    }
}
