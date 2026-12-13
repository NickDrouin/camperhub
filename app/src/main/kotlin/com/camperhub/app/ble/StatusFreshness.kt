package com.camperhub.app.ble

internal object StatusFreshness {
    const val LIMIT_MS = 3_000L

    fun isFresh(startedAt: Long?, now: Long): Boolean =
        startedAt != null && now >= startedAt && now - startedAt < LIMIT_MS
}
