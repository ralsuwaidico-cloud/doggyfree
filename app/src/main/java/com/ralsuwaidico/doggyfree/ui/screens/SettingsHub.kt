package com.ralsuwaidico.doggyfree.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.BuildConfig
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.Page
import com.ralsuwaidico.doggyfree.core.Appearance
import com.ralsuwaidico.doggyfree.core.SensorGroup
import com.ralsuwaidico.doggyfree.dashboard.RideLayout
import com.ralsuwaidico.doggyfree.dashboard.ShortNames
import com.ralsuwaidico.doggyfree.dashboard.TileStyle
import com.ralsuwaidico.doggyfree.ui.*
import com.ralsuwaidico.doggyfree.ui.ride.TileGrid

/** One compact settings row: icon, title, current value/summary, chevron. */
@Composable
private fun Row1(icon: ImageVector, title: String, summary: String = "", trailing: String = "›", onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = p.dim, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (summary.isNotBlank()) Text(summary, color = p.dim, fontSize = 11.sp, maxLines = 1)
        }
        Text(trailing, color = p.dim, fontSize = 18.sp)
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Text(title.uppercase(), Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp), color = p.dim, style = Type.label)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.card), content = content)
}

@Composable
private fun Divider() = HorizontalDivider(color = LocalPalette.current.line, modifier = Modifier.padding(start = 48.dp))

/** Expandable inline group used for short settings (appearance, startup, backup, info). */
@Composable
private fun Expand(icon: ImageVector, title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row1(icon, title, summary, if (open) "⌃" else "⌄") { open = !open }
    if (open) Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 14.dp, bottom = 10.dp), content = content)
}

