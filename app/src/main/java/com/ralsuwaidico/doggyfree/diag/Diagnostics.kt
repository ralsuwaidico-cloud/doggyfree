package com.ralsuwaidico.doggyfree.diag

import com.ralsuwaidico.doggyfree.bluetooth.Capability
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.DeviceSlot
import com.ralsuwaidico.doggyfree.bluetooth.GattReport
import com.ralsuwaidico.doggyfree.ecu.CommandGuard
import com.ralsuwaidico.doggyfree.ecu.EcuPhase
import com.ralsuwaidico.doggyfree.ecu.EcuStatus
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
    val connectedForMs: Long?,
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
    val overall: DiagStatus get() = when {
        checks.any { it.status == DiagStatus.FAILED } -> DiagStatus.FAILED
        checks.any { it.status == DiagStatus.WARNING } -> DiagStatus.WARNING
        checks.any { it.status == DiagStatus.PASSED } -> DiagStatus.PASSED
        else -> DiagStatus.NOT_TESTED
    }
    val lastSuccess: Long? get() = snapshot.slot.lastConnectedMs.takeIf { it > 0 }
    val lastFailure: DiagEvent? get() = snapshot.events.lastOrNull { it.isFailure }
}

/**
 * Turns a device snapshot into diagnostic checks. Pure Kotlin and unit-tested with simulated devices.
 * Unknown or unexposed information is reported as Unavailable, never as a failure.
 */
object DiagEngine {
    private const val HOUR = 3_600_000L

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
        c += DiagCheck("assigned", "Device assigned", DiagStatus.PASSED, "Assigned as ${slot.category.title}.", "Bluetooth type: ${s.btType ?: "unknown"}")
        c += when (s.bonded) {
            true -> DiagCheck("bond", "Paired / bonded", DiagStatus.PASSED, "The phone and device are paired.")
            false -> if (slot.useBle) DiagCheck("bond", "Paired / bonded", DiagStatus.WARNING, "Not bonded. Many BLE sensors work without bonding.")
                     else DiagCheck("bond", "Paired / bonded", DiagStatus.FAILED, "Not paired with this phone.", suggestion = "Pair it in Android Bluetooth settings, then try again.")
            null -> DiagCheck("bond", "Paired / bonded", DiagStatus.UNAVAILABLE, "Pairing state could not be read.")
        }
        c += when {
            s.aclConnected || s.audioProfileConnected -> DiagCheck("link", "Connected now", DiagStatus.PASSED,
                "Link is up" + (s.connectedForMs?.let { " for ${it / 60_000} min" } ?: "") + ".", s.rssi?.let { "Signal $it dBm" } ?: "Signal strength not reported while connected")
            slot.category == DeviceCategory.OBD && s.ecu?.phase == EcuPhase.POLLING -> DiagCheck("link", "Connected now", DiagStatus.PASSED, "Adapter is connected and polling the ECU.")
            else -> DiagCheck("link", "Connected now", DiagStatus.WARNING, "Not connected at the moment.",
                suggestion = if (slot.category == DeviceCategory.OBD) "Ignition on and adapter plugged in? Then tap Test connection." else "Switch the device on and bring it within a few metres.")
        }
        val recent = s.events.filter { s.now - it.t < 24 * HOUR }
        val drops = recent.count { it.kind == DiagKind.UNEXPECTED_DISCONNECT.name }
        val fails = recent.count { it.kind == DiagKind.CONNECT_FAIL.name || it.kind == DiagKind.TIMEOUT.name || it.kind == DiagKind.RECONNECT_FAIL.name }
        val reconOk = recent.count { it.kind == DiagKind.RECONNECT_OK.name }
        c += when {
            drops == 0 && fails == 0 -> DiagCheck("stability", "Connection stability (24 h)", DiagStatus.PASSED, "No drops or failed connections recorded.")
            drops + fails <= 2 -> DiagCheck("stability", "Connection stability (24 h)", DiagStatus.WARNING, "$drops unexpected disconnections, $fails failed connections, $reconOk successful reconnections.",
                recent.filter { it.isFailure }.takeLast(5).joinToString("\n") { "${it.kind}: ${it.message}" + (it.code?.let { c -> " (code $c)" } ?: "") })
            else -> DiagCheck("stability", "Connection stability (24 h)", DiagStatus.FAILED, "$drops unexpected disconnections, $fails failed connections, $reconOk successful reconnections.",
                recent.filter { it.isFailure }.takeLast(8).joinToString("\n") { "${it.kind}: ${it.message}" + (it.code?.let { c -> " (code $c)" } ?: "") },
                if (recent.any { it.code == 133 }) "Possible cause: Android GATT error 133 usually means the device was busy, out of range, or still connected to another phone or app. Turn it off and on, then retry."
                else "Possible causes: weak signal, adapter power, or interference. Keep the device close and check its power supply.")
        }
        // Profiles / services
        c += if (s.profiles.isEmpty() && s.gatt == null) DiagCheck("profiles", "Profiles and services", DiagStatus.UNAVAILABLE, "Not read yet.", suggestion = "Tap Run diagnostics while the device is on.")
        else DiagCheck("profiles", "Profiles and services", DiagStatus.PASSED, (s.profiles + (s.gatt?.services?.map { it.first } ?: emptyList())).distinct().joinToString().ifBlank { "None reported" },
            s.gatt?.services?.joinToString("\n") { (svc, ch) -> "$svc: ${ch.joinToString()}" } ?: "")
        s.gatt?.battery?.let { c += DiagCheck("battery", "Device battery", if (it < 15) DiagStatus.WARNING else DiagStatus.PASSED, "$it %") }
            ?: run { c += DiagCheck("battery", "Device battery", DiagStatus.UNAVAILABLE, "This device does not report its battery to Android apps.") }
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
                    out += DiagCheck("ecu_pids", "Supported readings (PIDs)", if (e.supportedPids.isNotEmpty()) DiagStatus.PASSED else DiagStatus.WARNING,
                        "${e.supportedPids.size} standard readings reported", e.supportedPids.sorted().joinToString { "%02X".format(it) } +
                            if (e.unsupportedAfterTry.isNotEmpty()) "\nAdvertised but returned no data: " + e.unsupportedAfterTry.joinToString { "%02X".format(it) } else "")
                    val errRate = if (e.requests > 0) (e.errors + e.timeouts).toDouble() / e.requests else 0.0
                    out += DiagCheck("ecu_resp", "Response timing", when { e.requests == 0L -> DiagStatus.NOT_TESTED; errRate > 0.2 -> DiagStatus.FAILED; errRate > 0.05 || e.avgLatencyMs > 400 -> DiagStatus.WARNING; else -> DiagStatus.PASSED },
                        "Average %.0f ms, %d requests, %d errors, %d timeouts".format(e.avgLatencyMs, e.requests, e.errors, e.timeouts), e.lastError)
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

