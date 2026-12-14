package com.camperhub.app.ble

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log

/**
 * Read-only status client. All listener calls and internal state changes occur on the main thread.
 * The owner must retain this object, request Bluetooth permissions, and call [close] when finished.
 * A scan result must be explicitly selected; only that device is retried after connection failures.
 * Timers use the main looper and can be delayed during sleep. This transport does not authenticate
 * the advertised service or encrypt data; treat received status as untrusted.
 */
class StatusReceiver(context: Context, private val listener: Listener) : AutoCloseable {
    data class Device(val address: String, val name: String?, val rssi: Int)
    enum class Connection { DISCONNECTED, CONNECTING, CONNECTED, RETRYING }
    enum class Freshness { UNAVAILABLE, FRESH, STALE }
    enum class Error { PERMISSION_REQUIRED, BLUETOOTH_UNAVAILABLE, SCAN_FAILED, CONNECTION_FAILED, PROTOCOL_ERROR }
    data class State(
        val connection: Connection = Connection.DISCONNECTED,
        val device: Device? = null,
        val reading: LevelProtocol.Reading? = null,
        val snapshotStartedAtElapsedMillis: Long? = null,
        val freshness: Freshness = Freshness.UNAVAILABLE,
        val error: Error? = null,
        val detail: String? = null,
        val scanning: Boolean = false
    )

    interface Listener {
        fun onStateChanged(state: State)
        fun onDevicesChanged(devices: List<Device>)
    }

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val manager = appContext.getSystemService(BluetoothManager::class.java)
    private val devices = linkedMapOf<String, Pair<Device, BluetoothDevice>>()
    private var state = State()
    private var selected: BluetoothDevice? = null
    private var gatt: BluetoothGatt? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var level: BluetoothGattCharacteristic? = null
    private var snapshotStartedAt = 0L
    private var phase = Phase.NONE
    private var closed = false
    private enum class Phase { NONE, CONNECTING, DISCOVERING, READING }

    private val timeout = Runnable { fail(Error.CONNECTION_FAILED, "Bluetooth operation timed out", true) }
    private val retry = Runnable { connectSelected() }
    private val refresh = Runnable { startRead() }
    private val stale = Runnable {
        if (state.reading != null && state.freshness == Freshness.FRESH) {
            update(state.copy(freshness = Freshness.STALE))
        }
    }
    private val scanTimeout = Runnable { stopScanInternal() }