@Composable
fun SettingsHub(e: Engine, back: () -> Unit, open: (Page) -> Unit) {
    val s by e.settings.collectAsState()
    val slots by e.bt.slots.collectAsState()
    val limits by e.limits.collectAsState()
    val g by e.garage.collectAsState()
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(e.backupJson().toByteArray()) } }.onSuccess { msg = "Backup saved" }.onFailure { msg = "Backup failed: ${it.message}" }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { e.restoreJson(ctx.contentResolver.openInputStream(uri)!!.bufferedReader().readText()) }.onSuccess { msg = "Restored $it files — restart the app to apply" }.onFailure { msg = "Restore failed: ${it.message}" }
    }
    Screen("Settings", back) {
        Group("Dashboard") {
            Row1(Icons.Outlined.Dashboard, "Dashboard customization", "8 readings, panels, portrait & landscape") { open(Page.CUSTOMIZE) }
            Divider(); Row1(Icons.Outlined.ShowChart, "Graph preferences", "Main graph preset and time window") { open(Page.GRAPHPREFS) }
            Divider(); Row1(Icons.Outlined.WarningAmber, "Warning & critical limits", "${limits.size} sensors with limits") { open(Page.WARNINGS) }
            Divider(); Row1(Icons.Outlined.ViewQuilt, "Dashboard profiles (advanced)", "Road, Desert, Off-road, Rally, Touring and more") { open(Page.PROFILES) }
            Divider(); Expand(Icons.Outlined.Palette, "Appearance", s.appearance.title) {
                ChipRow(Appearance.entries.map { it.title }, setOf(s.appearance.title)) { t -> e.updateSettings { it.copy(appearance = Appearance.entries.first { a -> a.title == t }) } }
                ToggleRow("Keep screen on", s.keepScreenOn) { v -> e.updateSettings { it.copy(keepScreenOn = v) } }
                ToggleRow("Burn-in protection", s.burnInShift) { v -> e.updateSettings { it.copy(burnInShift = v) } }
                ToggleRow("Map behind track", s.mapBackground, "OpenStreetMap via OpenFreeMap; downloads when online, viewed areas cached for offline use") { v -> e.updateSettings { it.copy(mapBackground = v) } }
                Label("Automatic switches to the high-contrast daylight look above about 2,500 lux.", size = 11)
            }
        }
        Group("Devices & sensors") {
            Row1(Icons.Outlined.Bluetooth, "Bluetooth & connected devices", "${slots.count { it.address != null }} of ${slots.size} slots assigned") { open(Page.BLUETOOTH) }
            Divider(); Row1(Icons.Outlined.Sensors, "Sensors", "All sensors, quality and refresh rates") { open(Page.SENSORS) }
            Divider(); Row1(Icons.Outlined.Headphones, "Audio & music", "Media controls and outputs") { open(Page.MEDIA) }
            Divider(); Row1(Icons.Outlined.RecordVoiceOver, "Helmet & phone", "Helmet audio, warnings, notifications") { open(Page.COMMS) }
            Divider(); Row1(Icons.Outlined.Explore, "Navigation", "Gaia GPS, Google Maps, Waze") { open(Page.NAVPREFS) }
        }
        Group("Riding") {
            Expand(Icons.Outlined.PowerSettingsNew, "Automatic startup & recording", if (s.autoStartOnPower) "Starts with ignition power" else "Manual") {
                ToggleRow("Start with ignition power", s.autoStartOnPower) { v -> e.updateSettings { it.copy(autoStartOnPower = v) } }
                NumberField("Shutdown delay after power off (s)", s.shutdownDelaySec.toDouble(), { v -> e.updateSettings { it.copy(shutdownDelaySec = (v ?: 90.0).toInt().coerceIn(5, 3600)) } }, Modifier.fillMaxWidth())
                ToggleRow("Record rides automatically", s.autoRecord) { v -> e.updateSettings { it.copy(autoRecord = v) } }
                NumberField("Start recording above (km/h)", s.autoRecordSpeedKmh, { v -> e.updateSettings { it.copy(autoRecordSpeedKmh = v ?: 10.0) } }, Modifier.fillMaxWidth())
                NumberField("Lock editing above (km/h)", s.motionLockKmh, { v -> e.updateSettings { it.copy(motionLockKmh = (v ?: 8.0).coerceAtLeast(3.0)) } }, Modifier.fillMaxWidth())
                ToggleRow("Announce warnings in the helmet", s.announceWarnings) { v -> e.updateSettings { it.copy(announceWarnings = v) } }
                Label("Warning volume ${(s.warningVolume * 100).toInt()} %", size = 12)
                Slider(s.warningVolume, { v -> e.updateSettings { it.copy(warningVolume = v) } }, valueRange = 0.2f..1f)
                SmallButton("Run setup wizard again") { open(Page.SETUP) }
            }
            Divider(); Expand(Icons.Outlined.Sos, "Emergency & SOS", s.emergencyContactName.ifBlank { "No contact set" }) {
                TextField("Emergency contact name", s.emergencyContactName) { v -> e.updateSettings { it.copy(emergencyContactName = v) } }
                TextField("Emergency contact phone", s.emergencyContactPhone) { v -> e.updateSettings { it.copy(emergencyContactPhone = v) } }
                SmallButton("Send SOS text now", Modifier.fillMaxWidth(), color = LocalPalette.current.critical.copy(alpha = 0.4f)) { sos(e, ctx) }
                Label("Opens a text to your contact with your GPS position; you press Send. Needs mobile coverage; not a substitute for a satellite messenger.", size = 11)
            }
        }
        Group("Motorcycle") {
            Row1(Icons.Outlined.TwoWheeler, "Motorcycle garage", "${g.active.make} ${g.active.model}") { open(Page.GARAGE) }
            Divider(); Row1(Icons.Outlined.Build, "Maintenance", "Service items and records") { open(Page.MAINTENANCE) }
            Divider(); Row1(Icons.Outlined.MonitorHeart, "Diagnostics", "Fault codes (read-only), warning history, health") { open(Page.DIAGNOSTICS) }
            Divider(); Row1(Icons.Outlined.Science, "Device diagnostics", "Every Bluetooth device, failure log, reports") { open(Page.LAB) }
        }
        Group("Data") {
            Expand(Icons.Outlined.Backup, "Data export & backup", "Backup, restore; rides export from History") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("Save backup", Modifier.weight(1f)) { save.launch("doggyfree-backup.json") }
                    SmallButton("Restore", Modifier.weight(1f)) { restore.launch(arrayOf("application/json", "*/*")) }
                }
                Label("Rides export as CSV, JSON or GPX from each ride in History. Diagnostic reports export from Device diagnostics.", size = 11)
                NumberField("Keep diagnostic events (days)", s.diagRetentionDays.toDouble(), { v -> val d = (v ?: 30.0).toInt().coerceIn(1, 365); e.updateSettings { it.copy(diagRetentionDays = d) }; e.diagLog.retentionDays = d }, Modifier.fillMaxWidth())
            }
            Divider(); Expand(Icons.Outlined.Info, "Application information", "Doggyfree ${BuildConfig.VERSION_NAME}") {
                KV("Version", BuildConfig.VERSION_NAME)
                KV("Motorcycle link", "Read-only OBD (never writes or clears)")
                Label("Your motorcycle's own instruments remain authoritative. Estimated values are labelled EST, simulation SIM.", size = 11)
            }
        }
        msg?.let { Label(it, bold = true, color = LocalPalette.current.accent) }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------- Dashboard customization

