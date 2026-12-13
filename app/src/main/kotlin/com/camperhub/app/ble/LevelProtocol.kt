package com.camperhub.app.ble

import com.camperhub.app.state.LevellingEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

object LevelProtocol {
    val CHARACTERISTIC_UUID: UUID = UUID.fromString("b56f3d74-e3f1-47ac-9255-6dca5d8a5470")
    const val VERSION = 1
    const val SIZE = 18

    data class Reading(
        val state: LevellingEngine.LevelState,
        val pitch: Double?,
        val roll: Double?,
        val perfectThreshold: Double
    )

    fun encode(reading: Reading): ByteArray {
        require(reading.perfectThreshold.isFinite() && reading.perfectThreshold >= 0) { "Invalid threshold" }
        require(!isLevelState(reading.state) || (reading.pitch != null && reading.roll != null)) {
            "Level state requires both angles"
        }
        fun angle(value: Double?): Float {
            if (value == null) return Float.NaN
            require(value.isFinite() && value in -180.0..180.0) { "Invalid angle" }
            return value.toFloat()
        }
        return ByteBuffer.allocate(SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(VERSION.toByte()).put(code(reading.state).toByte())
            .putFloat(angle(reading.pitch)).putFloat(angle(reading.roll))
            .putDouble(reading.perfectThreshold).array()
    }

    fun decode(bytes: ByteArray): Reading {
        require(bytes.size == SIZE) { "Invalid levelling packet size" }
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(input.get().toInt() == VERSION) { "Unsupported levelling protocol" }
        val state = state(input.get().toInt() and 0xff)
        fun angle(): Double? {
            val value = input.float
            if (value.isNaN()) return null
            require(value.isFinite() && value in -180f..180f) { "Invalid angle" }
            return value.toDouble()
        }
        val pitch = angle()
        val roll = angle()
        require(!isLevelState(state) || (pitch != null && roll != null)) { "Level state requires both angles" }
        val threshold = input.double
        require(threshold.isFinite() && threshold >= 0) { "Invalid threshold" }
        return Reading(state, pitch, roll, threshold)
    }

    private fun isLevelState(state: LevellingEngine.LevelState): Boolean =
        state == LevellingEngine.LevelState.PERFECT ||
            state == LevellingEngine.LevelState.ACCEPTABLE ||
            state == LevellingEngine.LevelState.OUT_OF_LEVEL

    private fun code(state: LevellingEngine.LevelState): Int = when (state) {
        LevellingEngine.LevelState.SENSOR_UNAVAILABLE -> 0
        LevellingEngine.LevelState.SENSOR_ERROR -> 1
        LevellingEngine.LevelState.CALCULATING -> 2
        LevellingEngine.LevelState.NEEDS_MOUNT_SETUP -> 3
        LevellingEngine.LevelState.MOUNT_SETUP_IN_PROGRESS -> 4
        LevellingEngine.LevelState.MOUNT_SETUP_INTERRUPTED -> 5
        LevellingEngine.LevelState.NEEDS_LEVEL_CALIBRATION -> 6
        LevellingEngine.LevelState.PERFECT -> 7
        LevellingEngine.LevelState.ACCEPTABLE -> 8
        LevellingEngine.LevelState.OUT_OF_LEVEL -> 9
    }

    private fun state(code: Int): LevellingEngine.LevelState = when (code) {
        0 -> LevellingEngine.LevelState.SENSOR_UNAVAILABLE
        1 -> LevellingEngine.LevelState.SENSOR_ERROR
        2 -> LevellingEngine.LevelState.CALCULATING
        3 -> LevellingEngine.LevelState.NEEDS_MOUNT_SETUP
        4 -> LevellingEngine.LevelState.MOUNT_SETUP_IN_PROGRESS
        5 -> LevellingEngine.LevelState.MOUNT_SETUP_INTERRUPTED
        6 -> LevellingEngine.LevelState.NEEDS_LEVEL_CALIBRATION
        7 -> LevellingEngine.LevelState.PERFECT
        8 -> LevellingEngine.LevelState.ACCEPTABLE
        9 -> LevellingEngine.LevelState.OUT_OF_LEVEL
        else -> throw IllegalArgumentException("Invalid levelling state")
    }
}
