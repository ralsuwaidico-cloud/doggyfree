package com.ralsuwaidico.doggyfree.diag

import com.ralsuwaidico.doggyfree.bluetooth.Capability
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.DeviceSlot
import com.ralsuwaidico.doggyfree.bluetooth.GattReport
import com.ralsuwaidico.doggyfree.ecu.CommandGuard
import com.ralsuwaidico.doggyfree.ecu.EcuPhase
import com.ralsuwaidico.doggyfree.ecu.EcuStatus
import com.ralsuwaidico.doggyfree.ecu.Pids
import com.ralsuwaidico.doggyfree.media.AudioRoute
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
enum class DiagStatus(val title: String) { PASSED("Passed"), FAILED("Failed"), WARNING("Warning"), NOT_TESTED("Not tested"), UNAVAILABLE("Unavailable"), UNSUPPORTED("Unsupported") }

/** CURRENT = state right now; HISTORY = recorded reliability over a period; INFO = capability, not a health verdict. */
@Serializable
enum class CheckScope { CURRENT, HISTORY, INFO }

@Serializable
data class DiagCheck(
    val id: String,
    val title: String,
    val status: DiagStatus,
    /** Plain-language explanation. */
    val explanation: String,
    /** Technical detail, collapsed by default. */
    val detail: String = "",
    /** Practical suggestion; phrased as "possible cause" unless confirmed. */
    val suggestion: String = "",
    val scope: CheckScope = CheckScope.CURRENT,
)

/** Everything known about one device at the moment of diagnosis (built from Android APIs, or simulated). */
data class DeviceSnapshot(
    val slot: DeviceSlot,
    val adapterPresent: Boolean,
    val adapterOn: Boolean,
    val missingPermissions: List<String>,
    val bonded: Boolean?,
    val btType: String?,
    val profiles: List<String>,
    val aclConnected: Boolean,
    val audioProfileConnected: Boolean,
    val rssi: Int?,
    /** When the current link started (epoch ms); null if not connected or it started before the app could observe it. */
    val connectedSinceMs: Long?,
    val gatt: GattReport?,
    val events: List<DiagEvent>,
    val ecu: EcuStatus? = null,
    /** sensorId -> (measured rate Hz, last update ms) for data this device should provide. */
    val dataRates: Map<String, Pair<Double, Long>> = emptyMap(),
    val audioRoutes: List<AudioRoute> = emptyList(),
    val keyEvents: List<DiagEvent> = emptyList(),
    val testResults: List<DiagCheck> = emptyList(),
    val simulated: Boolean = false,
    val now: Long = System.currentTimeMillis(),
)

data class DeviceDiagnosis(val snapshot: DeviceSnapshot, val checks: List<DiagCheck>) {
    private fun worst(cs: List<DiagCheck>) = when {
        cs.any { it.status == DiagStatus.FAILED } -> DiagStatus.FAILED
        cs.any { it.status == DiagStatus.WARNING } -> DiagStatus.WARNING
        cs.any { it.status == DiagStatus.PASSED } -> DiagStatus.PASSED
        else -> DiagStatus.NOT_TESTED
    }
    /** Health right now (connection, permissions, data arriving). Past failures do not lower it. */
    val current: DiagStatus get() = worst(checks.filter { it.scope == CheckScope.CURRENT })
    /** Recorded reliability over the last 24 h (connection drops, failed connections, data gaps). */
    val reliability: DiagStatus get() = worst(checks.filter { it.scope == CheckScope.HISTORY })
    /** Status shown on the device chip: the current health. */
    val overall: DiagStatus get() = current
    val lastSuccess: Long? get() = snapshot.slot.lastConnectedMs.takeIf { it > 0 }
    val lastFailure: DiagEvent? get() = snapshot.events.lastOrNull { it.isFailure }
}

/** Plain duration text, e.g. "45 s", "2 min 05 s", "1 h 07 min". */
fun fmtDuration(ms: Long): String {
    val sec = (ms / 1000).coerceAtLeast(0)
    return when {
        sec < 60 -> "$sec s"
        sec < 3600 -> "%d min %02d s".format(sec / 60, sec % 60)
        else -> "%d h %02d min".format(sec / 3600, (sec % 3600) / 60)
    }
}

/** Local time with explicit UTC offset, e.g. "2026-12-07 23:17:30 +04:00". */
fun fmtTime(ms: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
    val off = tz.getOffset(ms) / 60_000
    val sign = if (off < 0) "-" else "+"
    return java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.UK).apply { timeZone = tz }.format(java.util.Date(ms)) +
        " %s%02d:%02d".format(sign, kotlin.math.abs(off) / 60, kotlin.math.abs(off) % 60)
}

/**
 * Converts ECU session state changes into link events (pure, unit-tested), so the event log and the
 * report counters describe the same things: one event per connect, drop, failed attempt and recovery.
 */
