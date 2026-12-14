package com.camperhub.app.car

import com.camperhub.app.ble.LevelProtocol
import com.camperhub.app.state.LevellingEngine.LevelState
import kotlin.math.abs

internal data class CarLevelOverlay(
    val frontLeft: Height,
    val frontRight: Height,
    val rearLeft: Height,
    val rearRight: Height,
    val severity: LevelState
) {
    enum class Height { HIGH, LOW, NEUTRAL }
    enum class Position { FRONT, REAR, LEFT, RIGHT, FRONT_LEFT, FRONT_RIGHT, REAR_LEFT, REAR_RIGHT }

    fun position(height: Height): Position? {
        require(height != Height.NEUTRAL)
        return when (listOf(frontLeft, frontRight, rearLeft, rearRight).map { it == height }) {
            listOf(true, true, false, false) -> Position.FRONT
            listOf(false, false, true, true) -> Position.REAR
            listOf(true, false, true, false) -> Position.LEFT
            listOf(false, true, false, true) -> Position.RIGHT
            listOf(true, false, false, false) -> Position.FRONT_LEFT
            listOf(false, true, false, false) -> Position.FRONT_RIGHT
            listOf(false, false, true, false) -> Position.REAR_LEFT
            listOf(false, false, false, true) -> Position.REAR_RIGHT
            else -> null
        }
    }

    companion object {
        fun from(reading: LevelProtocol.Reading?): CarLevelOverlay? {
            if (reading == null || reading.state !in setOf(
                    LevelState.PERFECT, LevelState.ACCEPTABLE, LevelState.OUT_OF_LEVEL
                )) return null
            val pitch = reading.pitch ?: return null
            val roll = reading.roll ?: return null
            val threshold = reading.perfectThreshold
            if (!pitch.isFinite() || !roll.isFinite() || !threshold.isFinite() || threshold < 0) return null

            val front = if (abs(pitch) > threshold) if (pitch > 0) 1 else -1 else 0
            val left = if (abs(roll) > threshold) if (roll > 0) 1 else -1 else 0
            fun height(pitchSide: Int, rollSide: Int): Height {
                val value = if (pitchSide != 0 && rollSide != 0 && pitchSide != rollSide) 0
                    else pitchSide + rollSide
                return when {
                    value > 0 -> Height.HIGH
                    value < 0 -> Height.LOW
                    else -> Height.NEUTRAL
                }
            }
            return CarLevelOverlay(
                height(front, left), height(front, -left),
                height(-front, left), height(-front, -left), reading.state
            )
        }
    }
}
