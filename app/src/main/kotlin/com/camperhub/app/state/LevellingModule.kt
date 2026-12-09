package com.camperhub.app.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow

class LevellingModule(
    private val engine: LevellingEngine,
    private val scope: CoroutineScope
) : TelemetryModule<LevellingEngine.Reading> {
    override val state: StateFlow<LevellingEngine.Reading> = engine.reading
    private var timeoutJob: Job? = null

    override fun start() {
        if (timeoutJob != null) return
        engine.start()
        timeoutJob = scope.launch {
            while (isActive) {
                delay(1_000)
                engine.checkSensorTimeout()
            }
        }
    }

    override fun stop() {
        timeoutJob?.cancel()
        timeoutJob = null
        engine.stop()
    }
}