    /** Simulated devices with realistic failures, used for the demo/simulation mode and unit tests. Always marked simulated. */
    fun simulatedSnapshots(now: Long = System.currentTimeMillis()): List<DeviceSnapshot> {
        val obd = DeviceSlot("obd", "OBD adapter", DeviceCategory.OBD, "00:00:00:00:00:01", "SIM ELM327 v1.5", capabilities = setOf(Capability.OBD_ELM327, Capability.SERIAL), lastConnectedMs = now - 120_000, connections = 14)
        val helmet = DeviceSlot("helmet1", "Rider helmet", DeviceCategory.HELMET_PRIMARY, "00:00:00:00:00:02", "SIM Helmet", capabilities = setOf(Capability.AUDIO_MEDIA, Capability.AUDIO_CALLS), lastConnectedMs = now - 600_000, connections = 9)
        val hr = DeviceSlot("sensors", "External sensors", DeviceCategory.SENSOR, "00:00:00:00:00:03", "SIM HR strap", useBle = true, capabilities = setOf(Capability.HEART_RATE, Capability.BATTERY), lastConnectedMs = now - 30_000, connections = 3)
        fun ev(dev: String, kind: DiagKind, msg: String, ago: Long, code: Int? = null) = DiagEvent(now - ago, dev, kind.name, msg, code, simulated = true)
        val ecu = EcuStatus(phase = EcuPhase.POLLING, adapter = "ELM327 v1.5", adapterId = "OBDII", protocol = "ISO 15765-4 (CAN 11/500)", supportedPids = setOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x11, 0x2F, 0x42),
            unsupportedAfterTry = setOf(0x2F), requests = 18_420, errors = 61, timeouts = 12, avgLatencyMs = 74.0, lastError = "010D: Timed out waiting for prompt", reconnects = 1)
        return listOf(
            DeviceSnapshot(obd, true, true, emptyList(), true, "Classic", listOf("Serial Port (SPP)"), true, false, null, 1_800_000, null,
                listOf(ev("obd", DiagKind.TIMEOUT, "010D: Timed out waiting for prompt", 3_000_000), ev("obd", DiagKind.RECONNECT_ATTEMPT, "Link lost: socket closed", 2_900_000),
                    ev("obd", DiagKind.RECONNECT_OK, "Reconnected after 6 s", 2_890_000), ev("obd", DiagKind.NO_DATA, "PID 2F (fuel level) gives no data; dropped from polling", 2_800_000)),
                ecu, mapOf("ecu.rpm" to (4.6 to now - 200)), simulated = true, now = now),
            DeviceSnapshot(helmet, true, true, emptyList(), true, "Dual", listOf("Audio Sink (A2DP)", "Hands-Free (HFP)", "AV Remote (AVRCP)"), true, true, null, 900_000, null,
                listOf(ev("helmet1", DiagKind.UNEXPECTED_DISCONNECT, "Audio link dropped during ride", 5_400_000), ev("helmet1", DiagKind.RECONNECT_OK, "Media audio reconnected", 5_380_000)),
                audioRoutes = listOf(AudioRoute("SIM Helmet", "Bluetooth media (A2DP)", true), AudioRoute("Phone speaker", "Phone speaker", false)), simulated = true, now = now),
            DeviceSnapshot(hr, true, true, emptyList(), false, "LE", emptyList(), true, false, -71, 300_000,
                GattReport("00:00:00:00:00:03", true, null, listOf("Heart Rate" to listOf("2A37 [notify]", "2A38 [read]"), "Battery" to listOf("2A19 [read,notify]")), 12, "SIM", "HR-1", setOf(Capability.HEART_RATE, Capability.BATTERY)),
                listOf(ev("sensors", DiagKind.STALE, "Heart rate stale for 14 s", 1_200_000), ev("sensors", DiagKind.CONNECT_FAIL, "GATT connect failed", 1_250_000, 133),
                    ev("sensors", DiagKind.CONNECT_FAIL, "GATT connect failed", 1_240_000, 133), ev("sensors", DiagKind.TIMEOUT, "Service discovery timed out", 1_230_000)),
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
        r = phone.replace(r, "[number removed]")
        return r
    }

    fun name(name: String?, slot: DeviceSlot, include: Boolean): String = if (include) name ?: "—" else "${slot.category.title} device"
}

data class AppInfo(val version: String, val build: Int, val phone: String, val android: String, val sdk: Int, val permissions: Map<String, Boolean>, val simulation: Boolean)

/** Builds human-readable and JSON reports from diagnoses. */
object DiagReport {
    private val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.UK)
    private fun t(ms: Long) = fmt.format(java.util.Date(ms))

