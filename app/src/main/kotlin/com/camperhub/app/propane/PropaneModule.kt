package com.camperhub.app.propane

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.camperhub.app.state.TelemetryKey
import com.camperhub.app.state.TelemetryModule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.UUID

data class PropaneState(
    val scanStatus: String,
    val detail: String?,
    val tanks: List<PropaneTankState>
)

data class PropaneTankState(val id: Long, val reading: TankState)
data class PropaneDevice(val address: String, val reading: MopekaReading, val seenAt: Long)

@SuppressLint("MissingPermission")
class PropaneModule(private val context: Context) : TelemetryModule<PropaneState> {
    private val handler = Handler(Looper.getMainLooper())
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CamperHub:propane-scan")
        .apply { setReferenceCounted(false) }
    private val alarmIntent = PendingIntent.getBroadcast(
        context, 0, Intent(ACTION_WAKE).setPackage(context.packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    private val alarmReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_WAKE) refresh()
        }
    }
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val preferences = context.getSharedPreferences("propane_devices", Context.MODE_PRIVATE)
    private val tracker = PropaneTracker(Json.decodeFromString<List<TankConfig>>(preferences.getString("tanks", null) ?: "[]"))
    private var nextTankId = preferences.getLong("next_tank_id", 1L).also { next ->
        require(next > 0 && tracker.configurations().all { it.id < next }) { "Invalid next tank ID" }
    }
    private val mutableState = MutableStateFlow(
        PropaneState("stopped", null, emptyList())
    )
    override val state: StateFlow<PropaneState> = mutableState
    private val mutableDevices = MutableStateFlow<List<PropaneDevice>>(emptyList())
    val devices: StateFlow<List<PropaneDevice>> = mutableDevices
    private val found = linkedMapOf<String, PropaneDevice>()
    private val schedule = ScanSchedule()
    private var running = false
    private var enabled = true
    private var callback: ScanCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var retryAt = 0L
    private var scanError: String? = null

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            refresh()
        }
    }

    override fun start() {
        if (running) return
        running = true
        ContextCompat.registerReceiver(context, alarmReceiver, IntentFilter(ACTION_WAKE), ContextCompat.RECEIVER_NOT_EXPORTED)
        handler.post(tick)
    }

    override fun stop() {
        running = false
        handler.removeCallbacks(tick)
        alarmManager.cancel(alarmIntent)
        context.unregisterReceiver(alarmReceiver)
        schedule.cancel()
        stopScan()
        publish("stopped")
    }

    fun hasPermissions(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun tanks(): List<TankConfig> = tracker.configurations()

    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) {
            schedule.cancel()
            stopScan()
            tracker.clearSamples()
            found.clear()
            mutableDevices.value = emptyList()
        }
        refresh()
    }

    fun requestScan() {
        check(enabled) { "Propane monitoring is disabled" }
        check(hasPermissions()) { "Nearby devices permission is required on the Pixel" }
        check(adapter?.isEnabled == true) { "Bluetooth is unavailable or turned off" }
        found.clear()
        mutableDevices.value = emptyList()
        scanError = null
        retryAt = 0
        schedule.request(SystemClock.elapsedRealtime())
        if (callback != null) wakeLock.acquire(ScanSchedule.WINDOW_MS + WAKE_GRACE_MS)
        refresh()
    }

    fun addTank() {
        check(nextTankId < Long.MAX_VALUE) { "Tank ID space exhausted" }
        saveTanks(tracker.configurations() + TankConfig(nextTankId), nextTankId + 1)
        refresh()
    }

    fun removeTank(id: Long) {
        val tanks = tracker.configurations()
        require(tanks.any { it.id == id }) { "Tank not found" }
        saveTanks(tanks.filterNot { it.id == id })
        refresh()
    }

    fun assign(id: Long, address: String?) {
        val tanks = tracker.configurations()
        require(tanks.any { it.id == id }) { "Tank not found" }
        saveTanks(tanks.map { if (it.id == id) it.copy(address = address) else it })
        found[address]?.let { tracker.receive(it.address, it.reading, it.seenAt) }
        refresh()
    }

    private fun saveTanks(tanks: List<TankConfig>, nextId: Long = nextTankId) {
        PropaneTracker.validate(tanks)
        check(preferences.edit().putString("tanks", Json.encodeToString(tanks))
            .putLong("next_tank_id", nextId).commit()) { "Could not save propane tanks" }
        tracker.replace(tanks)
        nextTankId = nextId
    }

    private fun refresh() {
        if (!running) return
        handler.removeCallbacks(tick)
        alarmManager.cancel(alarmIntent)
        val now = SystemClock.elapsedRealtime()
        val automatic = tracker.configurations().any { it.address != null }
        if (!enabled) {
            stopScan()
            publish("disabled")
            return
        }
        val active = schedule.active(now, automatic)
        if (!automatic && !active) {
            stopScan()
            publish("idle")
            return
        }
        if (!hasPermissions()) {
            stopScan()
            publish("permission_required")
            handler.postDelayed(tick, RETRY_MS)
            return
        }
        try {
            if (adapter == null || !adapter.isEnabled) {
                stopScan()
                publish("bluetooth_off")
                handler.postDelayed(tick, RETRY_MS)
                return
            }
            if (active) {
                if (callback == null && now >= retryAt) startScan()
                publish(if (callback != null) "scanning" else "scan_error")
            } else {
                stopScan()
                publish(if (scanError == null) "sleeping" else "scan_error")
            }
            val deadlines = listOfNotNull(
                schedule.nextEvent(automatic),
                tracker.nextExpiry(now),
                retryAt.takeIf { active && callback == null && it > now }
            )
            deadlines.minOrNull()?.let { deadline ->
                handler.postDelayed(tick, (deadline - now).coerceAtLeast(1))
                if (callback == null) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, alarmIntent)
                }
            }
        } catch (error: SecurityException) {
            Log.e(TAG, "Cannot access Bluetooth", error)
            stopScan()
            publish("permission_required")
            handler.postDelayed(tick, RETRY_MS)
        }
    }

    private fun startScan() {
        val activeScanner = adapter?.bluetoothLeScanner
        if (activeScanner == null) {
            scanError = "Bluetooth scanner unavailable"
            retryAt = SystemClock.elapsedRealtime() + RETRY_MS
            return
        }
        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                try {
                    val record = result.scanRecord ?: return
                    if (record.serviceUuids?.contains(SERVICE_UUID) != true) return
                    val reading = MopekaProtocol.decode(record.getManufacturerSpecificData(MopekaProtocol.MANUFACTURER_ID) ?: return)
                        ?: return
                    val address = result.device.address
                    val receivedAt = SystemClock.elapsedRealtime()
                    handler.post {
                        if (callback !== this) return@post
                        tracker.receive(address, reading, receivedAt)
                        found[address] = PropaneDevice(address, reading, receivedAt)
                        mutableDevices.value = found.values.sortedBy { it.address }
                        refresh()
                    }
                } catch (error: SecurityException) {
                    Log.e(TAG, "Cannot read propane scan result", error)
                    handler.post {
                        if (callback === this) {
                            stopScan()
                            scanError = "Nearby devices permission is required"
                            retryAt = SystemClock.elapsedRealtime() + RETRY_MS
                            refresh()
                        }
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    if (callback !== this) return@post
                    Log.w(TAG, "Propane Bluetooth scan failed ($errorCode)")
                    stopScan()
                    scanError = "Bluetooth scan failed ($errorCode)"
                    retryAt = SystemClock.elapsedRealtime() + RETRY_MS
                    refresh()
                }
            }
        }
        scanner = activeScanner
        callback = scanCallback
        scanError = null
        val filters = listOf(ScanFilter.Builder().setServiceUuid(SERVICE_UUID).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            activeScanner.startScan(filters, settings, scanCallback)
            wakeLock.acquire(ScanSchedule.WINDOW_MS + WAKE_GRACE_MS)
        } catch (error: SecurityException) {
            stopScan()
            throw error
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Could not start propane scan", error)
            stopScan()
            scanError = "Could not start Bluetooth scan"
            retryAt = SystemClock.elapsedRealtime() + RETRY_MS
        }
    }

    private fun stopScan() {
        val oldCallback = callback
        val oldScanner = scanner
        callback = null
        scanner = null
        if (wakeLock.isHeld) wakeLock.release()
        if (oldCallback != null && oldScanner != null) {
            try {
                oldScanner.stopScan(oldCallback)
            } catch (error: SecurityException) {
                Log.e(TAG, "Cannot stop propane Bluetooth scan", error)
            }
        }
    }

    private fun publish(status: String) {
        val now = SystemClock.elapsedRealtime()
        mutableState.value = PropaneState(
            status, if (status == "scan_error") scanError else null,
            tracker.configurations().map { PropaneTankState(it.id, tracker.snapshot(it.id, status, now)) }
        )
    }

    companion object {
        val KEY = TelemetryKey("propane", PropaneState::class)
        private const val TAG = "PropaneModule"
        private const val RETRY_MS = 30_000L
        private const val WAKE_GRACE_MS = 5_000L
        private const val ACTION_WAKE = "com.camperhub.app.PROPANE_SCAN_WAKE"
        private val SERVICE_UUID = ParcelUuid(UUID.fromString("0000fee5-0000-1000-8000-00805f9b34fb"))
    }
}
