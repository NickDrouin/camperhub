package com.camperhub.app.state

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LevellingEngineDeviceTest {
    @Test
    fun modulePublishesSensorTimeoutAndRecoversAfterRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val sensorManager = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val testPreferences = "module_test_${System.nanoTime()}"
        val isolatedContext = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(testPreferences, mode)
        }
        val engine = LevellingEngine(isolatedContext)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val hub = TelemetryHub(LevellingModule(engine, scope))
        try {
            instrumentation.runOnMainSync { hub.start() }
            awaitState(engine, setOf(LevellingEngine.LevelState.NEEDS_MOUNT_SETUP))
            instrumentation.runOnMainSync { sensorManager.unregisterListener(engine) }
            awaitState(engine, setOf(LevellingEngine.LevelState.SENSOR_ERROR))
            assertEquals(LevellingEngine.LevelState.SENSOR_ERROR, hub.snapshot()[TelemetryHub.LEVELLING]?.state)
            instrumentation.runOnMainSync {
                hub.stop()
                hub.start()
            }
            awaitState(engine, setOf(LevellingEngine.LevelState.NEEDS_MOUNT_SETUP))
            assertEquals(LevellingEngine.LevelState.NEEDS_MOUNT_SETUP, hub.snapshot()[TelemetryHub.LEVELLING]?.state)
        } finally {
            instrumentation.runOnMainSync {
                hub.stop()
                scope.cancel()
            }
            assertTrue(app.deleteSharedPreferences(testPreferences))
        }
    }

    @Test
    fun mountAndLevelCalibrationSurviveEngineRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val sensorManager = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        assertNotNull("Game rotation vector sensor is required for mount setup", sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR))
        val testPreferences = "sensor_test_${System.nanoTime()}"
        val isolatedContext = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(testPreferences, mode)
        }
        val engine = LevellingEngine(isolatedContext)
        var restarted: LevellingEngine? = null
        try {
            instrumentation.runOnMainSync { engine.start() }
            awaitState(engine, setOf(LevellingEngine.LevelState.NEEDS_MOUNT_SETUP))
            instrumentation.runOnMainSync {
                engine.beginMountSetup()
                engine.cancelMountSetup()
            }
            awaitState(engine, setOf(LevellingEngine.LevelState.NEEDS_MOUNT_SETUP))
            instrumentation.runOnMainSync {
                engine.beginMountSetup()
                sensorManager.unregisterListener(engine)
            }
            Thread.sleep(2_300)
            instrumentation.runOnMainSync { engine.checkSensorTimeout() }
            assertEquals(LevellingEngine.LevelState.MOUNT_SETUP_INTERRUPTED, engine.reading.value.state)
            instrumentation.runOnMainSync {
                engine.cancelMountSetup()
                engine.stop()
                engine.start()
            }
            awaitState(engine, setOf(LevellingEngine.LevelState.NEEDS_MOUNT_SETUP))
            instrumentation.runOnMainSync {
                engine.beginMountSetup()
                engine.finishMountSetup()
            }
            awaitState(engine, setOf(LevellingEngine.LevelState.NEEDS_LEVEL_CALIBRATION))
            instrumentation.runOnMainSync {
                engine.calibrateToLevel()
                engine.setThresholds(0.3, 0.8)
            }
            assertNotNull(engine.reading.value.pitch)
            assertNotNull(engine.reading.value.roll)
            instrumentation.runOnMainSync { engine.stop() }

            restarted = LevellingEngine(isolatedContext)
            val newEngine = restarted
            assertEquals(LevellingEngine.Thresholds(0.3, 0.8), newEngine.configuredThresholds)
            instrumentation.runOnMainSync { newEngine.start() }
            awaitState(newEngine, setOf(
                LevellingEngine.LevelState.PERFECT,
                LevellingEngine.LevelState.ACCEPTABLE,
                LevellingEngine.LevelState.OUT_OF_LEVEL
            ))
            assertNotNull(newEngine.reading.value.pitch)
            assertNotNull(newEngine.reading.value.roll)
        } finally {
            instrumentation.runOnMainSync {
                engine.stop()
                restarted?.stop()
            }
            assertTrue(app.deleteSharedPreferences(testPreferences))
        }
    }

    private fun awaitState(engine: LevellingEngine, expected: Set<LevellingEngine.LevelState>) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline && engine.reading.value.state !in expected) {
            Thread.sleep(50)
        }
        assertTrue("Unexpected state: ${engine.reading.value.state}", engine.reading.value.state in expected)
    }
}
