package com.ralsuwaidico.doggyfree.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.diag.CheckScope
import com.ralsuwaidico.doggyfree.diag.DeviceDiagnosis
import com.ralsuwaidico.doggyfree.diag.DiagCheck
import com.ralsuwaidico.doggyfree.diag.DiagStatus
import com.ralsuwaidico.doggyfree.ui.*

@Composable
fun statusColor(s: DiagStatus): Color {
    val p = LocalPalette.current
    return when (s) { DiagStatus.PASSED -> p.normal; DiagStatus.FAILED -> p.critical; DiagStatus.WARNING -> p.caution; else -> p.dim }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Text(title.uppercase(), Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp), color = p.dim, style = Type.label)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.card), content = content)
}

/** Universal Device Diagnostics Centre (the Device Lab, extended to every Bluetooth device). */
@Composable
fun DiagCentreScreen(e: Engine, back: () -> Unit, openDevice: (String) -> Unit, openEngineLab: () -> Unit) {
    val p = LocalPalette.current
    val sim by e.simulation.collectAsState()
    val tests by e.diagCenter.tests.collectAsState()
    val tick = rememberTick(3000)
    var include by remember { mutableStateOf(false) }
    val diags = remember(tick, tests, sim) { e.diagCenter.diagnoseAll() }
    val assigned = diags.filter { it.snapshot.slot.address != null }
    val failed = assigned.count { it.overall == DiagStatus.FAILED }; val warn = assigned.count { it.overall == DiagStatus.WARNING }
    val overall = when { failed > 0 -> DiagStatus.FAILED; warn > 0 -> DiagStatus.WARNING; assigned.isEmpty() -> DiagStatus.NOT_TESTED; else -> DiagStatus.PASSED }
    Screen("Device diagnostics", back) {
        if (sim) Text("Simulation mode: ECU, helmet and sensor results below are SIMULATED devices, not hardware evidence.", color = Color(0xFFFF4FD8), fontSize = 12.sp)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(statusColor(overall).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text(when (overall) { DiagStatus.PASSED -> "✓"; DiagStatus.FAILED -> "!"; DiagStatus.WARNING -> "⚠"; else -> "–" }, color = statusColor(overall), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(when (overall) { DiagStatus.PASSED -> "All devices healthy"; DiagStatus.FAILED -> "$failed device${if (failed > 1) "s" else ""} failing"; DiagStatus.WARNING -> "$warn device${if (warn > 1) "s" else ""} need attention"; else -> "No devices assigned" },
                    color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("${assigned.size} assigned · ${e.diagLog.size} events logged", color = p.dim, fontSize = 12.sp)
            }
        }
        Section("Devices") {
            diags.forEachIndexed { i, d ->
                val s = d.snapshot
                Row(Modifier.fillMaxWidth().clickable { openDevice(s.slot.id) }.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (s.slot.address == null) p.dim else statusColor(d.overall)))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(s.slot.label + if (s.simulated) "  · SIM" else "", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        val rel = d.reliability.takeIf { it == DiagStatus.WARNING || it == DiagStatus.FAILED }?.let { "24 h: ${it.title.lowercase()} · " } ?: ""
                        val last = rel + (d.lastFailure?.let { "last failure ${Fmt.time(it.t)}: ${it.kind.lowercase().replace('_', ' ')}" }
                            ?: d.lastSuccess?.let { "last connected ${Fmt.date(it)}" } ?: if (s.slot.address == null) "not assigned" else "never connected")
                        Text(last, color = p.dim, fontSize = 11.sp, maxLines = 1)
                    }
                    StatusChip(if (s.slot.address == null) "Empty" else d.overall.title, if (s.slot.address == null) p.dim else statusColor(d.overall))
                    Text("  ›", color = p.dim, fontSize = 16.sp)
                }
                if (i < diags.size - 1) HorizontalDivider(color = p.line, modifier = Modifier.padding(start = 35.dp))
            }
        }
        Section("Export") {
            Column(Modifier.padding(horizontal = 14.dp)) { ToggleRow("Include identifying details", include, "Off by default: names, addresses, VIN and positions are removed") { include = it } }
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("All devices · text", Modifier.weight(1f)) { e.diagCenter.export(diags, include, json = false, fullApp = false, name = "doggyfree-bluetooth-diagnostics") }
                SmallButton("All devices · JSON", Modifier.weight(1f)) { e.diagCenter.export(diags, include, json = true, fullApp = false, name = "doggyfree-bluetooth-diagnostics") }
            }
            Row(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("Complete app report", Modifier.weight(1f)) { e.diagCenter.export(diags, include, json = false, fullApp = true, name = "doggyfree-full-diagnostics") }
            }
        }
        Section("Recent errors") {
            val errs = remember(tick) { e.diagLog.failures(limit = 12).reversed() }
            if (errs.isEmpty()) Text("No failures recorded.", Modifier.padding(14.dp), color = p.dim, fontSize = 13.sp)
            errs.forEach { ev ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("${Fmt.date(ev.t)} · ${e.bt.slots.value.firstOrNull { it.id == ev.device }?.label ?: ev.device}", color = p.dim, fontSize = 11.sp)
                    Text("${ev.kind.lowercase().replace('_', ' ')}: ${ev.message}${ev.code?.let { " (code $it)" } ?: ""}", color = p.text, fontSize = 13.sp, maxLines = 2)
                }
            }
        }
        Section("Engine & sensors") {
            Row(Modifier.fillMaxWidth().clickable(onClick = openEngineLab).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Engine & sensor lab", color = p.text, fontSize = 14.sp)
                    Text("ECU protocol, PIDs, refresh rates, phone sensors, simulation mode", color = p.dim, fontSize = 11.sp)
                }
                Text("›", color = p.dim, fontSize = 16.sp)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** One device: health, tests, checks with expandable technical detail, recent errors, export. */
@Composable
fun DeviceDiagScreen(e: Engine, slotId: String, back: () -> Unit) {
    val p = LocalPalette.current
    val tests by e.diagCenter.tests.collectAsState()
    val busy by e.diagCenter.busy.collectAsState()
    val tick = rememberTick(2000)
    var include by remember { mutableStateOf(false) }
    val d: DeviceDiagnosis = remember(tick, tests) { e.diagCenter.diagnose(slotId) } ?: run { Screen("Diagnostics", back) { Label("Unknown device") }; return }
    val s = d.snapshot
    val slot = s.slot
    Screen(slot.label, back) {
        if (s.simulated) Text("SIMULATED DEVICE — generated by the app, not measured. These results are not hardware evidence.", color = Color(0xFFFF4FD8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (slot.address == null) "No device assigned" else (slot.deviceName ?: "Unnamed device"), color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("${slot.category.title} · ${s.btType ?: "type unknown"}", color = p.dim, fontSize = 12.sp)
                Text("Last connection started: ${d.lastSuccess?.let { Fmt.date(it) } ?: "never"}", color = p.dim, fontSize = 12.sp)
                Text("Reliability, last 24 h: ${d.reliability.title}", color = statusColor(d.reliability).takeIf { d.reliability == DiagStatus.WARNING || d.reliability == DiagStatus.FAILED } ?: p.dim, fontSize = 12.sp)
                d.lastFailure?.let { Text("Last failure: ${Fmt.date(it.t)} — ${it.message}", color = p.caution, fontSize = 12.sp, maxLines = 2) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("NOW", color = p.dim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                StatusChip(d.current.title, statusColor(d.current))
            }
        }
        if (slot.address != null && !s.simulated) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton(if (busy == slot.id) "Running…" else "Run diagnostics", Modifier.weight(1f)) { e.diagCenter.runDiagnostics(slot) }
                SmallButton("Test connection", Modifier.weight(1f)) { e.diagCenter.testConnection(slot) }
                SmallButton("Test reconnection", Modifier.weight(1f)) { e.diagCenter.testReconnection(slot) }
            }
            if (slot.category == DeviceCategory.HELMET_PRIMARY || slot.category == DeviceCategory.HELMET_SECONDARY)
                SmallButton("Play test warning in helmet", Modifier.fillMaxWidth()) { e.diagCenter.testHelmetAudio(slot) }
            if (slot.category == DeviceCategory.HANDLEBAR) Label("Remote test: press each button on the remote now; presses appear under Button events.", size = 12)
            Label("Tests that interrupt a connection are blocked while moving or recording. Nothing is ever written to the device.", size = 11)
        }
        listOf(CheckScope.CURRENT to "Current state", CheckScope.HISTORY to "History · last 24 h", CheckScope.INFO to "Capabilities").forEach { (scope, title) ->
            val cs = d.checks.filter { it.scope == scope }
            if (cs.isNotEmpty()) Section(title) {
                cs.forEachIndexed { i, c -> CheckRow(c); if (i < cs.size - 1) HorizontalDivider(color = p.line, modifier = Modifier.padding(start = 14.dp)) }
            }
        }
        if (s.events.isNotEmpty()) Section("Recent events") {
            s.events.takeLast(15).reversed().forEach { ev ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
                    Text(Fmt.time(ev.t), color = p.dim, fontSize = 11.sp, modifier = Modifier.width(64.dp))
                    Text("${ev.kind.lowercase().replace('_', ' ')} · ${ev.message}${ev.code?.let { " ($it)" } ?: ""}", color = if (ev.isFailure) p.caution else p.text, fontSize = 12.sp, maxLines = 2)
                }
            }
        }
        Section("Export this device") {
            Column(Modifier.padding(horizontal = 14.dp)) { ToggleRow("Include identifying details", include, "Off: name, address, VIN and positions removed") { include = it } }
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("Report · text", Modifier.weight(1f)) { e.diagCenter.export(listOf(d), include, json = false, fullApp = false, name = "doggyfree-diag-${slot.id}") }
                SmallButton("Report · JSON", Modifier.weight(1f)) { e.diagCenter.export(listOf(d), include, json = true, fullApp = false, name = "doggyfree-diag-${slot.id}") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CheckRow(c: DiagCheck) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable(enabled = c.detail.isNotBlank()) { open = !open }.padding(horizontal = 14.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.title, Modifier.weight(1f), color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            StatusChip(c.status.title, statusColor(c.status))
        }
        Text(c.explanation, color = p.dim, fontSize = 12.sp)
        if (c.suggestion.isNotBlank()) Text(c.suggestion, color = p.text, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        if (c.detail.isNotBlank()) Text(if (open) c.detail else "Technical details ›", color = p.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp),
            fontFamily = if (open) androidx.compose.ui.text.font.FontFamily.Monospace else null)
    }
}
