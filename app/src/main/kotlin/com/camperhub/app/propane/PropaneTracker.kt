package com.camperhub.app.propane

import kotlinx.serialization.Serializable

@Serializable
data class TankConfig(val id: Long, val address: String? = null)

data class TankState(
    val status: String,
    val levelPercent: Int? = null,
    val batteryPercent: Int? = null,
    val temperatureC: Int? = null,
    val quality: Int? = null,
    val receivedAtElapsed: Long? = null
)

class PropaneTracker(initial: List<TankConfig>) {
    private data class Sample(val reading: MopekaReading, val receivedAt: Long)
    private var tanks = initial.also(::validate).toList()
    private var tanksById = tanks.associateBy { it.id }
    private val samples = mutableMapOf<Long, Sample>()

    fun configurations(): List<TankConfig> = tanks.toList()

    fun replace(configurations: List<TankConfig>) {
        validate(configurations)
        val previous = tanks.associateBy { it.id }
        val retained = configurations.filter { previous[it.id]?.address == it.address }.map { it.id }.toSet()
        samples.keys.retainAll(retained)
        tanks = configurations.toList()
        tanksById = tanks.associateBy { it.id }
    }

    companion object {
        const val STALE_MS = ScanSchedule.INTERVAL_MS + ScanSchedule.WINDOW_MS

        fun validate(configurations: List<TankConfig>) {
            require(configurations.all { it.id > 0 }) { "Invalid tank ID" }
            require(configurations.map { it.id }.distinct().size == configurations.size) { "Duplicate tank ID" }
            val addresses = configurations.mapNotNull { it.address }
            require(addresses.none { it.isBlank() }) { "Invalid sensor address" }
            require(addresses.distinct().size == addresses.size) {
                "This sensor is already assigned to another tank"
            }
        }
    }

    fun receive(address: String, reading: MopekaReading, now: Long) {
        tanks.forEach { tank ->
            if (tank.address == address) samples[tank.id] = Sample(reading, now)
        }
    }

    fun clearSamples() = samples.clear()

    fun nextExpiry(now: Long): Long? = samples.values
        .map { it.receivedAt + STALE_MS + 1 }
        .filter { it > now }
        .minOrNull()

    fun snapshot(id: Long, scannerStatus: String, now: Long): TankState {
        val tank = requireNotNull(tanksById[id]) { "Tank not found" }
        if (tank.address == null) return TankState("not_configured")
        val sample = samples[id] ?: return TankState(
            if (scannerStatus in setOf("permission_required", "bluetooth_off", "scan_error", "stopped", "disabled"))
                scannerStatus else "waiting"
        )
        val age = (now - sample.receivedAt).coerceAtLeast(0)
        if (age > STALE_MS) return TankState("stale", receivedAtElapsed = sample.receivedAt)
        val reading = sample.reading
        return TankState(
            if (reading.levelPercent == null) "unreliable" else "live",
            reading.levelPercent,
            reading.batteryPercent,
            reading.temperatureC,
            reading.quality,
            sample.receivedAt
        )
    }
}