class EcuEventTracker {
    private var prev: EcuStatus? = null
    private var linkUp = false
    private var everUp = false
    fun on(st: EcuStatus): List<Pair<DiagKind, String>> {
        val p = prev; prev = st
        val out = mutableListOf<Pair<DiagKind, String>>()
        if (p == null) { linkUp = st.phase == EcuPhase.POLLING; everUp = linkUp; return out }
        // A new session (user reconnected) starts its counters from zero.
        if (st.reconnects < p.reconnects || (st.phase == EcuPhase.CONNECTING && p.phase in setOf(EcuPhase.STOPPED, EcuPhase.IDLE, EcuPhase.FAILED))) { everUp = false; linkUp = false }
        if (st.reconnects > p.reconnects) {
            out += when {
                linkUp -> DiagKind.UNEXPECTED_DISCONNECT to "ECU link lost: ${st.lastError.ifBlank { "no answer" }}"
                !everUp -> DiagKind.CONNECT_FAIL to st.lastError.ifBlank { "Connection failed" }
                else -> DiagKind.RECONNECT_FAIL to st.lastError.ifBlank { "Reconnection attempt failed" }
            }
            linkUp = false
        }
        if (st.phase == EcuPhase.POLLING && !linkUp) {
            out += if (!everUp) DiagKind.CONNECTED to "ECU answering (${st.protocol.ifBlank { "protocol detected" }})"
                   else DiagKind.RECONNECT_OK to "ECU link restored"
            linkUp = true; everUp = true
        }
        if (st.phase == EcuPhase.STOPPED && linkUp) { out += DiagKind.DISCONNECTED to "ECU link closed by the user"; linkUp = false }
        if (st.timeouts > p.timeouts) out += DiagKind.REQUEST_TIMEOUT to st.lastError.ifBlank { "ECU request timed out" }
        (st.unsupportedAfterTry - p.unsupportedAfterTry).forEach { out += DiagKind.NO_DATA to "PID %02X advertised but returned no data; dropped from polling".format(it) }
        return out
    }
}

/**
 * Turns a device snapshot into diagnostic checks. Pure Kotlin and unit-tested with simulated devices.
 * Unknown or unexposed information is reported as Unavailable, never as a failure.
 */
object DiagEngine {
    private const val HOUR = 3_600_000L
    /** GATT insufficient authentication / encryption / auth failure. */
    private val AUTH_CODES = setOf(5, 15, 137)
    private fun DiagEvent.isIn(set: Set<DiagKind>) = set.any { it.name == kind }
    private fun pl(n: Int) = if (n == 1) "" else "s"
    private fun evLine(e: DiagEvent) = "${fmtTime(e.t)} ${e.kind}${e.code?.let { " (code $it)" } ?: ""}: ${e.message}"

