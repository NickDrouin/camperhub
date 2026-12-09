package com.camperhub.app.propane

class ScanSchedule {
    private var endsAt: Long? = null
    private var nextAt: Long? = null

    fun request(now: Long) {
        endsAt = now + WINDOW_MS
        nextAt = now + INTERVAL_MS
    }

    fun active(now: Long, automatic: Boolean): Boolean {
        val end = endsAt
        if (end != null && now < end) return true
        endsAt = null
        if (automatic && (nextAt == null || now >= nextAt!!)) {
            request(now)
            return true
        }
        return false
    }

    fun cancel() {
        endsAt = null
        nextAt = null
    }

    fun nextEvent(automatic: Boolean): Long? = endsAt ?: if (automatic) nextAt else null

    companion object {
        const val WINDOW_MS = 60_000L
        const val INTERVAL_MS = 30 * 60_000L
    }
}
