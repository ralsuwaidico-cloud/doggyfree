package com.ralsuwaidico.doggyfree.diag

import android.content.Context
import android.content.Intent
import android.os.Build
import com.ralsuwaidico.doggyfree.BuildConfig
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.bluetooth.Capability
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.DeviceSlot
import com.ralsuwaidico.doggyfree.bluetooth.GattReport
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.ecu.EcuPhase
import com.ralsuwaidico.doggyfree.rides.Exporter
import com.ralsuwaidico.doggyfree.sensors.Permissions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Universal Device Diagnostics Centre, built on the same idea as the ECU Device Lab:
 * passive failure logging during normal use, on-demand checks per device, safe tests and exportable reports.
 * Nothing here writes to devices; ECU access stays behind the read-only command gate.
 */
class DiagCenter(private val e: Engine) {
    private val ctx: Context = e.ctx
    private val gattCache = HashMap<String, GattReport>()
    private val _tests = MutableStateFlow<Map<String, List<DiagCheck>>>(emptyMap())
    val tests: StateFlow<Map<String, List<DiagCheck>>> = _tests.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    /** Passive logging: ECU link transitions, stale data and audio routing changes. Low frequency, low cost. */
    fun startPassive() {
        e.bt.diagListener = { id, k, m, c -> e.diagLog.add(id, k, m, c) }
        val missing = Permissions.missing(ctx)
        if (missing.isNotEmpty()) e.diagLog.add("system", DiagKind.PERMISSION, "Missing permissions: " + missing.joinToString { it.substringAfterLast('.') })
        e.scope.launch {
            var prevPhase: EcuPhase? = null; var prevTimeouts = 0L; var prevNoData = emptySet<Int>()
            e.ecu.collect { st ->
                if (st == null) return@collect
                if (prevPhase == EcuPhase.POLLING && st.phase == EcuPhase.RECONNECTING) e.diagLog.add("obd", DiagKind.RECONNECT_ATTEMPT, "ECU link lost: ${st.lastError}")
                if (prevPhase == EcuPhase.RECONNECTING && st.phase == EcuPhase.POLLING) e.diagLog.add("obd", DiagKind.RECONNECT_OK, "ECU link restored (reconnect #${st.reconnects})")
                if ((prevPhase == EcuPhase.CONNECTING || prevPhase == EcuPhase.RECONNECTING) && st.phase == EcuPhase.RECONNECTING && st.lastError.isNotBlank())
                    e.diagLog.add("obd", DiagKind.CONNECT_FAIL, st.lastError)
                if (st.timeouts > prevTimeouts) e.diagLog.add("obd", DiagKind.TIMEOUT, st.lastError.ifBlank { "ECU request timed out" })
                (st.unsupportedAfterTry - prevNoData).forEach { e.diagLog.add("obd", DiagKind.NO_DATA, "PID %02X advertised but returned no data".format(it)) }
                prevPhase = st.phase; prevTimeouts = st.timeouts; prevNoData = st.unsupportedAfterTry
            }
        }
        e.scope.launch {
            val fresh = HashMap<String, Boolean>()
            var lastBtAudio: Boolean? = null
            while (currentCoroutineContext().isActive) {
                delay(5_000)
                if (e.simulation.value) continue
                val now = System.currentTimeMillis()
                e.reg.states.value.values.filter { it.available && (it.def.id.startsWith("ecu.") || it.def.id.startsWith("ext.")) }.forEach { s ->
                    val ok = s.effectiveQuality(now) != Quality.STALE
                    val was = fresh[s.def.id]
                    if (was == true && !ok) e.diagLog.add(if (s.def.id.startsWith("ecu.")) "obd" else "sensors", DiagKind.STALE, "${s.def.name} stopped updating")
                    fresh[s.def.id] = ok
                }
                val bt = e.media.outputs().any { it.isBluetooth }
                if (lastBtAudio != null && bt != lastBtAudio) e.diagLog.add(helmetSlotId(), DiagKind.AUDIO_ROUTE, if (bt) "Audio now routed to Bluetooth" else "Bluetooth audio output lost")
                lastBtAudio = bt
            }
        }
    }

    private fun helmetSlotId() = e.bt.slots.value.firstOrNull { it.category == DeviceCategory.HELMET_PRIMARY }?.id ?: "helmet1"

    fun logKey(keyCode: Int, latencyMs: Long) {
        val slot = e.bt.slots.value.firstOrNull { it.category == DeviceCategory.HANDLEBAR }?.id ?: "remote"
        e.diagLog.add(slot, DiagKind.KEY_EVENT, "${android.view.KeyEvent.keyCodeToString(keyCode)} · ${latencyMs} ms")
    }

    // ------------------------------------------------------------------ snapshots

