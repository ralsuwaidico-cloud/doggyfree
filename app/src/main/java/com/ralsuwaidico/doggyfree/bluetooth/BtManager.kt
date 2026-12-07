package com.ralsuwaidico.doggyfree.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.ralsuwaidico.doggyfree.core.JsonStore
import com.ralsuwaidico.doggyfree.sensors.Permissions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

@Serializable
enum class DeviceCategory(val title: String) {
    OBD("Motorcycle ECU / OBD2"), BIKE_NATIVE("Motorcycle native Bluetooth"), HELMET_PRIMARY("Primary helmet"),
    HELMET_SECONDARY("Secondary / passenger helmet"), IPHONE("iPhone"), SENSOR("External sensor"),
    HANDLEBAR("Handlebar controller"), OTHER("Unassigned"),
}

@Serializable
enum class Capability(val title: String) {
    OBD_ELM327("ELM327 OBD data"), AUDIO_MEDIA("Media audio (A2DP)"), AUDIO_CALLS("Calls (HFP)"), MEDIA_REMOTE("Media remote (AVRCP)"),
    HEART_RATE("Heart rate (BLE 0x180D)"), BATTERY("Battery level (BLE 0x180F)"), TPMS("Tyre pressure"),
    REMOTE_KEYS("Handlebar remote keys"), ANCS("iPhone notifications (ANCS)"), SERIAL("Serial port (SPP)"), NONE("No usable data yet"),
}

@Serializable
data class DeviceSlot(
    val id: String,
    val label: String,
    val category: DeviceCategory,
    val address: String? = null,
    val deviceName: String? = null,
    val useBle: Boolean = false,
    val autoConnect: Boolean = true,
    val priority: Int = 5,
    val capabilities: Set<Capability> = emptySet(),
    val lastConnectedMs: Long = 0,
    val connections: Int = 0,
)

@Serializable
data class ConnEvent(val timeMs: Long, val slotId: String, val address: String, val event: String)

data class Discovered(
    val address: String,
    val name: String?,
    val classic: Boolean,
    val ble: Boolean,
    val rssi: Int?,
    val bonded: Boolean,
    val majorClass: String,
    val profiles: List<String>,
    val lastSeenMs: Long,
)

data class GattReport(
    val address: String,
    val ok: Boolean,
    val error: String? = null,
    val services: List<Pair<String, List<String>>> = emptyList(),
    val battery: Int? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val capabilities: Set<Capability> = emptySet(),
)

/** Pure Bluetooth decision logic (unit-tested). */
object BtLogic {
    fun guessCapabilities(d: Discovered): Set<Capability> {
        val c = mutableSetOf<Capability>()
        val p = d.profiles.joinToString()
        if ("A2DP" in p) c += Capability.AUDIO_MEDIA
        if ("HFP" in p || "HSP" in p) c += Capability.AUDIO_CALLS
        if ("AVRCP" in p) c += Capability.MEDIA_REMOTE
        if ("SPP" in p) c += Capability.SERIAL
        val n = d.name.orEmpty().uppercase()
        if ("OBD" in n || "ELM" in n || "VLINK" in n || "VEEPEAK" in n || "VGATE" in n) c += Capability.OBD_ELM327
        return c
    }

    /** Slots to reconnect automatically, most important first. */
    fun autoConnectOrder(slots: List<DeviceSlot>): List<DeviceSlot> = slots.filter { it.address != null && it.autoConnect }.sortedBy { it.priority }

    /** Default slot set required by the spec. */
    val requiredCategories = listOf(DeviceCategory.OBD, DeviceCategory.BIKE_NATIVE, DeviceCategory.HELMET_PRIMARY, DeviceCategory.SENSOR,
        DeviceCategory.IPHONE, DeviceCategory.HANDLEBAR)
}