    fun evaluate(s: DeviceSnapshot): DeviceDiagnosis {
        val c = mutableListOf<DiagCheck>()
        val slot = s.slot
        // Phone side
        c += if (!s.adapterPresent) DiagCheck("bt", "Bluetooth on this phone", DiagStatus.UNAVAILABLE, "This device has no Bluetooth adapter (e.g. emulator).")
        else if (!s.adapterOn) DiagCheck("bt", "Bluetooth on this phone", DiagStatus.FAILED, "Bluetooth is switched off.", suggestion = "Switch Bluetooth on in the quick settings.")
        else DiagCheck("bt", "Bluetooth on this phone", DiagStatus.PASSED, "Bluetooth is on.")
        c += if (s.missingPermissions.isEmpty()) DiagCheck("perm", "App permissions", DiagStatus.PASSED, "Nearby devices and location permissions are granted.")
        else DiagCheck("perm", "App permissions", DiagStatus.FAILED, "Missing: ${s.missingPermissions.joinToString { it.substringAfterLast('.') }}.",
            suggestion = "Open Settings › Apps › Doggyfree › Permissions and allow Nearby devices and Location.")
        if (slot.address == null) {
            c += DiagCheck("assigned", "Device assigned", DiagStatus.NOT_TESTED, "No device is assigned to this slot yet.", suggestion = "Open the slot in Bluetooth & devices and tap Assign device.")
            return DeviceDiagnosis(s, c)
        }
        c += DiagCheck("assigned", "Device assigned", DiagStatus.PASSED, "Assigned as ${slot.category.title}.", "Bluetooth type: ${s.btType ?: "unknown"}", scope = CheckScope.INFO)
        val isBle = slot.useBle || s.btType == "LE"
        val authErrors = s.events.filter { it.kind == DiagKind.BOND_FAIL.name || it.code in AUTH_CODES }
        c += when (s.bonded) {
            true -> DiagCheck("bond", "Paired / bonded", DiagStatus.PASSED, "The phone and device are paired.")
            false -> when {
                isBle && authErrors.isEmpty() -> DiagCheck("bond", "Paired / bonded", DiagStatus.PASSED,
                    "Not bonded. Not required: this BLE sensor's standard services work without pairing.", scope = CheckScope.INFO)
                isBle -> DiagCheck("bond", "Paired / bonded", DiagStatus.WARNING, "Not bonded, and the device refused access ${authErrors.size}× (it appears to require pairing).",
                    authErrors.takeLast(5).joinToString("\n") { evLine(it) }, "Pair it in Android Bluetooth settings, then tap Run diagnostics.")
                else -> DiagCheck("bond", "Paired / bonded", DiagStatus.FAILED, "Not paired with this phone. Classic Bluetooth devices must be paired.", suggestion = "Pair it in Android Bluetooth settings, then try again.")
            }
            null -> DiagCheck("bond", "Paired / bonded", DiagStatus.UNAVAILABLE, "Pairing state could not be read.")
        }
        val ecuUp = slot.category == DeviceCategory.OBD && s.ecu?.phase == EcuPhase.POLLING
        val since = if (ecuUp) s.ecu?.connectedSinceMs?.takeIf { it > 0 } else s.connectedSinceMs
        val sinceText = since?.let { " since ${fmtTime(it)} (${fmtDuration(s.now - it)})" } ?: " (link started before Doggyfree was opened; duration unknown)"
        c += when {
            ecuUp -> DiagCheck("link", "Connected now", DiagStatus.PASSED, "Adapter connected and the ECU is answering$sinceText.")
            s.aclConnected || s.audioProfileConnected -> DiagCheck("link", "Connected now", DiagStatus.PASSED, "Link is up$sinceText.",
                s.rssi?.let { "Signal $it dBm (from last scan)" } ?: "Signal strength not reported while connected")
            else -> DiagCheck("link", "Connected now", DiagStatus.WARNING, "Not connected at the moment.",
                suggestion = if (slot.category == DeviceCategory.OBD) "Ignition on and adapter plugged in? Then tap Test connection." else "Switch the device on and bring it within a few metres.")
        }
        // History: counted strictly from recorded link events, and the detail lists exactly the counted events.
        val recent = s.events.filter { s.now - it.t in 0 until 24 * HOUR }.sortedBy { it.t }
        val drops = recent.filter { it.kind == DiagKind.UNEXPECTED_DISCONNECT.name }
        val fails = recent.filter { it.isIn(DiagKind.CONNECT_FAILURES) }
        val oks = recent.filter { it.isIn(DiagKind.SUCCESSFUL_CONNECTIONS) }
        val problems = (drops + fails).sortedBy { it.t }
        val summary = "${drops.size} unexpected disconnection${pl(drops.size)}, ${fails.size} failed connection attempt${pl(fails.size)}, ${oks.size} successful connection${pl(oks.size)} (incl. reconnections) recorded."
        val hint = if (fails.any { it.code == 133 }) "Possible cause: Android GATT error 133 usually means the device was busy, out of range, or still connected to another phone or app. Turn it off and on, then retry."
            else "Possible causes: weak signal, adapter power, or interference. Keep the device close and check its power supply."
        c += DiagCheck("stability", "Connection reliability (last 24 h)",
            when { problems.isEmpty() -> if (oks.isEmpty()) DiagStatus.NOT_TESTED else DiagStatus.PASSED; problems.size <= 2 -> DiagStatus.WARNING; else -> DiagStatus.FAILED },
            if (problems.isEmpty() && oks.isEmpty()) "No connection events recorded in the last 24 h." else summary,
            problems.joinToString("\n") { evLine(it) }, if (problems.size > 2) hint else "", CheckScope.HISTORY)
        val dataIssues = recent.filter { it.isIn(DiagKind.DATA_ISSUES) }
        if (dataIssues.isNotEmpty()) c += DiagCheck("data_history", "Data reliability (last 24 h)", if (dataIssues.size > 5) DiagStatus.FAILED else DiagStatus.WARNING,
            "${dataIssues.size} data problem${pl(dataIssues.size)} recorded while connected: " + dataIssues.groupingBy { it.kind.lowercase().replace('_', ' ') }.eachCount().entries.joinToString { "${it.value} ${it.key}" } + ".",
            dataIssues.takeLast(10).joinToString("\n") { evLine(it) }, scope = CheckScope.HISTORY)
        // Profiles / services
        c += if (s.profiles.isEmpty() && s.gatt == null) DiagCheck("profiles", "Profiles and services", DiagStatus.UNAVAILABLE, "Not read yet.", suggestion = "Tap Run diagnostics while the device is on.", scope = CheckScope.INFO)
        else DiagCheck("profiles", "Profiles and services", DiagStatus.PASSED, (s.profiles + (s.gatt?.services?.map { it.first } ?: emptyList())).distinct().joinToString().ifBlank { "None reported" },
            s.gatt?.services?.joinToString("\n") { (svc, ch) -> "$svc: ${ch.joinToString()}" } ?: "", scope = CheckScope.INFO)
        s.gatt?.battery?.let { c += DiagCheck("battery", "Device battery", if (it < 15) DiagStatus.WARNING else DiagStatus.PASSED, "$it %") }
            ?: run { c += DiagCheck("battery", "Device battery", DiagStatus.UNAVAILABLE, "This device does not report its battery to Android apps.", scope = CheckScope.INFO) }
        c += categoryChecks(s)
        c += s.testResults
        return DeviceDiagnosis(s, c)
    }

