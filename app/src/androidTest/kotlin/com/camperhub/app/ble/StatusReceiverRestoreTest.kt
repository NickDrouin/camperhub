package com.camperhub.app.ble

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.camperhub.app.state.LevellingEngine.LevelState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StatusReceiverRestoreTest {
    @Test
    fun restoresManualDisconnectWithoutConnectingOrShowingLiveData() {
        var observed = StatusReceiver.State()
        val receiver = StatusReceiver(ApplicationProvider.getApplicationContext(), object : StatusReceiver.Listener {
            override fun onStateChanged(state: StatusReceiver.State) {
                observed = state
            }
            override fun onDevicesChanged(devices: List<StatusReceiver.Device>) = Unit
        })
        val device = StatusReceiver.Device("00:11:22:33:44:55", null, -40)
        val previous = StatusReceiver.State(
            connection = StatusReceiver.Connection.CONNECTED,
            device = device,
            reading = LevelProtocol.Reading(LevelState.PERFECT, 0.0, 0.0, 0.2),
            freshness = StatusReceiver.Freshness.FRESH
        )
        receiver.restoreSelection(previous, false)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        assertEquals(device, observed.device)
        assertEquals(StatusReceiver.Connection.DISCONNECTED, observed.connection)
        assertEquals(StatusReceiver.Freshness.STALE, observed.freshness)
        assertEquals(previous.reading, observed.reading)
        receiver.close()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }
}