object BtNames {
    private val known = mapOf(
        "1101" to "Serial Port (SPP)", "1108" to "Headset (HSP)", "110A" to "Audio Source", "110B" to "Audio Sink (A2DP)",
        "110C" to "AV Remote Target", "110E" to "AV Remote (AVRCP)", "111E" to "Hands-Free (HFP)", "111F" to "Hands-Free AG",
        "112F" to "Phonebook (PBAP)", "1132" to "Messages (MAP)", "1200" to "PnP Information",
        "180D" to "Heart Rate", "180F" to "Battery", "180A" to "Device Information", "1800" to "Generic Access", "1801" to "Generic Attribute",
        "FFE0" to "UART (likely OBD/serial)", "FFF0" to "UART (likely OBD/serial)", "18F0" to "UART (OBD)",
"1812" to "Human Interface Device (keys/remote)",
    )
    fun short(u: UUID) = u.toString().substring(4, 8).uppercase()
    const val ANCS = "7905f431-b5ce-4e99-a40f-4b1e122d00d0"
    fun name(u: UUID): String = if (u.toString().equals(ANCS, true)) "Apple Notification Center (ANCS)" else known[short(u)] ?: if (u.toString().endsWith("-0000-1000-8000-00805f9b34fb")) "Standard 0x${short(u)}" else "Vendor ${u.toString().take(8)}"
    fun major(c: BluetoothClass?): String = when (c?.majorDeviceClass) {
        BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio / headset"
        BluetoothClass.Device.Major.PHONE -> "Phone"
        BluetoothClass.Device.Major.PERIPHERAL -> "Peripheral"
        BluetoothClass.Device.Major.WEARABLE -> "Wearable"
        BluetoothClass.Device.Major.HEALTH -> "Health"
        BluetoothClass.Device.Major.COMPUTER -> "Computer"
        BluetoothClass.Device.Major.UNCATEGORIZED -> "Uncategorised"
        null -> "Unknown"
        else -> "Other"
    }
}

@SuppressLint("MissingPermission")
class BtManager(private val ctx: Context, private val store: JsonStore, private val scope: CoroutineScope) {
    private val mgr = ctx.getSystemService(BluetoothManager::class.java)
    val adapter: BluetoothAdapter? = mgr?.adapter

    private val _slots = MutableStateFlow(store.load("slots", ListSerializer(DeviceSlot.serializer())) { defaults() })
    val slots: StateFlow<List<DeviceSlot>> = _slots.asStateFlow()
    private val _found = MutableStateFlow<Map<String, Discovered>>(emptyMap())
    val found: StateFlow<Map<String, Discovered>> = _found.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _history = MutableStateFlow(store.load("conn_history", ListSerializer(ConnEvent.serializer())) { emptyList() })
    val history: StateFlow<List<ConnEvent>> = _history.asStateFlow()
    /** Addresses currently connected over an audio profile (helmets, iPhone). */
    private val _audioConnected = MutableStateFlow<Set<String>>(emptySet())
    val audioConnected: StateFlow<Set<String>> = _audioConnected.asStateFlow()
    private val connectedSince = HashMap<String, Long>()

    /** Passive diagnostic hook: (slotId, kind, message, androidCode). */
    var diagListener: ((String, com.ralsuwaidico.doggyfree.diag.DiagKind, String, Int?) -> Unit)? = null
    private fun diag(address: String, kind: com.ralsuwaidico.doggyfree.diag.DiagKind, msg: String, code: Int? = null) {
        val slot = _slots.value.firstOrNull { it.address == address } ?: return
        diagListener?.invoke(slot.id, kind, msg, code)
    }
    /** Addresses the user disconnected on purpose (so the drop is not logged as unexpected). */
    val intentionalDisconnects = mutableSetOf<String>()

    fun bondState(address: String): Boolean? = runCatching { device(address)?.bondState?.let { it == BluetoothDevice.BOND_BONDED } }.getOrNull()
    fun typeOf(address: String): String? = runCatching { when (device(address)?.type) { BluetoothDevice.DEVICE_TYPE_CLASSIC -> "Classic"; BluetoothDevice.DEVICE_TYPE_LE -> "LE"; BluetoothDevice.DEVICE_TYPE_DUAL -> "Dual (Classic + LE)"; else -> null } }.getOrNull()
    fun profilesOf(address: String): List<String> = runCatching { device(address)?.uuids?.map { BtNames.name(it.uuid) } }.getOrNull().orEmpty().ifEmpty { _found.value[address]?.profiles.orEmpty() }
    fun aclConnected(address: String): Boolean = connectedSince.containsKey(address)
    fun rssiOf(address: String): Int? = _found.value[address]?.rssi

