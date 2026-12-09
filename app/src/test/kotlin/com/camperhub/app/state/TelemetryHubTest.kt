package com.camperhub.app.state

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryHubTest {
    private class FakeModule<T : Any>(initial: T) : TelemetryModule<T> {
        override val state = MutableStateFlow(initial)
        var running = false
        var failStart = false
        var failStop = false
        override fun start() {
            running = true
            check(!failStart) { "Start failed" }
        }
        override fun stop() {
            running = false
            check(!failStop) { "Stop failed" }
        }
    }

    @Test
    fun snapshotIncludesIndependentLiveModuleValues() {
        val reading = LevellingEngine.Reading(LevellingEngine.LevelState.PERFECT, 0.1, -0.2)
        val level = FakeModule(reading)
        val solar = FakeModule(42)
        val solarKey = TelemetryKey("solar-test", Int::class)
        val hub = TelemetryHub(level)
        hub.register(solarKey, solar)
        hub.start()

        val before = hub.snapshot()
        assertEquals(reading, before[TelemetryHub.LEVELLING])
        assertEquals(42, before[solarKey])
        level.state.value = LevellingEngine.Reading(LevellingEngine.LevelState.SENSOR_ERROR)
        solar.state.value = 0
        val after = hub.snapshot()
        assertEquals(LevellingEngine.LevelState.SENSOR_ERROR, after[TelemetryHub.LEVELLING]?.state)
        assertEquals(0, after[solarKey])
        assertEquals(42, before[solarKey])
        assertNull(after[TelemetryKey("unknown", String::class)])

        hub.stop()
        assertFalse(level.running)
        assertFalse(solar.running)
    }

    @Test
    fun failedStartStopsAllAttemptedModulesAndAllowsRetry() {
        val level = FakeModule(LevellingEngine.Reading(LevellingEngine.LevelState.CALCULATING))
        val other = FakeModule("waiting").apply { failStart = true }
        val hub = TelemetryHub(level)
        hub.register(TelemetryKey("other", String::class), other)
        assertThrows(IllegalStateException::class.java) { hub.start() }
        assertFalse(level.running)
        assertFalse(other.running)
        other.failStart = false
        hub.start()
        assertTrue(level.running)
        assertTrue(other.running)
        assertThrows(IllegalStateException::class.java) {
            hub.register(TelemetryKey("late", String::class), FakeModule("late"))
        }
        hub.stop()
    }

    @Test
    fun duplicateModuleNamesAreRejected() {
        val level = FakeModule(LevellingEngine.Reading(LevellingEngine.LevelState.CALCULATING))
        val hub = TelemetryHub(level)
        assertThrows(IllegalArgumentException::class.java) {
            hub.register(TelemetryKey("levelling", String::class), FakeModule("duplicate"))
        }
    }

    @Test
    fun stopAttemptsEveryModuleEvenIfOneFails() {
        val level = FakeModule(LevellingEngine.Reading(LevellingEngine.LevelState.CALCULATING))
        val other = FakeModule("ready").apply { failStop = true }
        val hub = TelemetryHub(level)
        hub.register(TelemetryKey("other", String::class), other)
        hub.start()
        assertThrows(IllegalStateException::class.java) { hub.stop() }
        assertFalse(level.running)
        assertFalse(other.running)
    }
}
