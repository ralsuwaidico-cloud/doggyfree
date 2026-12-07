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
import com.ralsuwaidico.doggyfree.Section
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.ui.*

@Composable
fun PerformanceScreen(e: Engine, back: () -> Unit) {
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
    Screen("Live performance", back) {
        val windows = listOf("30 s" to 30, "1 min" to 60, "5 min" to 300, "15 min" to 900, "30 min" to 1800, "1 h" to 3600)
        ChipRow(windows.map { it.first }, setOf(windows.firstOrNull { it.second == windowSec }?.first ?: "")) { l -> windowSec = windows.first { it.first == l }.second; offsetMs = 0 }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(if (paused) "▶ Resume" else "⏸ Pause", Modifier.weight(1f)) { if (!paused) pausedAt = System.currentTimeMillis(); paused = !paused }
            SmallButton("Live follow", Modifier.weight(1f), color = if (offsetMs == 0L && !paused) p.accent.copy(alpha = 0.4f) else null) { offsetMs = 0; paused = false }
            SmallButton(if (normalized) "Normalised" else "Own scales", Modifier.weight(1f)) { normalized = !normalized }
        }
        val series = selected.mapIndexedNotNull { i, id ->
            val d = e.reg.def(id) ?: return@mapIndexedNotNull null
            Series("${d.name} (${d.unit})", d.unit, SeriesColors[i % SeriesColors.size], e.reg.history(id, start - 1000).filter { it.first <= end + 1000 })
        }
        Card(Modifier.fillMaxWidth().height(300.dp)) {
            LineChart(series, start, end, Modifier.fillMaxSize(), normalized, limits = selected.firstOrNull()?.let { e.warnings.limits(it) }, cursorMs = cursor,
                onTap = { cursor = it },
                onZoomPan = { zoom, pan ->
                    windowSec = (windowSec / zoom).toInt().coerceIn(10, 7200)
                    if (pan != 0f) { if (!paused) { paused = true; pausedAt = System.currentTimeMillis() }; offsetMs = (offsetMs - (pan * windowSec * 1000).toLong()).coerceAtLeast(0) }
                })
        }
        Label("Pinch to zoom, drag to pan (pauses live view), tap to place a cursor. Shaded bands show your warning limits for the first sensor.", size = 12)
        series.forEachIndexed { i, s ->
            val id = selected[i]
            val pts = s.points.filter { it.first in start..end }
            val vals = pts.map { it.second }
            val st = e.reg.states.value[id]
            val rate = if (pts.size >= 2) (pts.last().second - pts[pts.size - 2].second) / ((pts.last().first - pts[pts.size - 2].first).coerceAtLeast(1) / 1000.0) else null
            val roll = vals.takeLast(10).takeIf { it.isNotEmpty() }?.average()
            val trend = if (vals.size >= 20) vals.takeLast(10).average() - vals.dropLast(10).takeLast(10).average() else null
            Card(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(s.label, Modifier.weight(1f), color = s.color, bold = true)
                    st?.let { QualityBadge(it.effectiveQuality(tick)) }
                    SmallButton("✕") { selected = selected - id }
                }
                if (vals.isEmpty()) Label("No data in this window — sensor not reporting")
                else Label("now %s · min %.1f · max %.1f · avg %.1f · rolling %.1f · rate %s/s · trend %s".format(
                    Fmt.state(st, tick), vals.min(), vals.max(), vals.average(), roll ?: 0.0, rate?.let { "%.2f".format(it) } ?: "—",
                    trend?.let { if (it > 0.05) "▲" else if (it < -0.05) "▼" else "▬" } ?: "—"))
                cursor?.let { c -> pts.minByOrNull { kotlin.math.abs(it.first - c) }?.let { Label("at cursor ${Fmt.time(it.first)}: %.2f".format(it.second)) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("+ Add sensor", Modifier.weight(1f)) { showPicker = !showPicker }
            SmallButton("Save as preset", Modifier.weight(1f)) { e.savePresets(presets + GraphPreset("u" + System.currentTimeMillis(), selected.joinToString(" · ") { e.reg.def(it)?.name ?: it }, selected, normalized, windowSec)) }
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
        Label("Refresh", bold = true)
        ChipRow(listOf("100 ms", "250 ms", "1 s"), setOf("$refresh ms".replace("1000 ms", "1 s"))) { refresh = when (it) { "100 ms" -> 100; "1 s" -> 1000; else -> 250 } }
        Title("Presets")
        presets.forEach { pr ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallButton(pr.name, Modifier.weight(1f)) { selected = pr.sensors; normalized = pr.normalized; windowSec = pr.windowSec; offsetMs = 0; paused = false }
                if (pr.id.startsWith("u")) { Spacer(Modifier.width(6.dp)); SmallButton("✕") { e.savePresets(presets - pr) } }
            }
        }
        Label("Longer ranges, the whole ride and custom date ranges are in Ride history → ride → graphs.", size = 12)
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
fun CommsScreen(e: Engine, back: () -> Unit, go: (Section) -> Unit) {
    val notes by com.ralsuwaidico.doggyfree.media.MediaHub.notifications.collectAsState()
    val slots by e.bt.slots.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val p = LocalPalette.current
    Screen("Phone & helmet", back) {
        Card(Modifier.fillMaxWidth()) {
            Title("Connections")
            listOf(DeviceCategory.HELMET_PRIMARY, DeviceCategory.HELMET_SECONDARY, DeviceCategory.IPHONE).forEach { c ->
                val s = slots.firstOrNull { it.category == c }
                KV(c.title, when { s?.address == null -> "not assigned"; s.address in audio -> "connected (${s.deviceName})"; else -> "assigned, not connected" })
            }
            SmallButton("Manage Bluetooth devices", Modifier.fillMaxWidth()) { go(Section.BLUETOOTH) }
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
