package com.ralsuwaidico.doggyfree.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.GraphPreset
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp

@Composable
fun GraphsTab(e: Engine) {
    val p = LocalPalette.current
    val presets by e.presets.collectAsState()
    var selected by remember { mutableStateOf(listOf("speed", "ecu.rpm")) }
    var windowSec by remember { mutableIntStateOf(60) }
    var normalized by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var pausedAt by remember { mutableLongStateOf(0L) }
    var offsetMs by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableIntStateOf(250) }
    var showPicker by remember { mutableStateOf(false) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    val tick = rememberTick(refresh.toLong())
    val end = (if (paused) pausedAt else tick) - offsetMs
    val start = end - windowSec * 1000L
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var presetName by remember { mutableStateOf("Custom") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Dropdown(presetName, presets.map { it.name }, Modifier.weight(1f)) { n -> presets.firstOrNull { it.name == n }?.let { pr -> presetName = pr.name; selected = pr.sensors; normalized = pr.normalized; windowSec = pr.windowSec; offsetMs = 0; paused = false } }
            IconChip(if (paused) "▶" else "⏸") { if (!paused) pausedAt = System.currentTimeMillis(); paused = !paused }
            IconChip("⟲", active = offsetMs == 0L && !paused) { offsetMs = 0; paused = false }
        }
        val windows = listOf("30s" to 30, "1m" to 60, "5m" to 300, "15m" to 900, "30m" to 1800, "1h" to 3600)
        Segmented(windows.map { it.first }, windows.firstOrNull { it.second == windowSec }?.first) { l -> windowSec = windows.first { it.first == l }.second; offsetMs = 0 }
        Segmented(listOf("Own scales", "Normalised 0–100 %"), if (normalized) "Normalised 0–100 %" else "Own scales") { normalized = it.startsWith("Normalised") }
        val series = selected.mapIndexedNotNull { i, id ->
            val d = e.reg.def(id) ?: return@mapIndexedNotNull null
            Series(com.ralsuwaidico.doggyfree.dashboard.ShortNames.of(id, d.name), d.unit, SeriesColors[i % SeriesColors.size], e.reg.history(id, start - 1000).filter { it.first <= end + 1000 }, d.scaleMin, d.scaleMax)
        }
        val zoomPan: (Float, Float) -> Unit = { zoom, pan ->
            windowSec = (windowSec / zoom).toInt().coerceIn(10, 7200)
            if (pan != 0f) { if (!paused) { paused = true; pausedAt = System.currentTimeMillis() }; offsetMs = (offsetMs - (pan * windowSec * 1000).toLong()).coerceAtLeast(0) }
        }
        Column(Modifier.fillMaxWidth().height((110 * series.size.coerceIn(1, 4) + 30).dp.coerceAtMost(440.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(p.card).padding(10.dp)) {
            if (normalized) {
                FlowLegendInline(series)
                Text("Each line scaled 0–100 % of its own range", color = p.dim, fontSize = 10.sp)
                LineChart(series.map { it.copy(min = null, max = null) }, start, end, Modifier.fillMaxSize(), normalized = true, cursorMs = cursor, onTap = { cursor = it }, onZoomPan = zoomPan)
            } else {
                val lanes = series.mapIndexed { i, sr ->
                    val id = selected[i]; val st = e.reg.states.value[id]; val lim = e.warnings.limits(id)
                    Lane(sr, lim, Fmt.state(st, tick), st?.reading?.value?.let { v -> lim?.let { e.warnings.zoneOf(it, v).first } } ?: com.ralsuwaidico.doggyfree.warnings.Zone.NORMAL)
                }
                StackedChart(lanes, start, end, Modifier.fillMaxSize(), cursorMs = cursor, onTap = { cursor = it }, onZoomPan = zoomPan)
            }
        }
        series.forEachIndexed { i, s ->
            val id = selected[i]
            val pts = s.points.filter { it.first in start..end }
            val vals = pts.map { it.second }
            val st = e.reg.states.value[id]
            val rate = if (pts.size >= 2) (pts.last().second - pts[pts.size - 2].second) / ((pts.last().first - pts[pts.size - 2].first).coerceAtLeast(1) / 1000.0) else null
            val roll = vals.takeLast(10).takeIf { it.isNotEmpty() }?.average()
            val trend = if (vals.size >= 20) vals.takeLast(10).average() - vals.dropLast(10).takeLast(10).average() else null
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).background(p.card).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(s.color))
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(s.label, color = p.text, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                    if (vals.isEmpty()) Text("not reporting", color = p.dim, fontSize = 11.sp)
                    else Text("min %.1f · max %.1f · avg %.1f · %s/s %s".format(vals.min(), vals.max(), vals.average(), rate?.let { "%.2f".format(it) } ?: "—",
                        trend?.let { if (it > 0.05) "▲" else if (it < -0.05) "▼" else "▬" } ?: ""), color = p.dim, fontSize = 11.sp)
                    cursor?.let { c -> pts.minByOrNull { kotlin.math.abs(it.first - c) }?.let { Text("cursor ${Fmt.time(it.first)}: %.2f".format(it.second), color = p.dim, fontSize = 11.sp) } }
                }
                Text(Fmt.state(st, tick), color = s.color, fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                st?.let { QualityBadge(it.effectiveQuality(tick), compact = true) }
                androidx.compose.material3.TextButton({ selected = selected - id }) { Text("✕", color = p.dim) }
            }
            @Suppress("UNUSED_VARIABLE") val unusedRoll = roll
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("+ Add sensor", Modifier.weight(1f)) { showPicker = !showPicker }
            SmallButton("Save preset", Modifier.weight(1f)) { e.savePresets(presets + GraphPreset("u" + System.currentTimeMillis(), selected.joinToString(" · ") { e.reg.def(it)?.name ?: it }, selected, normalized, windowSec)) }
        }
        if (showPicker) {
            val avail = e.reg.availableIds().toSet()
            Card(Modifier.fillMaxWidth()) {
                Label("Reporting now", bold = true)
                e.reg.allDefs().filter { it.type.name == "NUMBER" && it.id in avail && it.id !in selected }.forEach { d ->
                    SmallButton("${d.name} (${d.unit})", Modifier.fillMaxWidth()) { selected = selected + d.id; showPicker = false }
                }
                if (avail.isEmpty()) Label("No sensors are reporting yet.")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Refresh", color = p.dim, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
            Segmented(listOf("0.1 s", "0.25 s", "1 s"), when (refresh) { 100 -> "0.1 s"; 1000 -> "1 s"; else -> "0.25 s" }, Modifier.weight(1f)) { refresh = when (it) { "0.1 s" -> 100; "1 s" -> 1000; else -> 250 } }
        }
        Label("Whole rides and historical playback are in History.", size = 11)
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun MediaScreen(e: Engine, back: () -> Unit) {
    val np by e.media.now.collectAsState()
    val sessions by e.media.sessions.collectAsState()
    val tick = rememberTick(1000)
    LaunchedEffect(tick / 5000) { e.media.refresh() }
    Screen("Music", back) {
        if (!e.media.hasAccess()) Card(Modifier.fillMaxWidth()) {
            Body("To control Spotify, Apple Music, YouTube Music and other players, allow Doggyfree notification access (Android's official media-control permission).", bold = true)
            BigButton("Allow access", Modifier.fillMaxWidth()) { e.media.openAccessSettings() }
        }
        Card(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                np.art?.let { Image(it.asImageBitmap(), null, Modifier.size(110.dp)) }
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Title(np.title.ifBlank { "Nothing playing" }); Body(np.artist); Label(np.album); Label(np.app)
                }
            }
            if (np.durationMs > 0) {
                val frac = (np.positionMs.toFloat() / np.durationMs).coerceIn(0f, 1f)
                androidx.compose.material3.LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Label("${Fmt.duration(np.positionMs)} / ${Fmt.duration(np.durationMs)}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton("⏮", Modifier.weight(1f)) { e.media.previous() }
                BigButton(if (np.playing) "⏸" else "▶", Modifier.weight(1f)) { e.media.playPause() }
                BigButton("⏭", Modifier.weight(1f)) { e.media.next() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton("Vol −", Modifier.weight(1f)) { e.media.volume(false) }
                BigButton("Vol +", Modifier.weight(1f)) { e.media.volume(true) }
            }
            val (v, m) = e.media.volumeLevel(); Label("Media volume $v / $m")
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Source")
            if (sessions.isEmpty()) Label("Start playback in your music app; it will appear here.")
            sessions.forEach { c -> SmallButton(c.packageName, Modifier.fillMaxWidth()) { e.media.select(c) } }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Audio output")
            e.media.outputs().forEach { KV(it.name, it.type) }
            Label("Media plays to the helmet automatically when it is connected for media (A2DP). Handlebar media buttons are handled by Android.", size = 12)
        }
    }
}

@Composable
fun CommsScreen(e: Engine, back: () -> Unit, openBluetooth: () -> Unit) {
    val notes by com.ralsuwaidico.doggyfree.media.MediaHub.notifications.collectAsState()
    val slots by e.bt.slots.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val p = LocalPalette.current
    Screen("Helmet & phone", back) {
        Card(Modifier.fillMaxWidth()) {
            Title("Connections")
            listOf(DeviceCategory.HELMET_PRIMARY, DeviceCategory.HELMET_SECONDARY, DeviceCategory.IPHONE).forEach { c ->
                val s = slots.firstOrNull { it.category == c }
                KV(c.title, when { s?.address == null -> "not assigned"; s.address in audio -> "connected (${s.deviceName})"; else -> "assigned, not connected" })
            }
            SmallButton("Manage Bluetooth devices", Modifier.fillMaxWidth()) { openBluetooth() }
            SmallButton("Test helmet announcement", Modifier.fillMaxWidth()) { e.media.speak("Doggyfree helmet audio test") }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("How audio is routed")
            Label("Warnings and voice prompts use navigation-guidance audio: music is ducked briefly, and no call link is opened, so your iPhone's own phone connection to the helmet is not taken over. Announcements are skipped during a call. Sena/Cardo mesh intercom controls are proprietary and not accessible.")
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Calls & messages on this phone")
            if (!e.media.hasAccess()) { Label("Needs notification access."); SmallButton("Allow access") { e.media.openAccessSettings() } }
            if (notes.isEmpty()) Label("No call or message notifications yet.")
            notes.forEach { n -> Column(Modifier.padding(vertical = 4.dp)) { Body("${if (n.isCall) "📞" else "💬"} ${n.app}: ${n.title}", bold = true); Label(n.text, maxLines = 2) } }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("iPhone")
            Label("Not implemented yet: iPhone call/message notifications (ANCS), iPhone battery and destination sharing. They need the Doggyfree iPhone companion app, which is planned for a later stage. Today the iPhone can be assigned as a device, and its hotspot can be used for internet from Android's Wi-Fi settings.")
        }
        Label("Calls on the S24 itself use Android's own call screen. Messages are shown only when you have granted access.", color = p.dim, size = 12)
    }
}


@Composable
private fun FlowLegendInline(series: List<Series>) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        series.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(s.color))
                Text(" " + s.label.substringBefore(" ("), color = p.dim, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

/** Settings → Graph preferences: the main-dashboard graph and the preset list. */
@Composable
fun GraphPrefsScreen(e: Engine, back: () -> Unit) {
    val presets by e.presets.collectAsState()
    val layouts by e.rideLayouts.collectAsState()
    Screen("Graph preferences", back) {
        Card(Modifier.fillMaxWidth()) {
            Title("Main dashboard graph")
            ChipRow(presets.map { it.name }, setOfNotNull(presets.firstOrNull { it.id == layouts.portrait.presetId }?.name)) { n ->
                presets.firstOrNull { it.name == n }?.let { pr -> e.saveRideLayouts(layouts.copy(portrait = layouts.portrait.copy(presetId = pr.id), landscape = layouts.landscape.copy(presetId = pr.id))) }
            }
            Label("Time window", bold = true)
            val w = listOf("1 min" to 60, "5 min" to 300, "15 min" to 900, "30 min" to 1800)
            ChipRow(w.map { it.first }, setOfNotNull(w.firstOrNull { it.second == layouts.portrait.windowSec }?.first)) { l ->
                val sec = w.first { it.first == l }.second
                e.saveRideLayouts(layouts.copy(portrait = layouts.portrait.copy(windowSec = sec), landscape = layouts.landscape.copy(windowSec = sec)))
            }
            Label("Tap ⇄ on the dashboard graph to switch preset while parked or riding.", size = 11)
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Presets")
            presets.forEach { pr ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Body(pr.name); Label(pr.sensors.joinToString { e.reg.def(it)?.name ?: it }, size = 11) }
                    if (pr.id.startsWith("u")) androidx.compose.material3.TextButton({ e.savePresets(presets - pr) }) { Text("Delete") }
                }
            }
            Label("Create presets in Graphs: choose sensors, then Save as preset.", size = 11)
        }
    }
}