    private var a2dp: BluetoothA2dp? = null
    private var hfp: BluetoothHeadset? = null

    val isEnabled get() = adapter?.isEnabled == true

    fun defaults(): List<DeviceSlot> = listOf(
        DeviceSlot("obd", "OBD adapter", DeviceCategory.OBD, priority = 1),
        DeviceSlot("bike", "Tuareg native Bluetooth", DeviceCategory.BIKE_NATIVE, priority = 3),
        DeviceSlot("helmet1", "Rider helmet", DeviceCategory.HELMET_PRIMARY, priority = 2),
        DeviceSlot("helmet2", "Passenger helmet", DeviceCategory.HELMET_SECONDARY, priority = 4),
        DeviceSlot("iphone", "iPhone", DeviceCategory.IPHONE, priority = 3),
        DeviceSlot("sensors", "External sensors", DeviceCategory.SENSOR, priority = 5),
        DeviceSlot("remote", "Handlebar controller", DeviceCategory.HANDLEBAR, priority = 4),
        DeviceSlot("dev1", "Device 1", DeviceCategory.OTHER, priority = 6),
        DeviceSlot("dev2", "Device 2", DeviceCategory.OTHER, priority = 6),
        DeviceSlot("dev3", "Device 3", DeviceCategory.OTHER, priority = 6),
    )

