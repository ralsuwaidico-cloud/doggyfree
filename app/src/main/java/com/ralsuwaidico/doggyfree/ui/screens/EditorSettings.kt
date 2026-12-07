package com.ralsuwaidico.doggyfree.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.Section
import com.ralsuwaidico.doggyfree.core.Appearance
import com.ralsuwaidico.doggyfree.dashboard.DashPage
import com.ralsuwaidico.doggyfree.dashboard.Dashboard
import com.ralsuwaidico.doggyfree.dashboard.Widget
import com.ralsuwaidico.doggyfree.dashboard.WidgetType
import com.ralsuwaidico.doggyfree.sensors.Permissions
import com.ralsuwaidico.doggyfree.ui.*
import com.ralsuwaidico.doggyfree.warnings.LimitOrigin
import com.ralsuwaidico.doggyfree.warnings.Limits

private val widgetColors = listOf(0xFFFF8A00, 0xFF4FA3FF, 0xFF2ECC71, 0xFFFF4F7A, 0xFFB98CFF, 0xFFFFFFFF)

@Composable
fun EditorScreen(e: Engine, back: () -> Unit) {
    val dashboards by e.dashboards.collectAsState()
    var dashId by remember { mutableStateOf(e.settings.value.lastDashboardId) }
    var pageIdx by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    var pickSensorFor by remember { mutableStateOf<String?>(null) }
    val p = LocalPalette.current
    val dash = dashboards.firstOrNull { it.id == dashId } ?: dashboards.first()
    val page = dash.pages.getOrElse(pageIdx) { dash.pages.first() }
    fun saveDash(d: Dashboard) = e.saveDashboards(dashboards.map { if (it.id == d.id) d else it })
    fun savePage(ws: List<Widget>) = saveDash(dash.copy(pages = dash.pages.mapIndexed { i, pg -> if (i == pageIdx) pg.copy(widgets = ws) else pg }))
    fun upd(id: String, f: (Widget) -> Widget) = savePage(page.widgets.map { if (it.id == id) f(it) else it })
    Screen("Dashboard editor", back) {
        MovingLock(e, "Dashboard editing") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChipRow(dashboards.map { it.name }, setOf(dash.name)) { n -> dashId = dashboards.first { it.name == n }.id; pageIdx = 0; selected = null }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("Duplicate", Modifier.weight(1f)) { val nd = dash.copy(id = "d" + System.currentTimeMillis(), name = dash.name + " copy", builtIn = false); e.saveDashboards(dashboards + nd); dashId = nd.id }
                    SmallButton("New", Modifier.weight(1f)) { val nd = Dashboard("d" + System.currentTimeMillis(), "Dashboard ${dashboards.size + 1}", listOf(DashPage("Page 1", emptyList()))); e.saveDashboards(dashboards + nd); dashId = nd.id }
                    SmallButton("Use while riding", Modifier.weight(1f)) { e.updateSettings { it.copy(lastDashboardId = dash.id) } }
                    if (dashboards.size > 1) SmallButton("Delete", Modifier.weight(1f)) { e.saveDashboards(dashboards - dash); dashId = dashboards.first { it.id != dash.id }.id }
                }
                TextField("Dashboard name", dash.name) { n -> saveDash(dash.copy(name = n)) }
                ChipRow(dash.pages.mapIndexed { i, pg -> "${i + 1}. ${pg.name}" } + "+ Page", setOf("${pageIdx + 1}. ${page.name}")) { l ->
                    if (l == "+ Page") { saveDash(dash.copy(pages = dash.pages + DashPage("Page ${dash.pages.size + 1}", emptyList()))); pageIdx = dash.pages.size }
                    else { pageIdx = l.substringBefore('.').toInt() - 1 }
                }
                if (dash.pages.size > 1) SmallButton("Remove this page") { saveDash(dash.copy(pages = dash.pages.filterIndexed { i, _ -> i != pageIdx })); pageIdx = 0 }
                Label("Preview — tap a widget to edit it. Width is in quarters of the screen.", bold = true)
                pack(page.widgets).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { w ->
                            Box(Modifier.weight(w.w.toFloat()).height((50 * w.h).dp).clip(RoundedCornerShape(10.dp))
                                .background(if (selected == w.id) p.accent.copy(alpha = 0.45f) else p.cardHi).clickable { selected = w.id }.padding(6.dp)) {
                                Label("${w.type.title}\n${w.sensorId?.let { e.reg.def(it)?.name } ?: ""}", size = 12, color = Color(w.color))
                            }
                        }
                        val used = row.sumOf { it.w }; if (used < 4) Spacer(Modifier.weight((4 - used).toFloat()))
                    }
                }
                val sel = page.widgets.firstOrNull { it.id == selected }
                if (sel != null) Card(Modifier.fillMaxWidth(), highlight = p.accent) {
                    Title(sel.type.title)
                    if (sel.type.needsSensor || sel.type == WidgetType.MULTI_GRAPH) SmallButton("Sensor: ${sel.sensorId?.let { e.reg.def(it)?.name } ?: "choose"}", Modifier.fillMaxWidth()) { pickSensorFor = sel.id }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label("Width ${sel.w}", Modifier.weight(1f)); SmallButton("−") { upd(sel.id) { it.copy(w = (it.w - 1).coerceAtLeast(1)) } }; SmallButton("+") { upd(sel.id) { it.copy(w = (it.w + 1).coerceAtMost(4)) } }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label("Height ${sel.h}", Modifier.weight(1f)); SmallButton("−") { upd(sel.id) { it.copy(h = (it.h - 1).coerceAtLeast(1)) } }; SmallButton("+") { upd(sel.id) { it.copy(h = (it.h + 1).coerceAtMost(4)) } }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label("Position", Modifier.weight(1f))
                        SmallButton("◀ Earlier") { val l = page.widgets.toMutableList(); val i = l.indexOfFirst { it.id == sel.id }; if (i > 0) { l.add(i - 1, l.removeAt(i)); savePage(l) } }
                        SmallButton("Later ▶") { val l = page.widgets.toMutableList(); val i = l.indexOfFirst { it.id == sel.id }; if (i < l.size - 1) { l.add(i + 1, l.removeAt(i)); savePage(l) } }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        widgetColors.forEach { c -> Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(Color(c)).clickable { upd(sel.id) { it.copy(color = c) } }) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NumberField("Decimals", sel.decimals?.toDouble(), { d -> upd(sel.id) { it.copy(decimals = d?.toInt()?.coerceIn(0, 4)) } }, Modifier.weight(1f))
                        NumberField("Scale min", sel.scaleMin, { d -> upd(sel.id) { it.copy(scaleMin = d) } }, Modifier.weight(1f))
                        NumberField("Scale max", sel.scaleMax, { d -> upd(sel.id) { it.copy(scaleMax = d) } }, Modifier.weight(1f))
                    }
                    NumberField("Graph window (s)", sel.windowSec.toDouble(), { d -> upd(sel.id) { it.copy(windowSec = (d ?: 60.0).toInt().coerceIn(10, 3600)) } }, Modifier.fillMaxWidth())
                    TextField("Label (optional)", sel.label ?: "") { l -> upd(sel.id) { it.copy(label = l.ifBlank { null }) } }
                    ToggleRow("Visible", sel.visible) { v -> upd(sel.id) { it.copy(visible = v) } }
                    Label("Warning thresholds are set per sensor in Settings → Warning limits and apply to every widget showing that sensor.", size = 12)
                    SmallButton("Delete widget", Modifier.fillMaxWidth()) { savePage(page.widgets.filterNot { it.id == sel.id }); selected = null }
                }
                pickSensorFor?.let { wid ->
                    Card(Modifier.fillMaxWidth()) {
                        Title("Choose sensor"); SmallButton("Cancel") { pickSensorFor = null }
                        val avail = e.reg.availableIds().toSet()
                        e.reg.allDefs().sortedBy { if (it.id in avail) 0 else 1 }.forEach { d ->
                            SmallButton("${d.name}${if (d.id in avail) "  ● live" else ""}", Modifier.fillMaxWidth()) {
                                val w = page.widgets.first { it.id == wid }
                                if (w.type == WidgetType.MULTI_GRAPH && w.sensorId != null) upd(wid) { it.copy(extraSensors = (it.extraSensors + d.id).distinct().take(4)) } else upd(wid) { it.copy(sensorId = d.id) }
                                pickSensorFor = null
                            }
                        }
                    }
                }
                Title("Add widget")
                WidgetType.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { t -> SmallButton(t.title, Modifier.weight(1f)) {
                            val nw = Widget("w" + System.currentTimeMillis(), t, if (t.needsSensor) "speed" else null, w = 2, h = if (t in setOf(WidgetType.CIRCULAR, WidgetType.COMPASS, WidgetType.TRACK, WidgetType.MULTI_GRAPH)) 2 else 1)
                            savePage(page.widgets + nw); selected = nw.id
                        } }
                    }
                }
                SmallButton("Reset all built-in dashboards to defaults", Modifier.fillMaxWidth()) {
                    val defaults = com.ralsuwaidico.doggyfree.dashboard.DefaultDashboards.all
                    e.saveDashboards(defaults.filter { it.builtIn } + dashboards.filter { !it.builtIn })
                }
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun SettingsScreen(e: Engine, back: () -> Unit, go: (Section) -> Unit) {
    val s by e.settings.collectAsState()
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
    Screen("Settings & automation", back) {
        Card(Modifier.fillMaxWidth()) {
            Title("Appearance")
            ChipRow(Appearance.entries.map { it.title }, setOf(s.appearance.title)) { t -> e.updateSettings { it.copy(appearance = Appearance.entries.first { a -> a.title == t }) } }
            ToggleRow("Keep screen on", s.keepScreenOn) { v -> e.updateSettings { it.copy(keepScreenOn = v) } }
            ToggleRow("Screen burn-in protection", s.burnInShift, "Shifts the dashboard a few pixels every minute") { v -> e.updateSettings { it.copy(burnInShift = v) } }
            Label("Automatic switches to high-contrast daylight above about 2,500 lux. Screen brightness follows Samsung's adaptive brightness.", size = 12)
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Ignition & recording")
            ToggleRow("Start with ignition power", s.autoStartOnPower, "Charging power on = start dashboard and connect devices") { v -> e.updateSettings { it.copy(autoStartOnPower = v) } }
            NumberField("Shutdown delay after power off (s)", s.shutdownDelaySec.toDouble(), { v -> e.updateSettings { it.copy(shutdownDelaySec = (v ?: 90.0).toInt().coerceIn(5, 3600)) } }, Modifier.fillMaxWidth())
            ToggleRow("Record rides automatically", s.autoRecord) { v -> e.updateSettings { it.copy(autoRecord = v) } }
            NumberField("Start recording above (km/h)", s.autoRecordSpeedKmh, { v -> e.updateSettings { it.copy(autoRecordSpeedKmh = v ?: 10.0) } }, Modifier.fillMaxWidth())
            NumberField("Lock editing above (km/h)", s.motionLockKmh, { v -> e.updateSettings { it.copy(motionLockKmh = (v ?: 8.0).coerceAtLeast(3.0)) } }, Modifier.fillMaxWidth())
            SmallButton("Run setup wizard again", Modifier.fillMaxWidth()) { go(Section.SETUP) }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Warnings")
            ToggleRow("Announce warnings in the helmet", s.announceWarnings) { v -> e.updateSettings { it.copy(announceWarnings = v) } }
            Label("Warning volume ${(s.warningVolume * 100).toInt()} %")
            androidx.compose.material3.Slider(s.warningVolume, { v -> e.updateSettings { it.copy(warningVolume = v) } }, valueRange = 0.2f..1f)
            SmallButton("Test announcement") { e.media.speak("Caution: coolant temperature test") }
            BigButton("Warning limits", Modifier.fillMaxWidth()) { go(Section.WARNINGS) }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Emergency")
            TextField("Emergency contact name", s.emergencyContactName) { v -> e.updateSettings { it.copy(emergencyContactName = v) } }
            TextField("Emergency contact phone", s.emergencyContactPhone) { v -> e.updateSettings { it.copy(emergencyContactPhone = v) } }
            Label("SOS on the Home screen opens a text message to this contact with your GPS position; you press Send. It depends on mobile coverage and is not a substitute for a satellite messenger or professional emergency equipment. Automatic crash detection is not implemented yet.", size = 12)
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Backup & restore")
            Label("Backs up settings, dashboards, limits, garage, device slots and graph presets. Ride history lives in the app database and is included in Android's own backup.", size = 12)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton("Save backup", Modifier.weight(1f)) { save.launch("doggyfree-backup.json") }
                SmallButton("Restore", Modifier.weight(1f)) { restore.launch(arrayOf("application/json", "*/*")) }
            }
        }
        BigButton("Bluetooth devices", Modifier.fillMaxWidth()) { go(Section.BLUETOOTH) }
        BigButton("Device Lab", Modifier.fillMaxWidth()) { go(Section.LAB) }
        msg?.let { Label(it, bold = true, color = LocalPalette.current.accent) }
        Label("Doggyfree ${com.ralsuwaidico.doggyfree.BuildConfig.VERSION_NAME}", size = 12)
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun WarningLimitsScreen(e: Engine, back: () -> Unit) {
    val limits by e.limits.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val p = LocalPalette.current
    Screen("Warning limits", back) {
        Label("These are YOUR informational limits. Doggyfree has no verified Aprilia safety limits yet; none are presented as manufacturer specifications. Bands show on graphs: green normal, amber caution, red critical.")
        limits.forEach { l ->
            val d = e.reg.def(l.sensorId)
            Card(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) { Body("${d?.name ?: l.sensorId} (${d?.unit ?: ""})", bold = true); Spacer(Modifier.weight(1f)); Label(l.origin.title, size = 11) }
                fun up(f: (Limits) -> Limits) = e.saveLimits(f(l))
                ToggleRow("Enabled", l.enabled) { v -> up { it.copy(enabled = v) } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberField("Upper caution", l.upperWarn, { v -> up { it.copy(upperWarn = v) } }, Modifier.weight(1f))
                    NumberField("Upper critical", l.upperCrit, { v -> up { it.copy(upperCrit = v) } }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberField("Lower caution", l.lowerWarn, { v -> up { it.copy(lowerWarn = v) } }, Modifier.weight(1f))
                    NumberField("Lower critical", l.lowerCrit, { v -> up { it.copy(lowerCrit = v) } }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberField("Rate limit /s", l.rateWarnPerS, { v -> up { it.copy(rateWarnPerS = v) } }, Modifier.weight(1f))
                    NumberField("Hysteresis", l.hysteresis, { v -> up { it.copy(hysteresis = v ?: 0.0) } }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberField("Must persist (s)", l.persistMs / 1000.0, { v -> up { it.copy(persistMs = ((v ?: 0.0) * 1000).toLong()) } }, Modifier.weight(1f))
                    NumberField("Repeat after (s)", l.cooldownMs / 1000.0, { v -> up { it.copy(cooldownMs = ((v ?: 60.0) * 1000).toLong()) } }, Modifier.weight(1f))
                }
                ToggleRow("Announce in helmet", l.announce) { v -> up { it.copy(announce = v) } }
                if (l.source.isNotBlank()) Label(l.source, size = 12)
                SmallButton("Remove limits", color = p.critical.copy(alpha = 0.3f)) { e.removeLimits(l.sensorId) }
            }
        }
        SmallButton(if (adding) "Cancel" else "+ Add limits for a sensor", Modifier.fillMaxWidth()) { adding = !adding }
        if (adding) e.reg.allDefs().filter { it.type.name == "NUMBER" && limits.none { l -> l.sensorId == it.id } }.forEach { d ->
            SmallButton(d.name, Modifier.fillMaxWidth()) { e.saveLimits(Limits(d.id, origin = LimitOrigin.USER, source = "Set by you")); adding = false }
        }
        val history = remember { e.db.events(null).filter { it.type == "warning" }.take(40) }
        Title("Warning history")
        if (history.isEmpty()) Label("No warnings recorded")
        history.forEach { Label("${Fmt.date(it.t)} · ${it.zone} · ${it.detail.substringBefore(" | ")}", maxLines = 2) }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun SetupScreen(e: Engine, activity: ComponentActivity, done: () -> Unit) {
    val ctx = LocalContext.current
    val tick = rememberTick(1500)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { e.onPermissionsGranted() }
    val pm = ctx.getSystemService(PowerManager::class.java)
    Screen("Setup", done) {
        Title("Welcome to Doggyfree")
        Body("Five one-time steps so the dashboard can start by itself when you switch on the Tuareg.")
        @Composable fun step(n: Int, title: String, ok: Boolean, desc: String, action: String, act: () -> Unit) {
            Card(Modifier.fillMaxWidth(), highlight = if (ok) LocalPalette.current.normal else null) {
                Body("$n. $title ${if (ok) "✓" else ""}", bold = true); Label(desc)
                if (!ok) BigButton(action, Modifier.fillMaxWidth()) { act() }
            }
        }
        val missing = remember(tick) { Permissions.missing(ctx) }
        step(1, "Permissions", missing.isEmpty(), "Location (GPS, speed), nearby devices (Bluetooth), notifications.", "Grant") { launcher.launch(Permissions.runtime) }
        val battery = remember(tick) { pm.isIgnoringBatteryOptimizations(ctx.packageName) }
        step(2, "Never sleep", battery, "Stops Samsung from putting Doggyfree to sleep. Also add it to Settings → Battery → Background usage limits → Never sleeping apps.", "Allow") {
            runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))) }
        }
        val overlay = remember(tick) { AndroidSettings.canDrawOverlays(ctx) }
        step(3, "Open automatically", overlay, "Lets Doggyfree bring the dashboard to the front when ignition power comes on ('Appear on top').", "Allow") {
            ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
        }
        val media = remember(tick) { e.media.hasAccess() }
        step(4, "Music & notifications", media, "Lets Doggyfree control Spotify/Apple Music/YouTube Music and show call and message alerts.", "Allow") { e.media.openAccessSettings() }
        val obd = e.bt.slots.collectAsState().value.any { it.category.name == "OBD" && it.address != null }
        step(5, "Pair the OBD adapter", obd, "Plug the ELM327 into the Aprilia diagnostic cable, ignition on. Pair it in Android Bluetooth (PIN usually 1234 or 0000), then assign it to the 'OBD adapter' slot.", "Open Bluetooth devices") {
            activity.startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS))
        }
        Label("Power: Doggyfree treats USB charging power as 'ignition on'. Wire the phone charger to an ignition-switched supply.", size = 12)
        BigButton("Finish", Modifier.fillMaxWidth()) { done() }
    }
}
