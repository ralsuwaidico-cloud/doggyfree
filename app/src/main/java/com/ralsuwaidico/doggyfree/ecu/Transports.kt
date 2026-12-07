package com.ralsuwaidico.doggyfree.ecu

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** Bluetooth Classic (SPP / RFCOMM) ELM327, e.g. the common "OBDII" v1.5 adapters. */
@SuppressLint("MissingPermission")
class SppTransport(private val device: BluetoothDevice) : ElmTransport {
    override val name: String = device.name ?: device.address
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override suspend fun open() = withContext(Dispatchers.IO) {
        close()
        val s = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        } catch (e: Exception) {
            // Some clones only accept the insecure channel.
            device.createInsecureRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        }
        socket = s; input = s.inputStream; output = s.outputStream
    }

    override suspend fun exchange(line: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val inp = input ?: error("not connected"); val out = output ?: error("not connected")
        while (inp.available() > 0) inp.read() // drop stale bytes
        out.write((line + "\r").toByteArray(Charsets.US_ASCII)); out.flush()
        val sb = StringBuilder()
        withTimeout(timeoutMs) {
            while (true) {
                if (inp.available() > 0) {
                    val c = inp.read()
                    if (c < 0) error("link closed")
                    if (c.toChar() == '>') break
                    sb.append(c.toChar())
                } else delay(5)
            }
        }
        sb.toString()
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null; input = null; output = null
    }
}

/** BLE UART ELM327 adapters (FFE0/FFE1, FFF0/FFF1+FFF2, 18F0/2AF0+2AF1 and similar). */
@SuppressLint("MissingPermission")
class BleUartTransport(private val ctx: Context, private val device: BluetoothDevice) : ElmTransport {
    override val name: String = device.name ?: device.address
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val buf = StringBuffer()
    private var connected: CompletableDeferred<Unit>? = null
    private var services: CompletableDeferred<Unit>? = null
    private var promptSeen: CompletableDeferred<Unit>? = null

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) { connected?.complete(Unit); g.discoverServices() }
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val e = IllegalStateException("BLE disconnected ($status)")
                connected?.completeExceptionally(e); services?.completeExceptionally(e); promptSeen?.completeExceptionally(e)
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { services?.complete(Unit) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = onBytes(value)
        @Deprecated("pre-33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) = onBytes(c.value ?: ByteArray(0))
    }

    private fun onBytes(b: ByteArray) {
        val s = String(b, Charsets.US_ASCII)
        buf.append(s)
        if (s.contains('>')) promptSeen?.complete(Unit)
    }

    @Suppress("DEPRECATION")
    override suspend fun open() {
        close()
        connected = CompletableDeferred(); services = CompletableDeferred()
        val g = device.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        gatt = g
        withTimeout(10_000) { connected!!.await(); services!!.await() }
        var notify: BluetoothGattCharacteristic? = null
        for (svc in g.services) {
            val n = svc.characteristics.firstOrNull { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 }
            val w = svc.characteristics.firstOrNull { it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 }
            val sid = svc.uuid.toString().substring(4, 8).uppercase()
            if (n != null && w != null && sid in setOf("FFE0", "FFF0", "18F0", "FFB0")) { notify = n; writeChar = w; break }
            if (n != null && w != null && notify == null && !sid.startsWith("18")) { notify = n; writeChar = w }
        }
        val nc = notify ?: error("No UART-style BLE service found; this device is not a BLE OBD adapter")
        g.setCharacteristicNotification(nc, true)
        nc.getDescriptor(CCCD)?.let { d -> d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
        delay(300)
    }

    @Suppress("DEPRECATION")
    override suspend fun exchange(line: String, timeoutMs: Long): String {
        val g = gatt ?: error("not connected"); val w = writeChar ?: error("not connected")
        buf.setLength(0)
        promptSeen = CompletableDeferred()
        val bytes = (line + "\r").toByteArray(Charsets.US_ASCII)
        bytes.toList().chunked(20).forEach { part ->
            w.value = part.toByteArray()
            w.writeType = if (w.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            g.writeCharacteristic(w)
            delay(15)
        }
        withTimeout(timeoutMs) { promptSeen!!.await() }
        return buf.toString().substringBefore('>')
    }

    override fun close() {
        runCatching { gatt?.disconnect(); gatt?.close() }
        gatt = null; writeChar = null
    }
}