    private fun names(d: List<DeviceDiagnosis>) = d.flatMap { listOfNotNull(it.snapshot.slot.deviceName) + it.snapshot.audioRoutes.filter { r -> r.isBluetooth }.map { r -> r.name } }.distinct()

    fun text(app: AppInfo, diagnoses: List<DeviceDiagnosis>, systemEvents: List<DiagEvent>, include: Boolean, extra: String = ""): String = buildString {
        val nm = names(diagnoses)
        appendLine("DOGGYFREE DIAGNOSTIC REPORT")
        appendLine("Generated ${t(System.currentTimeMillis())} · identifiers ${if (include) "INCLUDED (user choice)" else "redacted"}")
        appendLine("App ${app.version} (build ${app.build}) · ${app.phone} · Android ${app.android} (SDK ${app.sdk})")
        if (app.simulation || diagnoses.any { it.snapshot.simulated }) appendLine("!! CONTAINS SIMULATED DEVICES/RESULTS — not real hardware evidence")
        appendLine("Permissions: " + app.permissions.entries.joinToString { "${it.key.substringAfterLast('.')}=${if (it.value) "granted" else "MISSING"}" })
        diagnoses.forEach { d ->
            val s = d.snapshot
            appendLine()
            appendLine("== ${s.slot.label} [${s.slot.category.title}] — ${d.overall.title.uppercase()}${if (s.simulated) " (SIMULATED)" else ""}")
            appendLine("Device: ${Redactor.name(s.slot.deviceName, s.slot, include)} · address ${Redactor.mac(s.slot.address, include)} · type ${s.btType ?: "unknown"} · bonded ${s.bonded ?: "unknown"}")
            appendLine("Connected now: ${s.aclConnected || s.audioProfileConnected} · last success ${s.slot.lastConnectedMs.takeIf { it > 0 }?.let(::t) ?: "never"} · connections ${s.slot.connections} · auto-reconnect ${s.slot.autoConnect}")
            d.checks.forEach { c ->
                appendLine("  [${c.status.title}] ${c.title}: ${Redactor.text(c.explanation, include, nm)}")
                if (c.detail.isNotBlank()) c.detail.lines().forEach { appendLine("      ${Redactor.text(it, include, nm)}") }
                if (c.suggestion.isNotBlank()) appendLine("      Suggestion: ${c.suggestion}")
            }
            if (s.events.isNotEmpty()) {
                appendLine("  Recent events:")
                s.events.sortedBy { it.t }.takeLast(25).forEach { e -> appendLine("    ${t(e.t)} ${e.kind}${e.code?.let { " code=$it" } ?: ""}: ${Redactor.text(e.message, include, nm)}${if (e.simulated) " (sim)" else ""}") }
            }
        }
        if (systemEvents.isNotEmpty()) {
            appendLine(); appendLine("== System events")
            systemEvents.takeLast(40).forEach { e -> appendLine("  ${t(e.t)} ${e.kind}: ${Redactor.text(e.message, include, nm)}") }
        }
        if (extra.isNotBlank()) { appendLine(); append(Redactor.text(extra, include, nm)) }
        appendLine(); appendLine("Known limits: Android does not let apps connect audio profiles, read helmet volume or use proprietary helmet/motorcycle protocols; battery is shown only for devices exposing the standard Battery service.")
    }

