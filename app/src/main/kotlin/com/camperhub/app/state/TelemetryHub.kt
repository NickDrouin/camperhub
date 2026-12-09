package com.camperhub.app.state

import kotlinx.coroutines.flow.StateFlow
import kotlin.reflect.KClass

class TelemetryKey<T : Any>(val name: String, internal val type: KClass<T>)

class TelemetrySnapshot internal constructor(private val values: Map<TelemetryKey<*>, Any>) {
    operator fun <T : Any> get(key: TelemetryKey<T>): T? = values[key]?.let(key.type.javaObjectType::cast)
}

class TelemetryHub(levellingModule: TelemetryModule<LevellingEngine.Reading>) {
    private interface RegisteredModule {
        val name: String
        val key: TelemetryKey<*>
        fun value(): Any
        fun start()
        fun stop()
    }

    private class Registration<T : Any>(
        override val key: TelemetryKey<T>,
        private val module: TelemetryModule<T>
    ) : RegisteredModule {
        override val name: String get() = key.name
        override fun value(): T = module.state.value
        override fun start() = module.start()
        override fun stop() = module.stop()
    }

    private val modules = mutableListOf<RegisteredModule>()
    private var running = false
    val levelling: StateFlow<LevellingEngine.Reading> = levellingModule.state

    init {
        register(LEVELLING, levellingModule)
    }

    @Synchronized
    fun <T : Any> register(key: TelemetryKey<T>, module: TelemetryModule<T>) {
        check(!running) { "Cannot register telemetry while running" }
        require(key.name.isNotBlank()) { "Telemetry name must not be blank" }
        require(modules.none { it.name == key.name }) { "Telemetry name already registered: ${key.name}" }
        modules.add(Registration(key, module))
    }

    @Synchronized
    fun snapshot(): TelemetrySnapshot = TelemetrySnapshot(modules.associate { it.key to it.value() })

    @Synchronized
    fun start() {
        if (running) return
        val started = mutableListOf<RegisteredModule>()
        try {
            for (module in modules) {
                started.add(module)
                module.start()
            }
            running = true
        } catch (error: Exception) {
            for (module in started.asReversed()) {
                try {
                    module.stop()
                } catch (cleanupError: Exception) {
                    error.addSuppressed(cleanupError)
                }
            }
            throw error
        }
    }

    @Synchronized
    fun stop() {
        if (!running) return
        var failure: Exception? = null
        for (module in modules.asReversed()) {
            try {
                module.stop()
            } catch (error: Exception) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        running = false
        failure?.let { throw it }
    }

    companion object {
        val LEVELLING = TelemetryKey("levelling", LevellingEngine.Reading::class)
    }
}
