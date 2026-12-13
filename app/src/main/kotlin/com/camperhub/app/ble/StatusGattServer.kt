package com.camperhub.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat

internal class StatusGattServer(
    private val context: Context,
    snapshot: () -> String,
    private val levelReading: () -> LevelProtocol.Reading,
    private val onState: (String) -> Unit
) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val sessions = StatusSnapshotSessions<BluetoothDevice>({ snapshot().toByteArray(Charsets.UTF_8) })
    @Volatile private var server: BluetoothGattServer? = null
    private val advertiser get() = manager?.adapter?.bluetoothLeAdvertiser

    private val advertiseCallback = object : AdvertiseCallback() {
        @SuppressLint("MissingPermission")
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            if (server == null) {
                try {
                    advertiser?.stopAdvertising(this)
                } catch (error: SecurityException) {
                    Log.e(TAG, "Bluetooth permission revoked", error)
                }
                return
            }
            onState("Bluetooth sharing active")
        }

        override fun onStartFailure(errorCode: Int) {
            Log.e(TAG, "Bluetooth advertising failed: $errorCode")
            onState("Bluetooth advertising failed ($errorCode)")
            stop()
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (server == null) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onState("Could not register Bluetooth service ($status)")
                stop()
                return
            }
            try {
                advertiser?.startAdvertising(
                    AdvertiseSettings.Builder()
                        .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                        .setConnectable(true).build(),
                    AdvertiseData.Builder().addServiceUuid(ParcelUuid(StatusProtocol.SERVICE_UUID)).build(),
                    advertiseCallback
                ) ?: run {
                    onState("Bluetooth advertising unavailable")
                    stop()
                }
            } catch (error: SecurityException) {
                Log.e(TAG, "Bluetooth advertising permission missing", error)
                onState("Bluetooth advertising permission missing")
                stop()
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                sessions.remove(device)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            val result = if (characteristic.uuid != StatusProtocol.REQUEST_UUID || preparedWrite || offset != 0) {
                BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
            } else {
                try {
                    sessions.request(device, value)
                    BluetoothGatt.GATT_SUCCESS
                } catch (error: IllegalArgumentException) {
                    Log.w(TAG, "Invalid Bluetooth status request", error)
                    BluetoothGatt.GATT_FAILURE
                } catch (error: IllegalStateException) {
                    Log.e(TAG, "Could not obtain status snapshot", error)
                    BluetoothGatt.GATT_FAILURE
                }
            }
            if (responseNeeded) respond(device, requestId, result, 0, null)
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            if (offset != 0) {
                respond(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null)
                return
            }
            try {
                val value = when (characteristic.uuid) {
                    StatusProtocol.RESPONSE_UUID -> sessions.response(device)
                    LevelProtocol.CHARACTERISTIC_UUID -> LevelProtocol.encode(levelReading())
                    else -> {
                        respond(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null)
                        return
                    }
                }
                respond(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "Invalid Bluetooth status read", error)
                respond(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (server != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
            onState("Nearby devices permission required")
            return
        }
        try {
            val adapter = manager?.adapter
            if (adapter == null || !adapter.isEnabled || !adapter.isMultipleAdvertisementSupported || advertiser == null) {
                onState("Bluetooth advertising unavailable or Bluetooth is off")
                return
            }
            val gatt = manager.openGattServer(context, callback)
            if (gatt == null) {
                onState("Could not open Bluetooth status service")
                return
            }
            server = gatt
            val service = BluetoothGattService(StatusProtocol.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            service.addCharacteristic(BluetoothGattCharacteristic(
                StatusProtocol.REQUEST_UUID, BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            ))
            service.addCharacteristic(BluetoothGattCharacteristic(
                StatusProtocol.RESPONSE_UUID, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            ))
            service.addCharacteristic(BluetoothGattCharacteristic(
                LevelProtocol.CHARACTERISTIC_UUID, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            ))
            onState("Starting Bluetooth sharing")
            if (!gatt.addService(service)) {
                onState("Could not add Bluetooth status service")
                stop()
            }
        } catch (error: SecurityException) {
            Log.e(TAG, "Bluetooth permission missing", error)
            onState("Nearby devices permission required")
            stop()
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        try {
            if (server != null) advertiser?.stopAdvertising(advertiseCallback)
            server?.close()
        } catch (error: SecurityException) {
            Log.e(TAG, "Bluetooth permission revoked while stopping sharing", error)
            onState("Bluetooth permission revoked")
        } finally {
            server = null
            sessions.clear()
        }
    }

    @SuppressLint("MissingPermission")
    private fun respond(device: BluetoothDevice, requestId: Int, status: Int, offset: Int, value: ByteArray?) {
        try {
            if (server?.sendResponse(device, requestId, status, offset, value) != true) {
                Log.w(TAG, "Could not send Bluetooth status response")
            }
        } catch (error: SecurityException) {
            Log.e(TAG, "Bluetooth permission revoked", error)
            onState("Bluetooth permission revoked")
        }
    }

    private companion object {
        const val TAG = "StatusGattServer"
    }
}