    private fun categoryChecks(s: DeviceSnapshot): List<DiagCheck> {
        val out = mutableListOf<DiagCheck>()
        when (s.slot.category) {
            DeviceCategory.OBD -> {
                val e = s.ecu
                if (e == null) out += DiagCheck("ecu", "ECU session", DiagStatus.NOT_TESTED, "No adapter session yet.", suggestion = "Tap Test connection with the ignition on.")
                else {
                    out += DiagCheck("ecu_adapter", "Adapter identification", if (e.adapter.isNotBlank()) DiagStatus.PASSED else DiagStatus.UNAVAILABLE, e.adapter.ifBlank { "Not identified yet" }, e.adapterId)
                    out += DiagCheck("ecu_proto", "Communication protocol", if (e.protocol.isNotBlank()) DiagStatus.PASSED else DiagStatus.UNAVAILABLE, e.protocol.ifBlank { "Not detected yet" })
                    // Advertised = what the ECU says it supports (bitmask replies to 0100/0120/…);
                    // responding = returned valid data to Doggyfree at least once this session.
                    val advertised = e.supportedPids.filter { it % 0x20 != 0 }.sorted()
                    val responding = e.respondingPids.sorted()
                    val noData = e.unsupportedAfterTry.sorted()
                    val notPolled = advertised.filter { it !in Pids.defs }
                    val pending = advertised.filter { it in Pids.defs && it !in responding && it !in noData }
                    fun names(l: List<Int>) = l.joinToString { "%02X %s".format(it, Pids.defs[it]?.name ?: "(no decoder)") }
                    out += DiagCheck("ecu_pids_adv", "Readings advertised by the ECU", if (advertised.isNotEmpty()) DiagStatus.PASSED else DiagStatus.UNAVAILABLE,
                        if (advertised.isEmpty()) "The ECU has not listed its supported readings yet." else "${advertised.size} standard readings advertised (claimed by the ECU, not yet proof of data).",
                        names(advertised), scope = CheckScope.INFO)
                    out += DiagCheck("ecu_pids_ok", "Readings actually responding",
                        when { e.phase != EcuPhase.POLLING && responding.isEmpty() -> DiagStatus.NOT_TESTED; responding.isEmpty() -> DiagStatus.WARNING; noData.isNotEmpty() -> DiagStatus.WARNING; else -> DiagStatus.PASSED },
                        "${responding.size} of ${advertised.size} advertised readings returned valid data" + (if (noData.isNotEmpty()) "; ${noData.size} advertised but returned no data" else "") + ".",
                        buildString {
                            append("Responding: ").append(names(responding).ifBlank { "none yet" })
                            if (noData.isNotEmpty()) append("\nAdvertised, no data (dropped from polling): ").append(names(noData))
                            if (pending.isNotEmpty()) append("\nAdvertised, not yet answered (slow polling tier): ").append(names(pending))
                            if (notPolled.isNotEmpty()) append("\nAdvertised, not read by Doggyfree (no decoder): ").append(notPolled.joinToString { "%02X".format(it) })
                        })
                    val errRate = if (e.requests > 0) (e.errors + e.timeouts).toDouble() / e.requests else 0.0
                    out += DiagCheck("ecu_resp", "Response timing", when { e.requests == 0L -> DiagStatus.NOT_TESTED; errRate > 0.2 -> DiagStatus.FAILED; errRate > 0.05 || e.avgLatencyMs > 400 -> DiagStatus.WARNING; else -> DiagStatus.PASSED },
                        "Average %.0f ms over %d requests this session: %d error replies, %d timed-out requests".format(e.avgLatencyMs, e.requests, e.errors, e.timeouts),
                        "Counters cover the current app session (since the adapter was connected). Request time-outs are data delays, not connection drops.\n" + e.lastError)
                }
                val rpm = s.dataRates["ecu.rpm"]
                out += if (rpm == null) DiagCheck("ecu_rate", "Engine data refresh rate", DiagStatus.NOT_TESTED, "No engine data received yet.")
                else DiagCheck("ecu_rate", "Engine data refresh rate", if (rpm.first >= 2) DiagStatus.PASSED else DiagStatus.WARNING, "RPM updates at %.1f per second".format(rpm.first))
                val blocked = listOf("04", "14FF00", "2E1234", "3101FF00").all { !CommandGuard.isAllowed(it) }
                out += DiagCheck("ecu_safe", "Read-only safety gate", if (blocked) DiagStatus.PASSED else DiagStatus.FAILED,
                    if (blocked) "Clear-codes and all write/control commands are blocked." else "SAFETY GATE FAILED — stop using the ECU link and report this.")
            }
            DeviceCategory.HELMET_PRIMARY, DeviceCategory.HELMET_SECONDARY -> {
                val a2dp = s.profiles.any { "A2DP" in it } || Capability.AUDIO_MEDIA in s.slot.capabilities
                val hfp = s.profiles.any { "HFP" in it || "HSP" in it } || Capability.AUDIO_CALLS in s.slot.capabilities
                out += DiagCheck("audio_profiles", "Audio profiles", when { a2dp -> DiagStatus.PASSED; s.profiles.isEmpty() -> DiagStatus.UNAVAILABLE; else -> DiagStatus.FAILED },
                    listOfNotNull("Media (A2DP)".takeIf { a2dp }, "Calls (HFP)".takeIf { hfp }).joinToString().ifBlank { "No audio profile found" },
                    suggestion = if (!a2dp && s.profiles.isNotEmpty()) "Media audio (A2DP) is required for music and spoken warnings." else "")
                val btOut = s.audioRoutes.filter { it.isBluetooth }
                out += when {
                    btOut.isEmpty() -> DiagCheck("audio_route", "Audio output routing", DiagStatus.WARNING, "Phone audio is not going to any Bluetooth device right now.",
                        s.audioRoutes.joinToString { "${it.name} (${it.type})" }, "Connect the helmet for Media audio in Android Bluetooth settings.")
                    s.audioProfileConnected -> DiagCheck("audio_route", "Audio output routing", DiagStatus.PASSED, "Audio goes to this helmet.", btOut.joinToString { "${it.name} (${it.type})" })
                    else -> DiagCheck("audio_route", "Audio output routing", DiagStatus.WARNING, "Audio goes to another Bluetooth device: ${btOut.joinToString { it.name }}.",
                        suggestion = "Another connected device may be taking the audio. Disconnect it or connect this helmet for media.")
                }
                out += DiagCheck("audio_ctrl", "Helmet volume and intercom", DiagStatus.UNSUPPORTED, "Helmet volume and Mesh/intercom controls are proprietary (Sena/Cardo) and not exposed to Android apps.")
            }
            DeviceCategory.IPHONE -> {
                out += DiagCheck("iphone_services", "Public Bluetooth services", if (s.profiles.isEmpty()) DiagStatus.UNAVAILABLE else DiagStatus.PASSED,
                    s.profiles.joinToString().ifBlank { "Not read yet" })
                out += DiagCheck("iphone_scope", "iPhone integration scope", DiagStatus.UNSUPPORTED, "Notifications, calls and CarPlay-style features are postponed. Standard pairing and connection only.")
            }
            DeviceCategory.SENSOR -> {
                if (s.dataRates.isEmpty()) out += DiagCheck("data", "Sensor data received", DiagStatus.WARNING, "No readings received from this sensor yet.",
                    suggestion = if (Capability.HEART_RATE !in s.slot.capabilities && Capability.TPMS !in s.slot.capabilities) "Doggyfree has a driver only for standard heart-rate sensors (0x180D). Other sensors are inspect-only." else "")
                s.dataRates.forEach { (id, r) ->
                    val age = s.now - r.second
                    out += DiagCheck("data_$id", "Data: $id", if (age > 10_000) DiagStatus.WARNING else DiagStatus.PASSED, "%.1f readings per second, last %d s ago".format(r.first, age / 1000))
                }
            }
            DeviceCategory.HANDLEBAR -> {
                val keys = s.keyEvents.filter { s.now - it.t < HOUR }
                out += if (keys.isEmpty()) DiagCheck("keys", "Button events", DiagStatus.NOT_TESTED, "No button presses received in the last hour.", suggestion = "Open the test and press each remote button once.")
                else DiagCheck("keys", "Button events", DiagStatus.PASSED, "${keys.size} button presses received.", keys.takeLast(10).joinToString("\n") { it.message })
                out += DiagCheck("key_map", "Input mapping", DiagStatus.PASSED, "Rally: Up/Next/Volume+ = +0.01 km, Down/Previous/Volume− = −0.01 km, Play/Enter = reset.")
            }
            DeviceCategory.BIKE_NATIVE -> out += DiagCheck("native", "Motorcycle native Bluetooth", DiagStatus.UNSUPPORTED,
                "Aprilia's own Bluetooth (MIA) uses a proprietary protocol. Doggyfree can show discovery, pairing, profiles and services only.")
            DeviceCategory.OTHER -> out += DiagCheck("generic", "Device functions", DiagStatus.UNAVAILABLE,
                "Unknown device type. Services and characteristics can be inspected; Doggyfree never sends commands to unknown devices.")
        }
        return out
    }

