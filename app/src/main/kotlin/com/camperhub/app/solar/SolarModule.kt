package com.camperhub.app.solar

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.camperhub.app.state.TelemetryKey
import com.camperhub.app.state.TelemetryModule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

data class SolarState(val status: String, val reading: SolarReading? = null, val detail: String? = null)
data class SolarDevice(val name: String, val address: String)

@SuppressLint("MissingPermission")
class SolarModule(private val context: Context) : TelemetryModule<SolarState> {
    private val handler = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val preferences = context.getSharedPreferences("solar_device", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(SolarState("not_configured"))
    override val state: StateFlow<SolarState> = mutableState
    private var running = false
    private var enabled = true
    private var gatt: BluetoothGatt? = null
    private var write: BluetoothGattCharacteristic? = null
    private var subscribed = false
    private var phaseStarted = 0L
    private var lastRequest = 0L
    private var lastSuccess = 0L
    private var awaiting = false
    private var response = RoverResponseAssembler()
    private var scan: ScanCallback? = null
    private var scanFinish: Runnable? = null
    private var nextConnect = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            update()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun start() {
        if (running) return
        running = true
        handler.post(tick)
    }

    override fun stop() {
        running = false
        handler.removeCallbacks(tick)
        stopScan()
        closeGatt()
        mutableState.value = SolarState("stopped")
    }

    fun hasPermissions(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun hasSelectedDevice(): Boolean = preferences.contains("address")

    fun selectedDevice(): SolarDevice? = preferences.getString("address", null)?.let {
        SolarDevice(preferences.getString("name", null) ?: it, it)
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) {
            stopScan()
            closeGatt()
            mutableState.value = SolarState("disabled")
        } else {
            nextConnect = 0
        }
    }

    fun discover(onResult: (List<SolarDevice>, String?) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!enabled) {
            onResult(emptyList(), "Solar monitoring is disabled")
            return
        }
        if (!hasPermissions()) {
            onResult(emptyList(), "Nearby devices permission is required")
            return
        }
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            onResult(emptyList(), "Bluetooth is unavailable or turned off")
            return
        }
        stopScan()
        val found = linkedMapOf<String, SolarDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                try {
                    val name = (result.scanRecord?.deviceName ?: result.device.name ?: return).trim()
                    if (name.isEmpty()) return
                    val device = SolarDevice(name, result.device.address)
                    handler.post {
                        if (scan === this) found[device.address] = device
                    }
                } catch (error: SecurityException) {
                    Log.e(TAG, "Cannot read Bluetooth scan result", error)
                    handler.post {
                        if (scan === this) {
                            stopScan()
                            onResult(emptyList(), "Nearby devices permission is required")
                        }
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    if (scan === this) {
                        stopScan()
                        onResult(emptyList(), "Bluetooth scan failed ($errorCode)")
                    }
                }
            }
        }
        scan = callback
        scanFinish = Runnable {
            stopScan()
            onResult(found.values.sortedWith(compareByDescending<SolarDevice> {
                it.name.startsWith("BT-TH", ignoreCase = true)
            }.thenBy { it.name }), null)
        }
        try {
            scanner.startScan(callback)
            handler.postDelayed(scanFinish!!, 8_000)
        } catch (error: SecurityException) {
            Log.e(TAG, "Cannot scan for solar devices", error)
            stopScan()
            onResult(emptyList(), "Nearby devices permission is required")
        }
    }

    fun select(device: SolarDevice) {
        check(preferences.edit().putString("address", device.address).putString("name", device.name).commit()) {
            "Could not save the selected solar device"
        }
        closeGatt()
        nextConnect = 0
        mutableState.value = SolarState("connecting")
    }

    fun clearSelection() {
        check(preferences.edit().remove("address").remove("name").commit()) {
            "Could not clear the selected solar device"
        }
        closeGatt()
        mutableState.value = SolarState("not_configured")
    }

    fun stopScan() {
        scanFinish?.let(handler::removeCallbacks)
        scanFinish = null
        scan?.let {
            try {
                adapter?.bluetoothLeScanner?.stopScan(it)
            } catch (error: SecurityException) {
                Log.e(TAG, "Cannot stop Bluetooth scan", error)
            }
        }
        scan = null
    }

    private fun update() {
        if (!enabled) {
            mutableState.value = SolarState("disabled")
            return
        }
        val address = preferences.getString("address", null)
        if (address == null) {
            mutableState.value = SolarState("not_configured")
            return
        }
        if (!hasPermissions()) {
            closeGatt()
            mutableState.value = SolarState("permission_required")
            return
        }
        if (adapter == null || !adapter.isEnabled) {
            closeGatt()
            mutableState.value = SolarState("bluetooth_off")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (gatt == null) {
            if (now < nextConnect) return
            try {
                mutableState.value = SolarState("connecting")
                phaseStarted = now
                gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                if (gatt == null) fail("Could not start Bluetooth connection")
            } catch (error: IllegalArgumentException) {
                Log.e(TAG, "Saved solar device address is invalid", error)
                fail("Invalid solar device address")
            } catch (error: SecurityException) {
                Log.e(TAG, "Cannot connect to solar device", error)
                fail("Bluetooth permission denied")
            }
            return
        }
        if (!subscribed && now - phaseStarted > TIMEOUT_MS) {
            fail("Bluetooth connection timed out")
        } else if (awaiting && now - lastRequest > TIMEOUT_MS) {
            fail("Solar controller response timed out")
        } else if (subscribed && !awaiting && (lastRequest == 0L || now - lastRequest >= POLL_MS)) {
            request()
        }
        if (lastSuccess != 0L && now - lastSuccess > STALE_MS) mutableState.value = SolarState("stale")
    }

    private fun request() {
        val connection = gatt ?: return
        val characteristic = write ?: return
        try {
            response = RoverResponseAssembler()
            awaiting = true
            lastRequest = SystemClock.elapsedRealtime()
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            characteristic.value = RoverProtocol.readRequest
            if (!connection.writeCharacteristic(characteristic)) fail("Could not request solar data")
        } catch (error: SecurityException) {
            Log.e(TAG, "Cannot request Rover data", error)
            fail("Bluetooth permission denied")
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (connection !== gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("Solar Bluetooth disconnected ($status)")
                } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                    phaseStarted = SystemClock.elapsedRealtime()
                    try {
                        if (!connection.discoverServices()) fail("Could not discover Bluetooth services")
                    } catch (error: SecurityException) {
                        Log.e(TAG, "Cannot discover Bluetooth services", error)
                        fail("Bluetooth permission denied")
                    }
                }
            }
        }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) {
            handler.post {
                if (connection !== gatt) return@post
                val output = connection.getService(WRITE_SERVICE)?.getCharacteristic(WRITE_CHARACTERISTIC)
                val input = connection.services.flatMap { it.characteristics }.firstOrNull { it.uuid == NOTIFY_CHARACTERISTIC }
                val descriptor = input?.getDescriptor(CLIENT_CONFIG)
                if (status != BluetoothGatt.GATT_SUCCESS || output == null || input == null || descriptor == null) {
                    fail("Solar device services unavailable")
                    return@post
                }
                try {
                    if (!connection.setCharacteristicNotification(input, true)) {
                        fail("Could not enable solar notifications")
                        return@post
                    }
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    phaseStarted = SystemClock.elapsedRealtime()
                    if (!connection.writeDescriptor(descriptor)) {
                        fail("Could not subscribe to solar notifications")
                        return@post
                    }
                    write = output
                } catch (error: SecurityException) {
                    Log.e(TAG, "Cannot subscribe to Rover notifications", error)
                    fail("Bluetooth permission denied")
                }
            }
        }

        override fun onDescriptorWrite(connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            handler.post {
                if (connection !== gatt || descriptor.uuid != CLIENT_CONFIG) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) fail("Solar notification subscription failed ($status)")
                else {
                    subscribed = true
                    lastRequest = 0
                    request()
                }
            }
        }

        override fun onCharacteristicChanged(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val bytes = characteristic.value?.copyOf() ?: return
            handler.post {
                if (connection !== gatt || characteristic.uuid != NOTIFY_CHARACTERISTIC || !awaiting) return@post
                try {
                    val reading = response.append(bytes)
                    if (reading != null) {
                        awaiting = false
                        lastSuccess = SystemClock.elapsedRealtime()
                        mutableState.value = SolarState("live", reading)
                    }
                } catch (error: IllegalArgumentException) {
                    Log.e(TAG, "Invalid Rover response", error)
                    fail("Invalid solar response; see device logs for details")
                }
            }
        }

        override fun onCharacteristicWrite(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            handler.post {
                if (connection === gatt && characteristic.uuid == WRITE_CHARACTERISTIC && status != BluetoothGatt.GATT_SUCCESS) {
                    fail("Solar request failed ($status)")
                }
            }
        }
    }

    private fun fail(message: String) {
        Log.w(TAG, message)
        closeGatt()
        nextConnect = SystemClock.elapsedRealtime() + RETRY_MS
        mutableState.value = SolarState("disconnected", detail = message)
    }

    private fun closeGatt() {
        val connection = gatt
        gatt = null
        write = null
        subscribed = false
        awaiting = false
        response = RoverResponseAssembler()
        lastRequest = 0
        lastSuccess = 0
        if (connection != null) {
            try {
                connection.disconnect()
                connection.close()
            } catch (error: SecurityException) {
                Log.e(TAG, "Cannot close solar Bluetooth connection", error)
            }
        }
    }

    companion object {
        val KEY = TelemetryKey("solar", SolarState::class)
        private const val TAG = "SolarModule"
        private const val TIMEOUT_MS = 15_000L
        private const val POLL_MS = 30_000L
        private const val STALE_MS = 90_000L
        private const val RETRY_MS = 10_000L
        private val WRITE_SERVICE = UUID.fromString("0000ffd0-0000-1000-8000-00805f9b34fb")
        private val WRITE_CHARACTERISTIC = UUID.fromString("0000ffd1-0000-1000-8000-00805f9b34fb")
        private val NOTIFY_CHARACTERISTIC = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
        private val CLIENT_CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