@Composable
fun CustomizeScreen(e: Engine, back: () -> Unit, open: (Page) -> Unit) {
    val layouts by e.rideLayouts.collectAsState()
    val presets by e.presets.collectAsState()
    var landscape by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Int?>(null) }
    val layout = if (landscape) layouts.landscape else layouts.portrait
    fun save(l: RideLayout) = e.saveRideLayouts(if (landscape) layouts.copy(landscape = l) else layouts.copy(portrait = l))
    val now = rememberTick(500)
    Screen("Dashboard customization", back) {
        MovingLock(e, "Dashboard customization") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow(listOf("Portrait", "Landscape"), setOf(if (landscape) "Landscape" else "Portrait")) { landscape = it == "Landscape" }
                Label("Tap a reading to replace it.", size = 12)
                TileGrid(e, layout, now, Modifier.fillMaxWidth().height(160.dp)) { i -> picking = i }
                Card(Modifier.fillMaxWidth()) {
                    ToggleRow("Navigation panel", layout.showMap) { v -> save(layout.copy(showMap = v)) }
                    ToggleRow("Graph panel", layout.showGraph) { v -> save(layout.copy(showGraph = v)) }
                    if (layout.showMap && layout.showGraph) {
                        Label("Panel proportion — navigation ${(layout.mapWeight * 100).toInt()} % / graph ${(100 - layout.mapWeight * 100).toInt()} %", size = 12)
                        Slider(layout.mapWeight, { v -> save(layout.copy(mapWeight = v)) }, valueRange = 0.25f..0.75f, steps = 9)
                    }
                    ToggleRow("Bar indicator under readings", layout.tileStyle == TileStyle.VALUE_BAR) { v -> save(layout.copy(tileStyle = if (v) TileStyle.VALUE_BAR else TileStyle.VALUE)) }
                }
                Card(Modifier.fillMaxWidth()) {
                    Title("Graph preset")
                    ChipRow(presets.map { it.name }, setOfNotNull(presets.firstOrNull { it.id == layout.presetId }?.name)) { n -> presets.firstOrNull { it.name == n }?.let { save(layout.copy(presetId = it.id)) } }
                    Title("Time window")
                    val w = listOf("1 min" to 60, "5 min" to 300, "15 min" to 900, "30 min" to 1800)
                    ChipRow(w.map { it.first }, setOfNotNull(w.firstOrNull { it.second == layout.windowSec }?.first)) { l -> save(layout.copy(windowSec = w.first { it.first == l }.second)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("Warning limits", Modifier.weight(1f)) { open(Page.WARNINGS) }
                    SmallButton("Appearance", Modifier.weight(1f)) { open(Page.SETTINGS) }
                    SmallButton("Reset to default", Modifier.weight(1f)) { save(if (landscape) RideLayout(mapWeight = 0.42f) else RideLayout()) }
                }
            }
        }
    }
    picking?.let { slot ->
        val avail = e.reg.availableIds().toSet()
        AlertDialog(onDismissRequest = { picking = null }, confirmButton = { TextButton({ picking = null }) { Text("Cancel") } },
            title = { Text("Reading ${slot + 1}") }, text = {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    SensorGroup.entries.forEach { g ->
                        val defs = e.reg.allDefs().filter { it.group == g }.sortedBy { if (it.id in avail) 0 else 1 }
                        if (defs.isEmpty()) return@forEach
                        item { Text(g.title.uppercase(), style = Type.label, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                        defs.forEach { d ->
                            item {
                                Row(Modifier.fillMaxWidth().clickable {
                                    val t = layout.tiles.toMutableList(); while (t.size < 8) t.add(""); t[slot] = d.id; save(layout.copy(tiles = t)); picking = null
                                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(d.name, fontSize = 14.sp)
                                        Text("${ShortNames.of(d.id, d.name)} · ${d.unit.ifBlank { "—" }}", fontSize = 11.sp)
                                    }
                                    Text(if (d.id in avail) "● live" else "not reporting", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            })
    }
}
