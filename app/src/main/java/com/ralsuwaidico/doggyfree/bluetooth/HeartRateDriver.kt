package com.ralsuwaidico.doggyfree.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorRegistry
import java.util.UUID

/**
 * Driver for the standard BLE Heart Rate service (0x180D). Example of the modular driver pattern:
 * each driver matches a capability, connects, and publishes into the sensor registry.
 */
@SuppressLint("MissingPermission")
class HeartRateDriver(private val ctx: Context, private val reg: SensorRegistry) {
    private var gatt: BluetoothGatt? = null
    private val hrs = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    private val hrm = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
    private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    fun connect(device: BluetoothDevice) {
        stop()
        gatt = device.connectGatt(ctx, true, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
            }
            @Suppress("DEPRECATION")
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val c = g.getService(hrs)?.getCharacteristic(hrm) ?: return
                g.setCharacteristicNotification(c, true)
                c.getDescriptor(cccd)?.let { it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(it) }
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                parse(value)?.let { reg.publish("ext.hr", it.toDouble(), Quality.LIVE, device.name ?: "HR sensor") }
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    fun stop() { runCatching { gatt?.disconnect(); gatt?.close() }; gatt = null }

    companion object {
        /** Heart Rate Measurement: flags bit0 = 16-bit value. */
        fun parse(v: ByteArray): Int? {
            if (v.size < 2) return null
            val flags = v[0].toInt()
            return if (flags and 1 == 0) v[1].toInt() and 0xFF
            else if (v.size >= 3) (v[1].toInt() and 0xFF) or ((v[2].toInt() and 0xFF) shl 8) else null
        }
    }
}
