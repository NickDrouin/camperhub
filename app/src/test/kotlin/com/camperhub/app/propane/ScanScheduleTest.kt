package com.camperhub.app.propane

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanScheduleTest {
    @Test
    fun `automatic windows last one minute and start every thirty minutes`() {
        val schedule = ScanSchedule()
        assertTrue(schedule.active(0, true))
        assertTrue(schedule.active(59_999, true))
        assertFalse(schedule.active(60_000, true))
        assertFalse(schedule.active(1_799_999, true))
        assertTrue(schedule.active(1_800_000, true))
        assertFalse(schedule.active(1_860_000, true))
    }

    @Test
    fun `manual request extends window and resets automatic cadence`() {
        val schedule = ScanSchedule()
        assertFalse(schedule.active(0, false))
        schedule.request(10_000)
        assertTrue(schedule.active(69_999, false))
        schedule.request(50_000)
        assertTrue(schedule.active(109_999, true))
        assertFalse(schedule.active(110_000, true))
        assertFalse(schedule.active(1_849_999, true))
        assertTrue(schedule.active(1_850_000, true))
        schedule.cancel()
        assertFalse(schedule.active(1_850_001, false))
    }
}
