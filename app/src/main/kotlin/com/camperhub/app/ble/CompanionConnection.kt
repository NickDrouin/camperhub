package com.camperhub.app.ble

import android.content.Context
import android.os.Looper
import com.camperhub.app.AppMode

internal object CompanionConnection {
    private var active: Connection? = null
    private var retained: Retained? = null

    fun acquire(context: Context, listener: StatusReceiver.Listener): StatusReceiver {
        check(Looper.myLooper() == Looper.getMainLooper())
        val connection = active ?: Connection(context.applicationContext).also {
            active = it
            if (AppMode.isCompanion(context)) {
                retained?.let { saved ->
                    it.resumeConnection = saved.resumeConnection
                    it.receiver.restoreSelection(saved.state, saved.resumeConnection)
                }
            } else {
                retained = null
            }
        }
        check(connection.listeners.add(listener)) { "Listener already registered" }
        listener.onStateChanged(connection.state)
        listener.onDevicesChanged(connection.devices)
        return connection.receiver
    }

    fun release(listener: StatusReceiver.Listener) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val connection = checkNotNull(active) { "Connection not registered" }
        check(connection.listeners.remove(listener)) { "Listener not registered" }
        if (connection.listeners.isEmpty()) {
            retained = if (AppMode.isCompanion(connection.context) && connection.state.device != null) {
                Retained(connection.state, connection.resumeConnection)
            } else null
            active = null
            connection.receiver.close()
        }
    }

    fun selectDevice(address: String) {
        val connection = checkNotNull(active) { "Connection not registered" }
        connection.resumeConnection = true
        connection.receiver.selectDevice(address)
    }

    fun reconnect() {
        val connection = checkNotNull(active) { "Connection not registered" }
        connection.resumeConnection = true
        connection.receiver.reconnect()
    }

    fun disconnect() {
        val connection = checkNotNull(active) { "Connection not registered" }
        connection.resumeConnection = false
        connection.receiver.disconnect()
    }

    private data class Retained(val state: StatusReceiver.State, val resumeConnection: Boolean)

    private class Connection(val context: Context) : StatusReceiver.Listener {
        val listeners = mutableSetOf<StatusReceiver.Listener>()
        val receiver = StatusReceiver(context, this)
        var resumeConnection = false
        var state = StatusReceiver.State()
        var devices: List<StatusReceiver.Device> = emptyList()

        override fun onStateChanged(state: StatusReceiver.State) {
            this.state = state
            listeners.toList().forEach { it.onStateChanged(state) }
        }

        override fun onDevicesChanged(devices: List<StatusReceiver.Device>) {
            this.devices = devices
            listeners.toList().forEach { it.onDevicesChanged(devices) }
        }
    }
}
