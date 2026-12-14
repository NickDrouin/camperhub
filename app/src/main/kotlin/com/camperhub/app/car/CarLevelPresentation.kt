package com.camperhub.app.car

import com.camperhub.app.ble.StatusFreshness
import com.camperhub.app.ble.StatusReceiver
import com.camperhub.app.state.LevellingEngine.LevelState
import java.util.Locale
import kotlin.math.abs

internal data class CarLevelPresentation(
    val pitch: String,
    val roll: String,
    val level: LevelState?,
    val connection: Connection,
    val outdated: Boolean,
    val overlay: CarLevelOverlay?
) {
    enum class Connection {
        HOST_MODE, SELECT_HOST, CONNECTING, CONNECTED, DISCONNECTED, STALE, PERMISSION, BLUETOOTH_UNAVAILABLE
    }

    companion object {
        fun from(companion: Boolean, state: StatusReceiver.State, now: Long): CarLevelPresentation {
            if (!companion) return CarLevelPresentation("--", "--", null, Connection.HOST_MODE, false, null)
            val fresh = state.connection == StatusReceiver.Connection.CONNECTED &&
                state.freshness == StatusReceiver.Freshness.FRESH &&
                StatusFreshness.isFresh(state.snapshotStartedAtElapsedMillis, now) && state.reading != null
            val connection = when {
                state.error == StatusReceiver.Error.PERMISSION_REQUIRED -> Connection.PERMISSION
                state.error == StatusReceiver.Error.BLUETOOTH_UNAVAILABLE -> Connection.BLUETOOTH_UNAVAILABLE
                state.device == null -> Connection.SELECT_HOST
                state.connection == StatusReceiver.Connection.CONNECTING -> Connection.CONNECTING
                state.connection != StatusReceiver.Connection.CONNECTED -> Connection.DISCONNECTED
                !fresh -> Connection.STALE
                else -> Connection.CONNECTED
            }
            val reading = state.reading
            return CarLevelPresentation(
                angle(reading?.pitch),
                angle(reading?.roll),
                if (fresh) reading.state else null,
                connection,
                reading != null && !fresh,
                if (fresh) CarLevelOverlay.from(reading) else null
            )
        }

        private fun angle(value: Double?): String {
            if (value == null || !value.isFinite()) return "--"
            val rounded = if (abs(value) < 0.05) 0.0 else value
            return if (rounded > 0) String.format(Locale.ROOT, "+%.1f°", rounded)
            else String.format(Locale.ROOT, "%.1f°", rounded)
        }
    }
}