    /**
     * Simulated devices with realistic failures, used for simulation mode, screenshots and unit tests. Always marked simulated.
     * The timelines are internally consistent: "connected since" equals the last successful (re)connection event.
     */
    fun simulatedSnapshots(now: Long = System.currentTimeMillis()): List<DeviceSnapshot> {
        val min = 60_000L
        fun ev(dev: String, kind: DiagKind, msg: String, ago: Long, code: Int? = null) = DiagEvent(now - ago, dev, kind.name, msg, code, simulated = true)
        // OBD: connected 60 min ago, one request time-out, one link drop at 48 min, reconnected 6 s later.
        val obdUp = now - 48 * min + 6_000
        val obd = DeviceSlot("obd", "OBD adapter", DeviceCategory.OBD, "00:00:00:00:00:01", "SIM ELM327 v1.5", capabilities = setOf(Capability.OBD_ELM327, Capability.SERIAL), lastConnectedMs = obdUp, connections = 14)
        val ecu = EcuStatus(phase = EcuPhase.POLLING, adapter = "ELM327 v1.5", adapterId = "OBDII", protocol = "ISO 15765-4 (CAN 11/500)",
            supportedPids = setOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x11, 0x1C, 0x2F, 0x42, 0x20), respondingPids = setOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x11, 0x42),
            unsupportedAfterTry = setOf(0x2F), requests = 18_420, errors = 61, timeouts = 12, avgLatencyMs = 74.0, lastError = "010D: Timed out waiting for prompt", connectedSinceMs = obdUp, reconnects = 1)
        // Helmet: connected 2 h ago, audio dropped 90 min ago, reconnected 20 s later.
        val helmetUp = now - 90 * min + 20_000
        val helmet = DeviceSlot("helmet1", "Rider helmet", DeviceCategory.HELMET_PRIMARY, "00:00:00:00:00:02", "SIM Helmet", capabilities = setOf(Capability.AUDIO_MEDIA, Capability.AUDIO_CALLS), lastConnectedMs = helmetUp, connections = 9)
        // Heart-rate strap (BLE, no bonding needed): two GATT 133 failures and a connection time-out, then connected 20 min ago.
        val hrUp = now - 20 * min
        val hr = DeviceSlot("sensors", "External sensors", DeviceCategory.SENSOR, "00:00:00:00:00:03", "SIM HR strap", useBle = true, capabilities = setOf(Capability.HEART_RATE, Capability.BATTERY), lastConnectedMs = hrUp, connections = 3)
        return listOf(
            DeviceSnapshot(obd, true, true, emptyList(), true, "Classic", listOf("Serial Port (SPP)"), true, false, null, obdUp, null,
                listOf(ev("obd", DiagKind.CONNECTED, "ECU answering (ISO 15765-4 (CAN 11/500))", 60 * min),
                    ev("obd", DiagKind.REQUEST_TIMEOUT, "010D: Timed out waiting for prompt", 50 * min),
                    ev("obd", DiagKind.UNEXPECTED_DISCONNECT, "ECU link lost: socket closed", 48 * min),
                    ev("obd", DiagKind.RECONNECT_OK, "ECU link restored", 48 * min - 6_000),
                    ev("obd", DiagKind.NO_DATA, "PID 2F advertised but returned no data; dropped from polling", 47 * min)),
                ecu, mapOf("ecu.rpm" to (4.6 to now - 200)), simulated = true, now = now),
            DeviceSnapshot(helmet, true, true, emptyList(), true, "Dual (Classic + LE)", listOf("Audio Sink (A2DP)", "Hands-Free (HFP)", "AV Remote (AVRCP)"), true, true, null, helmetUp, null,
                listOf(ev("helmet1", DiagKind.CONNECTED, "Bluetooth link up", 120 * min),
                    ev("helmet1", DiagKind.UNEXPECTED_DISCONNECT, "Bluetooth link down", 90 * min),
                    ev("helmet1", DiagKind.RECONNECT_OK, "Bluetooth link up", 90 * min - 20_000)),
                audioRoutes = listOf(AudioRoute("SIM Helmet", "Bluetooth media (A2DP)", true), AudioRoute("Phone speaker", "Phone speaker", false)), simulated = true, now = now),
            DeviceSnapshot(hr, true, true, emptyList(), false, "LE", emptyList(), true, false, -71, hrUp,
                GattReport("00:00:00:00:00:03", true, null, listOf("Heart Rate" to listOf("2A37 [notify]", "2A38 [read]"), "Battery" to listOf("2A19 [read,notify]")), 12, "SIM", "HR-1", setOf(Capability.HEART_RATE, Capability.BATTERY)),
                listOf(ev("sensors", DiagKind.CONNECT_FAIL, "GATT connection failed", 21 * min, 133),
                    ev("sensors", DiagKind.CONNECT_FAIL, "GATT connection failed", 21 * min - 10_000, 133),
                    ev("sensors", DiagKind.TIMEOUT, "No GATT connection within 12 s", 20 * min + 30_000),
                    ev("sensors", DiagKind.CONNECTED, "Bluetooth link up", 20 * min),
                    ev("sensors", DiagKind.STALE, "Heart rate stopped updating", 12 * min)),
                dataRates = mapOf("ext.hr" to (1.0 to now - 1_500)), simulated = true, now = now),
        )
    }
}