    fun snapshot(slot: DeviceSlot): DeviceSnapshot {
        val a = slot.address
        val now = System.currentTimeMillis()
        val rates = HashMap<String, Pair<Double, Long>>()
        val states = e.reg.states.value
        val ids = when (slot.category) {
            DeviceCategory.OBD -> listOf("ecu.rpm", "ecu.speed", "ecu.coolant")
            DeviceCategory.SENSOR -> states.keys.filter { it.startsWith("ext.") }
            else -> emptyList()
        }
        ids.forEach { id -> states[id]?.takeIf { it.available && it.reading?.quality != Quality.SIMULATED }?.let { rates[id] = it.stats.rateHz to it.stats.lastUpdateMs } }
        return DeviceSnapshot(
            slot = slot, adapterPresent = e.bt.adapter != null, adapterOn = e.bt.isEnabled, missingPermissions = Permissions.missing(ctx),
            bonded = a?.let { e.bt.bondState(it) }, btType = a?.let { e.bt.typeOf(it) }, profiles = a?.let { e.bt.profilesOf(it) }.orEmpty(),
            aclConnected = a?.let { e.bt.aclConnected(it) } ?: false, audioProfileConnected = a != null && a in e.bt.audioConnected.value,
            rssi = a?.let { e.bt.rssiOf(it) }, connectedForMs = e.bt.connectedForMs(a), gatt = a?.let { gattCache[it] },
            events = e.diagLog.forDevice(slot.id), ecu = if (slot.category == DeviceCategory.OBD) e.ecu.value?.takeIf { !e.simulation.value } else null,
            dataRates = rates, audioRoutes = e.media.outputs(), keyEvents = if (slot.category == DeviceCategory.HANDLEBAR) e.diagLog.forDevice(slot.id).filter { it.kind == DiagKind.KEY_EVENT.name } else emptyList(),
            testResults = _tests.value[slot.id].orEmpty(), simulated = false, now = now,
        )
    }

    /** All device slots. In simulation mode, the ECU, helmet and sensor slots are replaced by clearly-marked simulated devices. */
    fun diagnoseAll(): List<DeviceDiagnosis> {
        val sims = if (e.simulation.value) DiagEngine.simulatedSnapshots().associateBy { it.slot.id } else emptyMap()
        return e.bt.slots.value.map { slot -> DiagEngine.evaluate(sims[slot.id] ?: snapshot(slot)) }
    }

    fun diagnose(slotId: String): DeviceDiagnosis? = diagnoseAll().firstOrNull { it.snapshot.slot.id == slotId }

    // ------------------------------------------------------------------ active tests (safe, non-destructive)

    private fun record(slotId: String, c: DiagCheck) {
        _tests.update { m -> m + (slotId to ((m[slotId].orEmpty().filterNot { it.id == c.id }) + c)) }
        e.diagLog.add(slotId, DiagKind.TEST_RESULT, "${c.title}: ${c.status.title} — ${c.explanation}")
    }

    private fun movingBlock(slotId: String, title: String): Boolean {
        val moving = (e.reg.value("speed") ?: e.reg.value("gps.speed") ?: 0.0) > e.settings.value.motionLockKmh
        if (moving) record(slotId, DiagCheck("t_" + title.lowercase().replace(' ', '_'), title, DiagStatus.NOT_TESTED, "Not run while riding. Stop the motorcycle to run this test."))
        return moving
    }

    /** Read profiles (SDP) and, for BLE devices, inspect GATT services. Read-only. */
    fun runDiagnostics(slot: DeviceSlot) = e.scope.launch {
        val a = slot.address ?: return@launch
        if (movingBlock(slot.id, "Run diagnostics")) return@launch
        _busy.value = slot.id
        e.bt.fetchProfiles(a)
        val ble = slot.useBle || e.bt.typeOf(a)?.contains("LE") == true
        if (ble && slot.category != DeviceCategory.OBD) {
            val r = e.bt.inspectGatt(a)
            if (r.ok) gattCache[a] = r
            record(slot.id, DiagCheck("t_gatt", "BLE service inspection", if (r.ok) DiagStatus.PASSED else DiagStatus.FAILED,
                if (r.ok) "${r.services.size} services, capabilities: ${r.capabilities.joinToString { it.title }}" else (r.error ?: "Inspection failed"),
                r.services.joinToString("\n") { (s, c) -> "$s: ${c.joinToString()}" }))
        }
        delay(1500)
        _busy.value = null
    }

