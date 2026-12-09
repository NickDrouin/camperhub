package com.camperhub.app.state

import kotlinx.coroutines.flow.StateFlow

interface TelemetryModule<T : Any> {
    val state: StateFlow<T>
    fun start()
    fun stop()
}
