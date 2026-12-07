package com.ralsuwaidico.doggyfree.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ralsuwaidico.doggyfree.BuildConfig
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.Section
import com.ralsuwaidico.doggyfree.core.SourceKind
import com.ralsuwaidico.doggyfree.ecu.Pids
import com.ralsuwaidico.doggyfree.rides.Exporter
import com.ralsuwaidico.doggyfree.ui.*
import java.io.File

/** Hardware validation in the real app: everything here reads real devices, except the clearly marked simulator. */
@Composable
fun DeviceLabScreen(e: Engine, back: () -> Unit, go: (Section) -> Unit) {
    val ctx = LocalContext.current
    val now = rememberTick(1000)
    val ecu by e.ecu.collectAsState()
    val sim by e.simulation.collectAsState()
    val slots by e.bt.slots.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val p = LocalPalette.current
    var dbOk by remember { mutableStateOf<Boolean?>(null) }
    Screen("Device Lab", back) {
        Card(Modifier.fillMaxWidth()) {
            Title("Motorcycle ECU / OBD adapter")
            val s = ecu
            if (s == null) { Label("No OBD adapter session. Assign and connect it in Bluetooth devices."); SmallButton("Bluetooth devices") { go(Section.BLUETOOTH) } }
            else {
                KV("State", s.phase.name); KV("Adapter", s.adapter.ifBlank { "—" }); KV("Adapter ID", s.adapterId.ifBlank { "—" })
                KV("Protocol", s.protocol.ifBlank { "—" }); KV("VIN", s.vin.ifBlank { "not reported" })
                KV("Requests / errors / timeouts", "${s.requests} / ${s.errors} / ${s.timeouts}")
                KV("Average latency", "%.0f ms".format(s.avgLatencyMs)); KV("Reconnects", s.reconnects.toString())
                if (s.connectedSinceMs > 0) KV("Connected for", Fmt.duration(now - s.connectedSinceMs))
                Label("Supported standard PIDs (${s.supportedPids.size}):", bold = true)
                Label(s.supportedPids.sorted().joinToString { pid -> "%02X".format(pid) + (Pids.defs[pid]?.let { " ${it.name}" } ?: "") }.ifBlank { "—" }, size = 12)
                if (s.unsupportedAfterTry.isNotEmpty()) Label("Advertised but returned no data: " + s.unsupportedAfterTry.joinToString { "%02X".format(it) }, size = 12, color = p.caution)
                if (s.lastError.isNotBlank()) Label("Last error: ${s.lastError}", color = p.caution, size = 12)
                Label("Log", bold = true)
                s.log.takeLast(12).forEach { Label(it, size = 11) }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Live sensors — measured refresh rates")
            val states = e.reg.states.value.values.filter { it.available }
            if (states.isEmpty()) Label("Nothing reporting yet.")
            SourceKind.entries.forEach { k ->
                val l = states.filter { it.def.source == k }
                if (l.isNotEmpty()) { Label(k.title, bold = true); l.forEach { st -> KV(st.def.name, "%.1f Hz · %s · %s".format(st.stats.rateHz, st.effectiveQuality(now).label, Fmt.state(st, now))) } }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Phone sensor check")
            val sm = ctx.getSystemService(android.hardware.SensorManager::class.java)
            listOf(android.hardware.Sensor.TYPE_ROTATION_VECTOR to "Rotation vector", android.hardware.Sensor.TYPE_LINEAR_ACCELERATION to "Linear acceleration",
                android.hardware.Sensor.TYPE_GYROSCOPE to "Gyroscope", android.hardware.Sensor.TYPE_MAGNETIC_FIELD to "Magnetometer",
                android.hardware.Sensor.TYPE_PRESSURE to "Barometer", android.hardware.Sensor.TYPE_LIGHT to "Light").forEach { (t, n) ->
                KV(n, sm.getDefaultSensor(t)?.let { "${it.vendor} ${it.name}" } ?: "NOT PRESENT")
            }
            KV("Thermal throttling", if (e.phone.isThermallyThrottled) "ACTIVE — polling reduced" else "no")
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Audio, helmet & iPhone")
            e.media.outputs().forEach { KV(it.name, it.type) }
            slots.filter { it.category.name in setOf("HELMET_PRIMARY", "HELMET_SECONDARY", "IPHONE") }.forEach { s ->
                KV(s.label, if (s.address == null) "unassigned" else if (s.address in audio) "connected (audio profile)" else "not connected")
            }
            SmallButton("Play test announcement", Modifier.fillMaxWidth()) { e.media.speak("Doggyfree test. One, two, three.") }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Storage")
            SmallButton("Check database integrity") { dbOk = e.db.integrityOk() }
            dbOk?.let { Label(if (it) "Database OK" else "Database integrity check FAILED", color = if (it) p.normal else p.critical, bold = true) }
            val crash = File(ctx.filesDir, "last_crash.txt")
            if (crash.exists()) { Label("Last crash:", bold = true); Label(crash.readText().take(600), size = 11) }
        }
        Card(Modifier.fillMaxWidth(), highlight = if (sim) androidx.compose.ui.graphics.Color(0xFFFF4FD8) else null) {
            Title("Simulation mode")
            Label("For development and demonstration only. While on, real devices are disconnected, every value is labelled SIMULATION, rides are tagged as simulated and hidden from statistics. Turn it off before riding.")
            ToggleRow("Simulation mode", sim) { e.setSimulation(it) }
        }
        BigButton("Export diagnostic report", Modifier.fillMaxWidth()) {
            val r = buildString {
                appendLine("Doggyfree ${BuildConfig.VERSION_NAME} diagnostic report — ${Fmt.date(System.currentTimeMillis())}")
                appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Simulation: $sim")
                ecu?.let { s ->
                    appendLine("ECU: ${s.phase} adapter='${s.adapter}' id='${s.adapterId}' protocol='${s.protocol}' VIN='${s.vin}'")
                    appendLine("PIDs: ${s.supportedPids.sorted().joinToString { "%02X".format(it) }} no-data: ${s.unsupportedAfterTry.joinToString { "%02X".format(it) }}")
                    appendLine("Requests ${s.requests} errors ${s.errors} timeouts ${s.timeouts} latency ${"%.0f".format(s.avgLatencyMs)} ms reconnects ${s.reconnects}")
                    appendLine("DTC stored: ${s.dtcs} pending: ${s.pendingDtcs}")
                    s.log.forEach { appendLine("  log: $it") }
                } ?: appendLine("ECU: no session")
                appendLine("Sensors:")
                e.reg.states.value.values.forEach { st -> appendLine("  ${st.def.id}\t${if (st.available) "AVAILABLE" else "unavailable"}\t${"%.2f".format(st.stats.rateHz)} Hz\t${st.effectiveQuality(System.currentTimeMillis())}\t${st.reading?.sourceDevice ?: ""}") }
                appendLine("Bluetooth slots:")
                slots.forEach { appendLine("  ${it.label} [${it.category}] ${it.deviceName ?: ""} ${it.address ?: ""} caps=${it.capabilities}") }
                appendLine("Audio outputs: " + e.media.outputs().joinToString { "${it.name}/${it.type}" })
                appendLine("DB integrity: ${e.db.integrityOk()}")
            }
            Exporter.share(ctx, Exporter.write(ctx, "doggyfree-diagnostics.txt", r), "text/plain")
        }
        Label("Anything validated here (a new sensor reporting) appears automatically in the dashboard editor, graphs and ride recording.", size = 12)
        Spacer(Modifier.height(40.dp))
    }
}
