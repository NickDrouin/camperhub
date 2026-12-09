package com.camperhub.app.state

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class LevellingEngine(context: Context) : SensorEventListener {
    enum class LevelState {
        SENSOR_UNAVAILABLE,
        SENSOR_ERROR,
        CALCULATING,
        NEEDS_MOUNT_SETUP,
        MOUNT_SETUP_IN_PROGRESS,
        MOUNT_SETUP_INTERRUPTED,
        NEEDS_LEVEL_CALIBRATION,
        PERFECT,
        ACCEPTABLE,
        OUT_OF_LEVEL
    }

    data class Reading(
        val state: LevelState,
        val pitch: Double? = null,
        val roll: Double? = null
    )

    data class Thresholds(val perfect: Double, val acceptable: Double)

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val prefs = context.getSharedPreferences("camperhub_calibration", Context.MODE_PRIVATE)
    private val filter = GravityFilter()
    private val _reading = MutableStateFlow(Reading(LevelState.CALCULATING))
    val reading: StateFlow<Reading> = _reading

    private var mount = loadRotation()
    private var levelGravity = loadLevelGravity()
    @Volatile private var thresholds = loadThresholds()
    private var currentRotation: Rotation? = null
    private var referenceRotation: Rotation? = null
    private var mountSetupInterrupted = false
    private var currentGravity: Vector3? = null
    private var running = false
    private var rotationSensorActive = false
    private var lastSensorTimestamp: Long? = null
    private var startedAtNanos = 0L

    val configuredThresholds: Thresholds
        get() = Thresholds(thresholds.perfect, thresholds.acceptable)

    fun start() {
        if (running) return
        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        rotationSensorActive = rotationSensor != null &&
            sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME)
        if (!rotationSensorActive) {
            val gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            running = gravitySensor != null &&
                sensorManager.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_GAME)
        } else {
            running = true
        }
        if (!running) {
            Log.e(TAG, "No usable game rotation vector or gravity sensor")
            _reading.value = Reading(LevelState.SENSOR_UNAVAILABLE)
        } else {
            startedAtNanos = SystemClock.elapsedRealtimeNanos()
            _reading.value = Reading(LevelState.CALCULATING)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        running = false
        rotationSensorActive = false
        referenceRotation = null
        mountSetupInterrupted = false
        currentRotation = null
        currentGravity = null
        lastSensorTimestamp = null
        filter.reset()
        _reading.value = Reading(LevelState.CALCULATING)
    }

    override fun onSensorChanged(event: SensorEvent) {
        try {
            val phoneGravity = when (event.sensor.type) {
                Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    val quaternion = FloatArray(4)
                    SensorManager.getQuaternionFromVector(quaternion, event.values)
                    val rotation = Rotation(
                        quaternion[0].toDouble(), quaternion[1].toDouble(),
                        quaternion[2].toDouble(), quaternion[3].toDouble()
                    ).unit()
                    currentRotation = rotation
                    rotation.inverse().rotate(LevellingMath.up)
                }
                Sensor.TYPE_GRAVITY -> Vector3(
                    event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble()
                ).unit()
                else -> return
            }
            val previousTimestamp = lastSensorTimestamp
            if (referenceRotation != null && previousTimestamp != null &&
                event.timestamp - previousTimestamp > SENSOR_TIMEOUT_NANOS) {
                referenceRotation = null
                mountSetupInterrupted = true
                Log.e(TAG, "Mount setup interrupted by a gap in sensor readings")
            }
            lastSensorTimestamp = event.timestamp
            val mountRotation = mount
            if (referenceRotation != null) {
                _reading.value = Reading(LevelState.MOUNT_SETUP_IN_PROGRESS)
            } else if (mountSetupInterrupted) {
                _reading.value = Reading(LevelState.MOUNT_SETUP_INTERRUPTED)
            } else if (mountRotation == null) {
                _reading.value = Reading(LevelState.NEEDS_MOUNT_SETUP)
            } else {
                val gravity = filter.update(mountRotation.rotate(phoneGravity), event.timestamp)
                currentGravity = gravity
                val level = levelGravity
                if (level == null) {
                    _reading.value = Reading(LevelState.NEEDS_LEVEL_CALIBRATION)
                } else {
                    val angles = LevellingMath.angles(gravity, level)
                    _reading.value = Reading(thresholds.classify(angles), angles.pitch, angles.roll)
                }
            }
        } catch (error: IllegalArgumentException) {
            Log.e(TAG, "Invalid sensor sample", error)
            if (referenceRotation != null) {
                referenceRotation = null
                mountSetupInterrupted = true
            }
            currentRotation = null
            currentGravity = null
            filter.reset()
            _reading.value = Reading(
                if (mountSetupInterrupted) LevelState.MOUNT_SETUP_INTERRUPTED else LevelState.SENSOR_ERROR
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
            Log.w(TAG, "Sensor accuracy is unreliable")
        }
    }

    // At the reference position the screen faces up and the top points toward the camper front.
    fun beginMountSetup() {
        check(running && rotationSensorActive) { "Mount setup requires the game rotation vector sensor" }
        check(referenceRotation == null) { "Mount setup is already in progress" }
        checkSensorFresh()
        referenceRotation = checkNotNull(currentRotation) { "Wait for a rotation sensor reading" }
        mountSetupInterrupted = false
        currentGravity = null
        filter.reset()
        _reading.value = Reading(LevelState.MOUNT_SETUP_IN_PROGRESS)
    }

    fun finishMountSetup() {
        val reference = checkNotNull(referenceRotation) { "Mount setup has not been started" }
        checkSensorFresh()
        val rotation = checkNotNull(currentRotation) { "Wait for a rotation sensor reading" }
        val newMount = LevellingMath.mountRotation(reference, rotation)
        val editor = prefs.edit()
            .putFloat("mount_w", newMount.w.toFloat())
            .putFloat("mount_x", newMount.x.toFloat())
            .putFloat("mount_y", newMount.y.toFloat())
            .putFloat("mount_z", newMount.z.toFloat())
            .remove("level_x").remove("level_y").remove("level_z")
        check(editor.commit()) { "Could not save mount orientation" }
        mount = newMount
        levelGravity = null
        referenceRotation = null
        currentGravity = null
        filter.reset()
        _reading.value = Reading(LevelState.CALCULATING)
    }

    fun calibrateToLevel() {
        check(referenceRotation == null) { "Finish mount setup before calibrating" }
        checkSensorFresh()
        val gravity = checkNotNull(currentGravity) { "Wait for a gravity reading" }
        val saved = prefs.edit()
            .putFloat("level_x", gravity.x.toFloat())
            .putFloat("level_y", gravity.y.toFloat())
            .putFloat("level_z", gravity.z.toFloat())
            .commit()
        check(saved) { "Could not save level calibration" }
        levelGravity = gravity
        val angles = LevellingMath.angles(gravity, gravity)
        _reading.value = Reading(thresholds.classify(angles), angles.pitch, angles.roll)
    }

    fun cancelMountSetup() {
        check(referenceRotation != null || mountSetupInterrupted) { "Mount setup has not been started" }
        referenceRotation = null
        mountSetupInterrupted = false
        currentGravity = null
        filter.reset()
        _reading.value = Reading(LevelState.CALCULATING)
    }

    fun checkSensorTimeout() {
        if (!running) return
        val last = lastSensorTimestamp ?: startedAtNanos
        if (SystemClock.elapsedRealtimeNanos() - last > SENSOR_TIMEOUT_NANOS) {
            if (_reading.value.state != LevelState.SENSOR_ERROR &&
                _reading.value.state != LevelState.MOUNT_SETUP_INTERRUPTED) {
                Log.e(TAG, "Sensor readings timed out")
            }
            if (referenceRotation != null) {
                referenceRotation = null
                mountSetupInterrupted = true
            }
            currentRotation = null
            currentGravity = null
            filter.reset()
            _reading.value = Reading(
                if (mountSetupInterrupted) LevelState.MOUNT_SETUP_INTERRUPTED else LevelState.SENSOR_ERROR
            )
        }
    }

    private fun checkSensorFresh() {
        val timestamp = lastSensorTimestamp
        check(running && timestamp != null &&
            SystemClock.elapsedRealtimeNanos() - timestamp <= SENSOR_TIMEOUT_NANOS
        ) { "Sensor reading is unavailable or stale" }
    }

    fun setThresholds(perfect: Double, acceptable: Double) {
        val newThresholds = LevelThresholds(perfect, acceptable)
        val saved = prefs.edit()
            .putLong("perfect_threshold_bits", perfect.toBits())
            .putLong("acceptable_threshold_bits", acceptable.toBits())
            .commit()
        check(saved) { "Could not save level thresholds" }
        thresholds = newThresholds
        val current = _reading.value
        if (current.pitch != null && current.roll != null) {
            val angles = LevelAngles(current.pitch, current.roll)
            _reading.value = current.copy(state = thresholds.classify(angles))
        }
    }

    private fun loadRotation(): Rotation? {
        val keys = listOf("mount_w", "mount_x", "mount_y", "mount_z")
        if (keys.none(prefs::contains)) return null
        return loadSaved("mount orientation", keys) {
            Rotation(
                prefs.getFloat(keys[0], 0f).toDouble(), prefs.getFloat(keys[1], 0f).toDouble(),
                prefs.getFloat(keys[2], 0f).toDouble(), prefs.getFloat(keys[3], 0f).toDouble()
            ).unit()
        }
    }

    private fun loadLevelGravity(): Vector3? {
        val keys = listOf("level_x", "level_y", "level_z")
        if (keys.none(prefs::contains)) return null
        return loadSaved("level calibration", keys) {
            Vector3(
                prefs.getFloat(keys[0], 0f).toDouble(), prefs.getFloat(keys[1], 0f).toDouble(),
                prefs.getFloat(keys[2], 0f).toDouble()
            ).unit()
        }
    }

    private fun loadThresholds(): LevelThresholds {
        val perfect = Double.fromBits(prefs.getLong("perfect_threshold_bits", 0.2.toBits()))
        val acceptable = Double.fromBits(prefs.getLong("acceptable_threshold_bits", 0.5.toBits()))
        return LevelThresholds(perfect, acceptable)
    }

    private fun <T> loadSaved(label: String, keys: List<String>, read: () -> T): T {
        check(keys.all(prefs::contains)) { "Incomplete saved $label" }
        return read()
    }

    companion object {
        private const val TAG = "LevellingEngine"
        private const val SENSOR_TIMEOUT_NANOS = 2_000_000_000L
    }
}