    fun start() {
        val adapter = adapter
        if (!Permissions.hasBluetooth(ctx) || adapter == null) return
        runCatching {
            adapter.getProfileProxy(ctx, proxyListener, BluetoothProfile.A2DP)
            adapter.getProfileProxy(ctx, proxyListener, BluetoothProfile.HEADSET)
            ctx.registerReceiver(rx, IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED); addAction(BluetoothDevice.ACTION_UUID)
            })
        }
        refreshBonded()
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.A2DP) a2dp = proxy as BluetoothA2dp
            if (profile == BluetoothProfile.HEADSET) hfp = proxy as BluetoothHeadset
            refreshAudio()
        }
        override fun onServiceDisconnected(profile: Int) {}
    }

    fun refreshAudio() {
        val set = mutableSetOf<String>()
        runCatching { a2dp?.connectedDevices?.forEach { set += it.address } }
        runCatching { hfp?.connectedDevices?.forEach { set += it.address } }
        _audioConnected.value = set
    }

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev: BluetoothDevice? = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> if (dev != null) {
                    val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { it != Short.MIN_VALUE.toInt() }
                    upsert(dev, classic = true, ble = false, rssi = rssi)
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {}
                BluetoothDevice.ACTION_ACL_CONNECTED -> if (dev != null) onAcl(dev, true)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (dev != null) onAcl(dev, false)
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> if (dev != null) {
                    val now = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1); val prev = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1)
                    if (prev == BluetoothDevice.BOND_BONDING && now == BluetoothDevice.BOND_NONE) diag(dev.address, com.ralsuwaidico.doggyfree.diag.DiagKind.BOND_FAIL, "Pairing did not complete")
                    upsert(dev, classic = true, ble = false, rssi = null)
                }
                BluetoothDevice.ACTION_UUID -> if (dev != null) upsert(dev, classic = true, ble = false, rssi = null)
            }
        }
    }

    private fun onAcl(dev: BluetoothDevice, up: Boolean) {
        val slot = _slots.value.firstOrNull { it.address == dev.address }
        if (up) connectedSince[dev.address] = System.currentTimeMillis() else connectedSince.remove(dev.address)
        if (slot != null) {
            logEvent(slot.id, dev.address, if (up) "connected" else "disconnected")
            val k = when {
                up -> com.ralsuwaidico.doggyfree.diag.DiagKind.CONNECTED
                intentionalDisconnects.remove(dev.address) -> com.ralsuwaidico.doggyfree.diag.DiagKind.DISCONNECTED
                else -> com.ralsuwaidico.doggyfree.diag.DiagKind.UNEXPECTED_DISCONNECT
            }
            diagListener?.invoke(slot.id, k, if (up) "Bluetooth link up" else "Bluetooth link down", null)
            if (up) updateSlot(slot.id) { it.copy(lastConnectedMs = System.currentTimeMillis(), connections = it.connections + 1) }
        }
        scope.launch { delay(1500); refreshAudio() }
    }

    /** Start of the current link, if Doggyfree saw it begin; null when not connected or connected before the app started. */
    fun connectedSinceMs(address: String): Long? = connectedSince[address]

    /** Connected right now: from observed link events, the audio profiles, or Android's own link state (covers links made before the app started). */
    fun isConnectedNow(address: String): Boolean = connectedSince.containsKey(address) || address in _audioConnected.value ||
        runCatching { device(address)?.let { BluetoothDevice::class.java.getMethod("isConnected").invoke(it) as? Boolean } }.getOrNull() == true

    private fun upsert(dev: BluetoothDevice, classic: Boolean, ble: Boolean, rssi: Int?) {
        val old = _found.value[dev.address]
        val profiles = runCatching { dev.uuids?.map { BtNames.name(it.uuid) } }.getOrNull().orEmpty()
        val d = Discovered(
            address = dev.address,
            name = runCatching { dev.name }.getOrNull() ?: old?.name,
            classic = classic || old?.classic == true || dev.type == BluetoothDevice.DEVICE_TYPE_CLASSIC || dev.type == BluetoothDevice.DEVICE_TYPE_DUAL,
            ble = ble || old?.ble == true || dev.type == BluetoothDevice.DEVICE_TYPE_LE || dev.type == BluetoothDevice.DEVICE_TYPE_DUAL,
            rssi = rssi ?: old?.rssi,
            bonded = dev.bondState == BluetoothDevice.BOND_BONDED,
            majorClass = BtNames.major(runCatching { dev.bluetoothClass }.getOrNull()),
            profiles = profiles.ifEmpty { old?.profiles.orEmpty() },
            lastSeenMs = System.currentTimeMillis(),
        )
        _found.update { it + (dev.address to d) }
    }

    fun refreshBonded() {
        if (!Permissions.hasBluetooth(ctx)) return
        runCatching { adapter?.bondedDevices?.forEach { upsert(it, classic = false, ble = false, rssi = null) } }
    }

    private val leCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, r: ScanResult) { upsert(r.device, classic = false, ble = true, rssi = r.rssi) }
    }

    fun scan(seconds: Int = 20) {
        val adapter = adapter
        if (!Permissions.hasBluetooth(ctx)) diagListener?.invoke("system", com.ralsuwaidico.doggyfree.diag.DiagKind.PERMISSION, "Scan blocked: Nearby devices permission missing", null)
        if (!Permissions.hasBluetooth(ctx) || adapter == null || !adapter.isEnabled || _scanning.value) return
        _scanning.value = true
        refreshBonded()
        runCatching { adapter.startDiscovery() }
        runCatching { adapter.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), leCb) }
        scope.launch {
            delay(seconds * 1000L)
            runCatching { adapter.cancelDiscovery() }
            runCatching { adapter.bluetoothLeScanner?.stopScan(leCb) }
            _scanning.value = false
        }
    }

    fun device(address: String): BluetoothDevice? = runCatching { adapter?.getRemoteDevice(address) }.getOrNull()

    fun pair(address: String): Boolean = runCatching { device(address)?.createBond() == true }.getOrDefault(false)

    fun fetchProfiles(address: String) { runCatching { device(address)?.fetchUuidsWithSdp() } }

    fun assign(slotId: String, d: Discovered) {
        val caps = guessCapabilities(d)
        updateSlot(slotId) { it.copy(address = d.address, deviceName = d.name, useBle = d.ble && !d.classic, capabilities = it.capabilities + caps) }
        logEvent(slotId, d.address, "assigned")
    }

    fun guessCapabilities(d: Discovered): Set<Capability> = BtLogic.guessCapabilities(d)

    fun unassign(slotId: String) = updateSlot(slotId) { it.copy(address = null, deviceName = null, capabilities = emptySet()) }

    fun updateSlot(id: String, f: (DeviceSlot) -> DeviceSlot) {
        _slots.update { list -> list.map { if (it.id == id) f(it) else it } }
        persist()
    }

    fun addSlot(label: String) {
        val id = "dev" + System.currentTimeMillis()
        _slots.update { it + DeviceSlot(id, label, DeviceCategory.OTHER, priority = 6) }
        persist()
    }

    fun removeSlot(id: String) { _slots.update { l -> l.filterNot { it.id == id } }; persist() }

    private fun persist() = store.save("slots", ListSerializer(DeviceSlot.serializer()), _slots.value)

    fun logEvent(slotId: String, address: String, event: String) {
        _history.update { (it + ConnEvent(System.currentTimeMillis(), slotId, address, event)).takeLast(500) }
        store.save("conn_history", ListSerializer(ConnEvent.serializer()), _history.value)
    }

    fun slot(category: DeviceCategory) = _slots.value.firstOrNull { it.category == category && it.address != null }

    /** Connect via GATT, list services/characteristics, read battery and device info, then disconnect. */
    suspend fun inspectGatt(address: String): GattReport {
        val dev = device(address) ?: return GattReport(address, false, "Unknown device")
        val done = CompletableDeferred<BluetoothGatt?>()
        val reads = HashMap<UUID, ByteArray>()
        var pending: CompletableDeferred<Unit>? = null
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else if (newState == BluetoothProfile.STATE_DISCONNECTED && !done.isCompleted) {
                    if (status != 0) diag(address, com.ralsuwaidico.doggyfree.diag.DiagKind.CONNECT_FAIL, "GATT connection failed", status)
                    done.complete(null)
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { done.complete(g) }
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                reads[c.uuid] = value; pending?.complete(Unit)
            }
            @Deprecated("pre-33") @Suppress("DEPRECATION")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                reads[c.uuid] = c.value ?: ByteArray(0); pending?.complete(Unit)
            }
        }
        val g = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        val gatt = withTimeoutOrNull(12_000) { done.await() }
        if (gatt == null) { diag(address, com.ralsuwaidico.doggyfree.diag.DiagKind.TIMEOUT, "No GATT connection within 12 s"); runCatching { g.close() }; return GattReport(address, false, "No BLE connection (device may be Classic-only, out of range, or already connected to another phone)") }
        val services = gatt.services.map { s ->
            BtNames.name(s.uuid) to s.characteristics.map { ch ->
                val props = buildList {
                    if (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
                    if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
                    if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-nr")
                    if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
                    if (ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
                }
                "${BtNames.short(ch.uuid)} [${props.joinToString(",")}]"
            }
        }
        suspend fun read(svc: String, chr: String): ByteArray? {
            val s = gatt.services.firstOrNull { BtNames.short(it.uuid) == svc } ?: return null
            val c = s.characteristics.firstOrNull { BtNames.short(it.uuid) == chr } ?: return null
            pending = CompletableDeferred()
            if (!gatt.readCharacteristic(c)) return null
            withTimeoutOrNull(3000) { pending!!.await() }
            return reads[c.uuid]
        }
        val battery = read("180F", "2A19")?.firstOrNull()?.toInt()?.and(0xFF)
        val manu = read("180A", "2A29")?.toString(Charsets.UTF_8)
        val model = read("180A", "2A24")?.toString(Charsets.UTF_8)
        runCatching { gatt.disconnect(); gatt.close() }
        val shorts = gatt.services.map { BtNames.short(it.uuid) }.toSet()
        val caps = buildSet {
            if ("180D" in shorts) add(Capability.HEART_RATE)
            if ("180F" in shorts) add(Capability.BATTERY)
            if ("1812" in shorts) add(Capability.REMOTE_KEYS)
            if (shorts.any { it in setOf("FFE0", "FFF0", "18F0") }) add(Capability.OBD_ELM327)
            if (isEmpty()) add(Capability.NONE)
        }
        return GattReport(address, true, null, services, battery, manu?.trim(), model?.trim(), caps)
    }
}