/** Removes identifying data from reports unless the user explicitly includes it. Unit-tested. */
object Redactor {
    private val mac = Regex("\\b([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\\b")
    private val vin = Regex("\\b[A-HJ-NPR-Z0-9]{17}\\b")
    private val coord = Regex("-?\\d{1,3}\\.\\d{4,}")
    private val phone = Regex("\\+?\\d[\\d \\-]{7,}\\d")
    private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val url = Regex("https?://\\S+")
    private val date = Regex("\\d{4}-\\d{2}-\\d{2}")

    fun mac(address: String?, include: Boolean): String = when {
        address == null -> "none"; include -> address
        else -> "device-" + Integer.toHexString(address.uppercase().hashCode()).takeLast(4)
    }

    fun text(s: String, include: Boolean, names: Collection<String> = emptyList()): String {
        if (include) return s
        var r = s
        names.filter { it.length >= 3 }.sortedByDescending { it.length }.forEach { r = r.replace(it, "[device name]") }
        r = mac.replace(r) { mac(it.value, false) }
        r = url.replace(r, "[link removed]")
        r = email.replace(r, "[email removed]")
        r = vin.replace(r, "[VIN removed]")
        r = coord.replace(r, "[position removed]")
        r = phone.replace(r) { if (date.containsMatchIn(it.value)) it.value else "[number removed]" }  // keep report timestamps
        return r
    }

    fun name(name: String?, slot: DeviceSlot, include: Boolean): String = if (include) name ?: "—" else "${slot.category.title} device"
}