    fun json(app: AppInfo, diagnoses: List<DeviceDiagnosis>, systemEvents: List<DiagEvent>, include: Boolean): String {
        val nm = names(diagnoses)
        val root = buildJsonObject {
            put("generatedAt", System.currentTimeMillis()); put("identifiersIncluded", include)
            put("app", buildJsonObject { put("version", app.version); put("build", app.build); put("phone", app.phone); put("android", app.android); put("sdk", app.sdk); put("simulation", app.simulation)
                put("permissions", JsonObject(app.permissions.mapValues { JsonPrimitive(it.value) })) })
            put("devices", buildJsonArray {
                diagnoses.forEach { d -> val s = d.snapshot
                    add(buildJsonObject {
                        put("slot", s.slot.id); put("label", s.slot.label); put("category", s.slot.category.name); put("overall", d.overall.name); put("simulated", s.simulated)
                        put("device", Redactor.name(s.slot.deviceName, s.slot, include)); put("address", Redactor.mac(s.slot.address, include))
                        put("btType", s.btType ?: "unknown"); put("bonded", s.bonded?.toString() ?: "unknown"); put("connected", s.aclConnected || s.audioProfileConnected)
                        put("lastConnectedMs", s.slot.lastConnectedMs); put("connections", s.slot.connections); put("rssi", s.rssi?.toString() ?: "unavailable")
                        put("profiles", JsonArray(s.profiles.map { JsonPrimitive(it) }))
                        put("checks", JsonArray(d.checks.map { c -> buildJsonObject { put("id", c.id); put("title", c.title); put("status", c.status.name)
                            put("explanation", Redactor.text(c.explanation, include, nm)); put("detail", Redactor.text(c.detail, include, nm)); put("suggestion", c.suggestion) } }))
                        put("events", JsonArray(s.events.takeLast(50).map { e -> buildJsonObject { put("t", e.t); put("kind", e.kind); put("message", Redactor.text(e.message, include, nm))
                            e.code?.let { put("code", it) }; put("simulated", e.simulated) } }))
                    })
                }
            })
            put("systemEvents", JsonArray(systemEvents.takeLast(100).map { e -> buildJsonObject { put("t", e.t); put("kind", e.kind); put("message", Redactor.text(e.message, include, nm)) } }))
        }
        return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), root)
    }
}
