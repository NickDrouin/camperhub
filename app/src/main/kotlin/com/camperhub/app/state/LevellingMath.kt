package com.camperhub.app.state

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sqrt

internal data class Vector3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vector3) = Vector3(x + other.x, y + other.y, z + other.z)
    operator fun times(scale: Double) = Vector3(x * scale, y * scale, z * scale)
    fun dot(other: Vector3) = x * other.x + y * other.y + z * other.z
    fun cross(other: Vector3) = Vector3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x
    )
    fun unit(): Vector3 {
        val length = sqrt(dot(this))
        require(length.isFinite() && length > 1e-9) { "Invalid sensor vector" }
        return this * (1.0 / length)
    }
}

internal data class Rotation(val w: Double, val x: Double, val y: Double, val z: Double) {
    fun unit(): Rotation {
        val length = sqrt(w * w + x * x + y * y + z * z)
        require(length.isFinite() && length > 1e-9) { "Invalid sensor rotation" }
        return Rotation(w / length, x / length, y / length, z / length)
    }

    fun inverse() = Rotation(w, -x, -y, -z)

    operator fun times(other: Rotation) = Rotation(
        w * other.w - x * other.x - y * other.y - z * other.z,
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w
    )

    fun rotate(vector: Vector3): Vector3 {
        val axis = Vector3(x, y, z)
        val cross = axis.cross(vector) * 2.0
        return vector + cross * w + axis.cross(cross)
    }

    companion object {
        fun between(from: Vector3, to: Vector3): Rotation {
            val a = from.unit()
            val b = to.unit()
            val dot = a.dot(b).coerceIn(-1.0, 1.0)
            if (dot < -0.999999) {
                val perpendicular = if (abs(a.x) < 0.9) Vector3(1.0, 0.0, 0.0) else Vector3(0.0, 1.0, 0.0)
                val axis = a.cross(perpendicular).unit()
                return Rotation(0.0, axis.x, axis.y, axis.z)
            }
            val axis = a.cross(b)
            return Rotation(1.0 + dot, axis.x, axis.y, axis.z).unit()
        }
    }
}

internal data class LevelAngles(val pitch: Double, val roll: Double)

internal data class LevelThresholds(val perfect: Double, val acceptable: Double) {
    init {
        require(perfect.isFinite() && acceptable.isFinite() && perfect >= 0.0 && acceptable >= perfect) {
            "Thresholds must be finite, non-negative, and ordered"
        }
    }

    fun classify(angles: LevelAngles): LevellingEngine.LevelState {
        val largest = maxOf(abs(angles.pitch), abs(angles.roll))
        return when {
            largest <= perfect -> LevellingEngine.LevelState.PERFECT
            largest <= acceptable -> LevellingEngine.LevelState.ACCEPTABLE
            else -> LevellingEngine.LevelState.OUT_OF_LEVEL
        }
    }
}

internal object LevellingMath {
    val up = Vector3(0.0, 0.0, 1.0)

    fun mountRotation(reference: Rotation, mounted: Rotation): Rotation =
        (reference.unit().inverse() * mounted.unit()).unit()

    fun angles(gravity: Vector3, levelGravity: Vector3): LevelAngles {
        val corrected = Rotation.between(levelGravity, up).rotate(gravity.unit())
        return LevelAngles(
            Math.toDegrees(asin(corrected.y.coerceIn(-1.0, 1.0))),
            Math.toDegrees(atan2(-corrected.x, corrected.z))
        )
    }
}

internal class GravityFilter(private val timeConstantSeconds: Double = 0.15) {
    private var value: Vector3? = null
    private var timestampNanos: Long? = null

    fun update(sample: Vector3, timestamp: Long): Vector3 {
        val normalized = sample.unit()
        val previous = value
        val previousTimestamp = timestampNanos
        require(previousTimestamp == null || timestamp > previousTimestamp) { "Sensor timestamps must increase" }
        val filtered = if (previous == null || previousTimestamp == null) {
            normalized
        } else {
            val seconds = (timestamp - previousTimestamp) / 1_000_000_000.0
            val alpha = 1.0 - exp(-seconds / timeConstantSeconds)
            (previous * (1.0 - alpha) + normalized * alpha).unit()
        }
        value = filtered
        timestampNanos = timestamp
        return filtered
    }

    fun reset() {
        value = null
        timestampNanos = null
    }
}