data class AppInfo(val version: String, val build: Int, val phone: String, val android: String, val sdk: Int, val permissions: Map<String, Boolean>, val simulation: Boolean,
    val buildType: String = "release", val installedMs: Long = 0, val updatedMs: Long = 0)

/** Builds human-readable and JSON reports from diagnoses. */
object DiagReport {
    private val pretty = Json { prettyPrint = true }
    const val SIM_BANNER = "SIMULATED DEMONSTRATION DATA — generated by the app, NOT measured from real hardware. Do not use as hardware evidence."
    /** Limits of the estimated power/torque figures (also shown in the sensor library). */
    const val POWER_LIMITS = "Power and torque are ESTIMATES, not measurements. Torque = ECU calculated engine load (PID 04) × an approximate full-load torque curve; power = torque × RPM. " +
        "The curve is not a measured dyno curve: it is drawn through only two published figures for the Tuareg 660 (peak torque 70 Nm at 6,500 rpm, peak power 80 hp at 9,250 rpm, editable in Garage) " +
        "with an assumed shape elsewhere. Engine load is the ECU's own airflow-based value, not measured torque, and its scaling varies between ECUs. " +
        "Heat, altitude, fuel, wear, modifications and ride modes are not modelled, and published figures are at the crankshaft, so rear-wheel power is lower. " +
        "Use the figures for trends and comparisons on the same motorcycle, not as absolute values. If the ECU does not report engine load, no power or torque is shown."

    private fun names(d: List<DeviceDiagnosis>) = d.flatMap { listOfNotNull(it.snapshot.slot.deviceName) + it.snapshot.audioRoutes.filter { r -> r.isBluetooth }.map { r -> r.name } }.distinct()
    private fun anySim(app: AppInfo, d: List<DeviceDiagnosis>) = app.simulation || d.any { it.snapshot.simulated }

    fun text(app: AppInfo, diagnoses: List<DeviceDiagnosis>, systemEvents: List<DiagEvent>, include: Boolean, extra: String = "", now: Long = System.currentTimeMillis()): String = buildString {
        val nm = names(diagnoses)
        val sim = anySim(app, diagnoses)
        appendLine(if (sim) "DOGGYFREE DIAGNOSTIC REPORT — SIMULATED DEMONSTRATION" else "DOGGYFREE DIAGNOSTIC REPORT")
        if (sim) { appendLine("!! $SIM_BANNER"); appendLine("!! Devices and lines marked [SIM] are simulated; others were measured on this phone.") }
        appendLine("Generated ${fmtTime(now)} (phone local time; all times below use the same clock and offset)")
        appendLine("Identifiers ${if (include) "INCLUDED (user choice)" else "redacted"}")
        appendLine("App Doggyfree ${app.version} (build ${app.build}, ${app.buildType})" + (if (app.updatedMs > 0) " · installed/updated ${fmtTime(app.updatedMs)}" else ""))
        appendLine("Phone ${app.phone} · Android ${app.android} (SDK ${app.sdk}) · simulation mode ${if (app.simulation) "ON" else "off"}")
        appendLine("Permissions: " + app.permissions.entries.joinToString { "${it.key.substringAfterLast('.')}=${if (it.value) "granted" else "MISSING"}" })
        diagnoses.forEach { d ->
            val s = d.snapshot
            val tag = if (s.simulated) "[SIM] " else ""
            appendLine()
            appendLine("== $tag${s.slot.label} [${s.slot.category.title}]")
            appendLine("   Source: ${if (s.simulated) "SIMULATED — not real hardware" else "measured on this phone"}")
            appendLine("   Current health: ${d.current.title.uppercase()} · Reliability, last 24 h: ${d.reliability.title.uppercase()}")
            appendLine("   Device: ${Redactor.name(s.slot.deviceName, s.slot, include)} · address ${Redactor.mac(s.slot.address, include)} · type ${s.btType ?: "unknown"} · bonded ${s.bonded ?: "unknown"}")
            appendLine("   Last connection started: ${s.slot.lastConnectedMs.takeIf { it > 0 }?.let(::fmtTime) ?: "never"} · lifetime successful connections: ${s.slot.connections} · auto-reconnect ${s.slot.autoConnect}")
            listOf(CheckScope.CURRENT to "Current state", CheckScope.HISTORY to "History (recorded events)", CheckScope.INFO to "Capabilities and information").forEach { (scope, head) ->
                val cs = d.checks.filter { it.scope == scope }
                if (cs.isEmpty()) return@forEach
                appendLine("   -- $head")
                cs.forEach { c ->
                    appendLine("   $tag[${c.status.title}] ${c.title}: ${Redactor.text(c.explanation, include, nm)}")
                    if (c.detail.isNotBlank()) c.detail.lines().filter { it.isNotBlank() }.forEach { appendLine("        ${Redactor.text(it, include, nm)}") }
                    if (c.suggestion.isNotBlank()) appendLine("        Suggestion: ${c.suggestion}")
                }
            }
            if (s.events.isNotEmpty()) {
                appendLine("   -- Event log (oldest first)")
                s.events.sortedBy { it.t }.takeLast(25).forEach { e -> appendLine("   ${if (e.simulated) "[SIM] " else ""}${fmtTime(e.t)} ${e.kind}${e.code?.let { " code=$it" } ?: ""}: ${Redactor.text(e.message, include, nm)}") }
            }
        }
        if (systemEvents.isNotEmpty()) {
            appendLine(); appendLine("== System events")
            systemEvents.sortedBy { it.t }.takeLast(40).forEach { e -> appendLine("   ${fmtTime(e.t)} ${e.kind}: ${Redactor.text(e.message, include, nm)}") }
        }
        if (extra.isNotBlank()) { appendLine(); append(Redactor.text(extra, include, nm)) }
        appendLine()
        appendLine("Notes")
        appendLine("- Current health reflects the moment of the report; reliability counts only link events recorded in the last 24 h. Each counted event is listed under its check.")
        appendLine("- ECU request counters cover the current app session; lifetime connection counts cover the time since the device was assigned.")
        appendLine("- BLE sensors that work without pairing are not marked as a problem when unbonded.")
        appendLine("- Android does not let apps connect audio profiles, read helmet volume or use proprietary helmet/motorcycle protocols; battery is shown only for devices exposing the standard Battery service.")
        appendLine("- $POWER_LIMITS")
        if (sim) appendLine("!! $SIM_BANNER")
    }