    /** Starts a new discovery list; discovery never connects to a device. */
    fun startScan() = dispatch {
        stopScanInternal()
        devices.clear()
        listener.onDevicesChanged(emptyList())
        if (!permissions(scan = true)) return@dispatch
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handler.post {
                    if (closed || scanCallback !== this) return@post
                    try {
                        val device = result.device
                        val item = Device(device.address, result.scanRecord?.deviceName ?: device.name, result.rssi)
                        devices[item.address] = item to device
                        listener.onDevicesChanged(devices.values.map { it.first })
                    } catch (_: SecurityException) {
                        stopScanInternal()
                        report(Error.PERMISSION_REQUIRED, "Bluetooth permission denied")
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    if (closed || scanCallback !== this) return@post
                    stopScanInternal()
                    report(Error.SCAN_FAILED, "Bluetooth scan failed ($errorCode)")
                }
            }
        }
        try {
            val adapter = manager?.adapter
            if (adapter == null || !adapter.isEnabled) {
                report(Error.BLUETOOTH_UNAVAILABLE, "Bluetooth is unavailable or disabled")
                return@dispatch
            }
            val activeScanner = adapter.bluetoothLeScanner
            if (activeScanner == null) {
                report(Error.BLUETOOTH_UNAVAILABLE, "Bluetooth scanner is unavailable")
                return@dispatch
            }
            scanner = activeScanner
            scanCallback = callback
            activeScanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(StatusProtocol.SERVICE_UUID)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback
            )
            update(state.copy(scanning = true, error = null, detail = null))
            handler.postDelayed(scanTimeout, SCAN_MS)
        } catch (_: SecurityException) {
            stopScanInternal()
            report(Error.PERMISSION_REQUIRED, "Bluetooth permission denied")
        } catch (e: IllegalStateException) {
            stopScanInternal()
            report(Error.SCAN_FAILED, e.message ?: "Could not start Bluetooth scan")
        }
    }

    fun stopScan() = dispatch { stopScanInternal() }

    /** Select a device from the current discovery list. Its address is not persisted. */
    fun selectDevice(address: String) = dispatch {
        val found = devices[address]
        if (found == null) {
            report(Error.CONNECTION_FAILED, "Select a device from the current scan")
            return@dispatch
        }
        stopScanInternal()
        cancelConnection()
        selected = found.second
        update(state.copy(connection = Connection.DISCONNECTED, device = found.first, reading = null, snapshotStartedAtElapsedMillis = null,
            freshness = Freshness.UNAVAILABLE, error = null, detail = null))
        connectSelected()
    }

    /** Restores only a previously selected device retained in this process. */
    internal fun restoreSelection(previous: State, reconnect: Boolean) = dispatch {
        val device = checkNotNull(previous.device)
        update(previous.copy(connection = Connection.DISCONNECTED, freshness =
            if (previous.reading == null) Freshness.UNAVAILABLE else Freshness.STALE,
            error = null, detail = null, scanning = false))
        if (reconnect && restoreDevice(device)) connectSelected()
    }

    /** Reconnects only the previously selected device, if any. */
    fun reconnect() = dispatch {
        val device = state.device
        if (selected == null && device == null) {
            report(Error.CONNECTION_FAILED, "No device selected")
        } else {
            cancelConnection()
            markDisconnected()
            if (selected != null || (device != null && restoreDevice(device))) connectSelected()
        }
    }

    private fun restoreDevice(device: Device): Boolean {
        if (!permissions()) return false
        return try {
            val adapter = manager?.adapter
            if (adapter == null) {
                report(Error.BLUETOOTH_UNAVAILABLE, "Bluetooth is unavailable")
                false
            } else {
                selected = adapter.getRemoteDevice(device.address)
                true
            }
        } catch (_: SecurityException) {
            report(Error.PERMISSION_REQUIRED, "Bluetooth permission denied")
            false
        } catch (error: IllegalArgumentException) {
            report(Error.CONNECTION_FAILED, "Saved Bluetooth device is invalid: ${error.message}")
            false
        }
    }

    /** Stops retries and disconnects without forgetting the selected device. */
    fun disconnect() = dispatch {
        cancelConnection()
        markDisconnected()
    }

    fun checkFreshness() = dispatch { updateFreshness() }

    override fun close() {
        dispatch {
            stopScanInternal()
            cancelConnection()
            selected = null
            markDisconnected()
            closed = true
        }
    }

    private fun dispatch(action: () -> Unit) {
        handler.post { if (!closed) action() }
    }

    private fun connectSelected() {
        val device = selected ?: return
        if (!permissions()) return
        try {
            val adapter = manager?.adapter
            if (adapter == null || !adapter.isEnabled) {
                fail(Error.BLUETOOTH_UNAVAILABLE, "Bluetooth is unavailable or disabled", true)
                return
            }
            update(state.copy(connection = Connection.CONNECTING, error = null, detail = null))
            phase = Phase.CONNECTING
            gatt = device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                fail(Error.CONNECTION_FAILED, "Could not start Bluetooth connection", true)
            } else {
                armTimeout()
            }
        } catch (_: SecurityException) {
            fail(Error.PERMISSION_REQUIRED, "Bluetooth permission denied", false)
        } catch (e: IllegalStateException) {
            fail(Error.CONNECTION_FAILED, e.message ?: "Could not connect", true)
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (closed || gatt !== connection) return@post
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail(Error.CONNECTION_FAILED, "Bluetooth disconnected ($status)", true)
                } else if (newState == BluetoothProfile.STATE_CONNECTED && phase == Phase.CONNECTING) {
                    try {
                        phase = Phase.DISCOVERING
                        if (!connection.discoverServices()) fail(Error.CONNECTION_FAILED, "Service discovery failed", true)
                        else armTimeout()
                    } catch (_: SecurityException) {
                        fail(Error.PERMISSION_REQUIRED, "Bluetooth permission denied", false)
                    }
                }
            }
        }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) {
            handler.post {
                if (closed || gatt !== connection || phase != Phase.DISCOVERING) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail(Error.CONNECTION_FAILED, "Service discovery failed ($status)", true)
                    return@post
                }
                val service = connection.getService(StatusProtocol.SERVICE_UUID)
                val read = service?.getCharacteristic(LevelProtocol.CHARACTERISTIC_UUID)
                if (read == null ||
                    read.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) {
                    fail(Error.PROTOCOL_ERROR, "Host does not support levelling updates; update the host app", false)
                    return@post
                }
                handler.removeCallbacks(timeout)
                level = read
                phase = Phase.NONE
                update(state.copy(connection = Connection.CONNECTED, error = null, detail = null))
                startRead()
            }
        }

        @Deprecated("Called on Android 12")
        override fun onCharacteristicRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            val value = characteristic.value?.copyOf() ?: byteArrayOf()
            handleRead(connection, characteristic.uuid, value, status)
        }

        override fun onCharacteristicRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            handleRead(connection, characteristic.uuid, value.copyOf(), status)
        }
    }

    private fun handleRead(connection: BluetoothGatt, uuid: java.util.UUID, value: ByteArray, status: Int) {
        handler.post {
            if (closed || gatt !== connection || phase != Phase.READING || uuid != LevelProtocol.CHARACTERISTIC_UUID) return@post
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(Error.CONNECTION_FAILED, "Status page read failed ($status)", true)
                return@post
            }
            handler.removeCallbacks(timeout)
            try {
                val reading = LevelProtocol.decode(value)
                phase = Phase.NONE
                val now = SystemClock.elapsedRealtime()
                val age = (now - snapshotStartedAt).coerceAtLeast(0)
                val fresh = StatusFreshness.isFresh(snapshotStartedAt, now)
                update(state.copy(reading = reading, snapshotStartedAtElapsedMillis = snapshotStartedAt,
                    freshness = if (fresh) Freshness.FRESH else Freshness.STALE,
                    error = null, detail = null))
                handler.removeCallbacks(stale)
                if (fresh) handler.postDelayed(stale, StatusFreshness.LIMIT_MS - age)
                handler.postDelayed(refresh, REFRESH_MS)
            } catch (e: IllegalArgumentException) {
                fail(Error.PROTOCOL_ERROR, e.message ?: "Invalid levelling response", true)
            }
        }
    }

    private fun startRead() {
        val connection = gatt ?: return
        val characteristic = level ?: return
        if (phase != Phase.NONE) return
        try {
            snapshotStartedAt = SystemClock.elapsedRealtime()
            phase = Phase.READING
            if (!connection.readCharacteristic(characteristic)) fail(Error.CONNECTION_FAILED, "Could not read levelling status", true)
            else armTimeout()
        } catch (_: SecurityException) {
            fail(Error.PERMISSION_REQUIRED, "Bluetooth permission denied", false)
        }
    }

    private fun permissions(scan: Boolean = false): Boolean {
        val missing = appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ||
            (scan && appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
        if (missing) {
            val message = "Bluetooth ${if (scan) "scan and connect" else "connect"} permission required"
            if (scan) report(Error.PERMISSION_REQUIRED, message)
            else fail(Error.PERMISSION_REQUIRED, message, false)
            return false
        }
        return true
    }

    private fun armTimeout() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, OPERATION_TIMEOUT_MS)
    }

    private fun fail(error: Error, detail: String, retryable: Boolean) {
        cancelConnection()
        val willRetry = retryable && selected != null
        val freshness = if (state.reading == null) Freshness.UNAVAILABLE else Freshness.STALE
        update(state.copy(connection = if (willRetry) Connection.RETRYING else Connection.DISCONNECTED,
            freshness = freshness, error = error, detail = detail))
        if (willRetry) handler.postDelayed(retry, RETRY_MS)
    }

    private fun cancelConnection() {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(retry)
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(stale)
        val old = gatt
        gatt = null
        phase = Phase.NONE
        level = null
        try {
            old?.disconnect()
        } catch (error: SecurityException) {
            Log.w(TAG, "Permission revoked while disconnecting", error)
        }
        try {
            old?.close()
        } catch (error: SecurityException) {
            Log.w(TAG, "Permission revoked while closing connection", error)
        }
    }

    private fun markDisconnected() {
        update(state.copy(connection = Connection.DISCONNECTED,
            freshness = if (state.reading == null) Freshness.UNAVAILABLE else Freshness.STALE,
            error = null, detail = null))
    }

    private fun stopScanInternal() {
        handler.removeCallbacks(scanTimeout)
        val oldCallback = scanCallback
        val oldScanner = scanner
        scanCallback = null
        scanner = null
        if (oldCallback != null) {
            try {
                oldScanner?.stopScan(oldCallback)
            } catch (_: SecurityException) {
                report(Error.PERMISSION_REQUIRED, "Bluetooth scan permission denied")
            }
        }
        if (state.scanning) update(state.copy(scanning = false))
    }

    private fun report(error: Error, detail: String) = update(state.copy(error = error, detail = detail))
    private fun updateFreshness() {
        val started = state.snapshotStartedAtElapsedMillis
        if (state.freshness == Freshness.FRESH && !StatusFreshness.isFresh(started, SystemClock.elapsedRealtime())) {
            update(state.copy(freshness = Freshness.STALE))
        }
    }
    private fun update(value: State) {
        state = value
        listener.onStateChanged(value)
    }

    companion object {
        private const val TAG = "StatusReceiver"
        private const val SCAN_MS = 15_000L
        private const val OPERATION_TIMEOUT_MS = 10_000L
        private const val REFRESH_MS = 250L
        private const val RETRY_MS = 5_000L
    }

}
