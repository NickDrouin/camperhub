package com.camperhub.app.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusFreshnessTest {
    @Test
    fun rejectsMissingExpiredAndFutureSnapshots() {
        assertFalse(StatusFreshness.isFresh(null, 3_000))
        assertFalse(StatusFreshness.isFresh(100, 99))
        assertTrue(StatusFreshness.isFresh(100, 3_099))
        assertFalse(StatusFreshness.isFresh(100, 3_100))
    }
}