    fun json(app: AppInfo, diagnoses: List<DeviceDiagnosis>, systemEvents: List<DiagEvent>, include: Boolean, now: Long = System.currentTimeMillis()): String {
        val nm = names(diagnoses)
        val root = buildJsonObject {
            put("generatedAt", now); put("generatedAtLocal", fmtTime(now)); put("identifiersIncluded", include)
            put("containsSimulatedData", anySim(app, diagnoses))
            if (anySim(app, diagnoses)) put("simulationNotice", SIM_BANNER)
            put("app", buildJsonObject { put("version", app.version); put("build", app.build); put("buildType", app.buildType); put("updatedAt", app.updatedMs)
                put("phone", app.phone); put("android", app.android); put("sdk", app.sdk); put("simulationMode", app.simulation)
                put("permissions", JsonObject(app.permissions.mapValues { JsonPrimitive(it.value) })) })
            put("devices", buildJsonArray {
                diagnoses.forEach { d -> val s = d.snapshot
                    add(buildJsonObject {
                        put("slot", s.slot.id); put("label", s.slot.label); put("category", s.slot.category.name)
                        put("source", if (s.simulated) "SIMULATED" else "MEASURED"); put("simulated", s.simulated)
                        put("currentHealth", d.current.name); put("reliability24h", d.reliability.name)
                        put("device", Redactor.name(s.slot.deviceName, s.slot, include)); put("address", Redactor.mac(s.slot.address, include))
                        put("btType", s.btType ?: "unknown"); put("bonded", s.bonded?.toString() ?: "unknown"); put("connected", s.aclConnected || s.audioProfileConnected || (s.ecu?.phase == EcuPhase.POLLING))
                        put("connectedSince", (if (s.slot.category == DeviceCategory.OBD) s.ecu?.connectedSinceMs?.takeIf { it > 0 } else s.connectedSinceMs) ?: 0L)
                        put("lastConnectionStarted", s.slot.lastConnectedMs); put("lifetimeConnections", s.slot.connections); put("rssi", s.rssi?.toString() ?: "unavailable")
                        put("profiles", JsonArray(s.profiles.map { JsonPrimitive(it) }))
                        s.ecu?.let { e -> put("ecu", buildJsonObject {
                            put("advertisedPids", JsonArray(e.supportedPids.filter { it % 0x20 != 0 }.sorted().map { JsonPrimitive("%02X".format(it)) }))
                            put("respondingPids", JsonArray(e.respondingPids.sorted().map { JsonPrimitive("%02X".format(it)) }))
                            put("advertisedNoDataPids", JsonArray(e.unsupportedAfterTry.sorted().map { JsonPrimitive("%02X".format(it)) }))
                            put("sessionRequests", e.requests); put("sessionErrors", e.errors); put("sessionRequestTimeouts", e.timeouts); put("avgLatencyMs", e.avgLatencyMs)
                        }) }
                        put("checks", JsonArray(d.checks.map { c -> buildJsonObject { put("id", c.id); put("title", c.title); put("scope", c.scope.name); put("status", c.status.name); put("simulated", s.simulated)
                            put("explanation", Redactor.text(c.explanation, include, nm)); put("detail", Redactor.text(c.detail, include, nm)); put("suggestion", c.suggestion) } }))
                        put("events", JsonArray(s.events.sortedBy { it.t }.takeLast(50).map { e -> buildJsonObject { put("t", e.t); put("local", fmtTime(e.t)); put("kind", e.kind); put("message", Redactor.text(e.message, include, nm))
                            e.code?.let { put("code", it) }; put("simulated", e.simulated) } }))
                    })
                }
            })
            put("systemEvents", JsonArray(systemEvents.sortedBy { it.t }.takeLast(100).map { e -> buildJsonObject { put("t", e.t); put("local", fmtTime(e.t)); put("kind", e.kind); put("message", Redactor.text(e.message, include, nm)) } }))
            put("powerTorqueLimitations", POWER_LIMITS)
        }
        return pretty.encodeToString(JsonObject.serializer(), root)
    }
}