    fun testConnection(slot: DeviceSlot) = e.scope.launch {
        val a = slot.address ?: return@launch
        if (movingBlock(slot.id, "Test connection")) return@launch
        _busy.value = slot.id
        val t0 = System.currentTimeMillis()
        when {
            slot.category == DeviceCategory.OBD -> {
                if (e.ecu.value?.phase != EcuPhase.POLLING) e.connectEcu(a, slot.useBle)
                val ok = withTimeoutOrNull(20_000) { while (e.ecu.value?.phase != EcuPhase.POLLING) delay(250); true } == true
                record(slot.id, DiagCheck("t_conn", "Test connection", if (ok) DiagStatus.PASSED else DiagStatus.FAILED,
                    if (ok) "ECU answering after ${(System.currentTimeMillis() - t0) / 1000} s." else "No ECU answer within 20 s: ${e.ecu.value?.lastError ?: ""}",
                    suggestion = if (ok) "" else "Possible causes: ignition off, adapter not powered, wrong cable, or adapter paired to another phone."))
            }
            slot.useBle || Capability.HEART_RATE in slot.capabilities -> {
                val r = e.bt.inspectGatt(a); if (r.ok) gattCache[a] = r
                record(slot.id, DiagCheck("t_conn", "Test connection", if (r.ok) DiagStatus.PASSED else DiagStatus.FAILED,
                    if (r.ok) "BLE connection made in ${(System.currentTimeMillis() - t0) / 1000.0} s." else (r.error ?: "Could not connect")))
            }
            else -> {
                // Android apps cannot open audio/serial profiles on behalf of the system; report the real link state instead.
                val up = e.bt.aclConnected(a) || a in e.bt.audioConnected.value
                record(slot.id, DiagCheck("t_conn", "Test connection", if (up) DiagStatus.PASSED else DiagStatus.WARNING,
                    if (up) "Device is connected to this phone." else "Device is not connected.",
                    suggestion = if (up) "" else "Connect it from Android Bluetooth settings; apps are not allowed to connect audio devices directly."))
            }
        }
        _busy.value = null
    }

    fun testReconnection(slot: DeviceSlot) = e.scope.launch {
        val a = slot.address ?: return@launch
        if (movingBlock(slot.id, "Test reconnection")) return@launch
        if (e.recording.value.rideId != null) { record(slot.id, DiagCheck("t_reconn", "Test reconnection", DiagStatus.NOT_TESTED, "Not run during a recorded ride (it would interrupt data).")); return@launch }
        _busy.value = slot.id
        if (slot.category == DeviceCategory.OBD) {
            e.disconnectEcu(); delay(1500)
            val t0 = System.currentTimeMillis(); e.connectEcu(a, slot.useBle)
            val ok = withTimeoutOrNull(25_000) { while (e.ecu.value?.phase != EcuPhase.POLLING) delay(250); true } == true
            record(slot.id, DiagCheck("t_reconn", "Test reconnection", if (ok) DiagStatus.PASSED else DiagStatus.FAILED,
                if (ok) "Disconnected and reconnected in ${(System.currentTimeMillis() - t0) / 1000.0} s." else "Did not reconnect within 25 s.",
                e.ecu.value?.lastError ?: ""))
        } else record(slot.id, DiagCheck("t_reconn", "Test reconnection", DiagStatus.UNSUPPORTED,
            "Android does not let apps disconnect and reconnect this kind of device. Automatic reconnections are recorded in the event log instead."))
        _busy.value = null
    }

    /** Helmet: spoken test through the current audio route (no SCO/call link is opened). */
    fun testHelmetAudio(slot: DeviceSlot) {
        if (movingBlock(slot.id, "Audio test")) return
        val route = e.media.outputs().firstOrNull { it.isBluetooth }
        e.media.speak("Doggyfree helmet test. Caution, coolant temperature.")
        record(slot.id, DiagCheck("t_audio", "Spoken warning test", if (route != null) DiagStatus.PASSED else DiagStatus.WARNING,
            if (route != null) "Played to ${route.name}. Confirm you heard it in the helmet." else "Played on the phone speaker — no Bluetooth audio output connected.",
            "Volume ${e.media.volumeLevel().first}/${e.media.volumeLevel().second}"))
    }

    // ------------------------------------------------------------------ reports

    fun appInfo() = AppInfo(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.RELEASE ?: "?", Build.VERSION.SDK_INT,
        Permissions.runtime.associateWith { it !in Permissions.missing(ctx) }, e.simulation.value)

    fun export(diags: List<DeviceDiagnosis>, include: Boolean, json: Boolean, fullApp: Boolean, name: String) {
        val system = e.diagLog.all().filter { it.device == "system" }
        val extra = if (fullApp) buildString {
            appendLine("== Application")
            e.ecu.value?.let { s -> appendLine("ECU phase ${s.phase}, protocol ${s.protocol}, PIDs ${s.supportedPids.sorted().joinToString { "%02X".format(it) }}"); s.log.takeLast(30).forEach { appendLine("  ecu: $it") } }
            appendLine("Sensors reporting: " + e.reg.availableIds().joinToString())
            e.reg.states.value.values.filter { it.available }.forEach { appendLine("  ${it.def.id} ${"%.1f".format(it.stats.rateHz)} Hz ${it.effectiveQuality(System.currentTimeMillis())}") }
            appendLine("DB integrity: ${runCatching { e.db.integrityOk() }.getOrDefault(false)}")
            val crash = java.io.File(ctx.filesDir, "last_crash.txt"); if (crash.exists()) { appendLine("Last crash:"); appendLine(crash.readText().take(3000)) }
        } else ""
        val content = if (json) DiagReport.json(appInfo(), diags, system, include) else DiagReport.text(appInfo(), diags, system, include, extra)
        val file = Exporter.write(ctx, "$name.${if (json) "json" else "txt"}", content)
        Exporter.share(ctx, file, if (json) "application/json" else "text/plain")
    }
}
