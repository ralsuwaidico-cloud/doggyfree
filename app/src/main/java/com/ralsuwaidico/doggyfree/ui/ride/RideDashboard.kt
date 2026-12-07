package com.ralsuwaidico.doggyfree.ui.ride

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.core.DataType
import com.ralsuwaidico.doggyfree.core.Geo
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorState
import com.ralsuwaidico.doggyfree.dashboard.RideLayout
import com.ralsuwaidico.doggyfree.dashboard.ShortNames
import com.ralsuwaidico.doggyfree.dashboard.TileStyle
import com.ralsuwaidico.doggyfree.ecu.EcuPhase
import com.ralsuwaidico.doggyfree.sensors.PhoneSensors
import com.ralsuwaidico.doggyfree.ui.*
import com.ralsuwaidico.doggyfree.ui.screens.NavApps
import com.ralsuwaidico.doggyfree.warnings.Zone
import java.util.Locale

// ---------------------------------------------------------------- formatting

object Num {
    fun format(s: SensorState?, now: Long): String {
        if (s == null) return "—"
        val q = s.effectiveQuality(now)
        val v = s.reading?.value
        if (q == Quality.UNAVAILABLE || v == null) return s.reading?.text ?: "—"
        if (s.def.type == DataType.BOOLEAN) return if (v >= 0.5) "ON" else "OFF"
        val d = s.def.decimals
        return if (d == 0 && kotlin.math.abs(v) >= 1000) String.format(Locale.US, "%,.0f", v) else String.format(Locale.US, "%.${d}f", v)
    }
    fun tag(q: Quality): String? = when (q) {
        Quality.SIMULATED -> "SIM"; Quality.ESTIMATED -> "EST"; Quality.CALCULATED -> null; Quality.STALE -> "STALE"; Quality.UNAVAILABLE -> "N/A"; Quality.LIVE -> null
    }
}

// ---------------------------------------------------------------- header

@Composable
fun RideHeader(e: Engine, compact: Boolean, onDiagnostics: () -> Unit = {}, onSettings: () -> Unit) {
    val p = LocalPalette.current
    val g by e.garage.collectAsState()
    val tick = rememberTick(1000)
    var details by remember { mutableStateOf(false) }
    val time = java.text.SimpleDateFormat("HH:mm", Locale.UK).format(java.util.Date(tick))
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("DOGGYFREE", color = p.text, fontSize = if (compact) 13.sp else 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Text("  ${g.active.model.uppercase()}", color = p.dim, style = Type.label.copy(fontSize = 9.sp), maxLines = 1)
        if (compact) StatusRow(e, Modifier.weight(1f).padding(horizontal = 16.dp).clickable { details = true }) else Spacer(Modifier.weight(1f))
        Text(time, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = Type.number)
        IconButton(onClick = onSettings, modifier = Modifier.size(40.dp)) { Icon(Icons.Outlined.Settings, "Settings", tint = p.text, modifier = Modifier.size(20.dp)) }
    }
    if (!compact) StatusRow(e, Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)).background(p.card).clickable { details = true }
        .padding(horizontal = 10.dp, vertical = 5.dp))
    if (details) ConnectionDetails(e, { details = false }) { details = false; onDiagnostics() }
}

@Composable
private fun StatusRow(e: Engine, modifier: Modifier) {
    val p = LocalPalette.current
    val ecu by e.ecu.collectAsState()
    val rec by e.recording.collectAsState()
    val sim by e.simulation.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val slots by e.bt.slots.collectAsState()
    val tick = rememberTick(2000)
    val gps = remember(tick) { e.reg.value("gps.lat") != null }
    val helmet = remember(tick, audio) { slots.any { it.category.name.startsWith("HELMET") && it.address in audio } || e.media.helmetConnected }
    val ecuOn = ecu?.phase == EcuPhase.POLLING || sim
    val ecuTrying = ecu?.phase == EcuPhase.RECONNECTING || ecu?.phase == EcuPhase.CONNECTING || ecu?.phase == EcuPhase.DISCOVERING || ecu?.phase == EcuPhase.INITIALISING
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot("ECU", if (ecuOn) p.normal else if (ecuTrying) p.caution else p.dim)
        Dot("GPS", if (gps || sim) p.normal else p.dim)
        Dot("HELMET", if (helmet) p.normal else p.dim)
        Dot(if (rec.rideId != null) "REC" else "REC OFF", if (rec.rideId != null) p.critical else p.dim)
        if (sim) Text("SIM", color = Color(0xFFFF4FD8), style = Type.label)
    }
}

/** Tap on the connection indicators: what each one means right now, with a path to diagnostics. */
@Composable
private fun ConnectionDetails(e: Engine, close: () -> Unit, diagnostics: () -> Unit) {
    val ecu = e.ecu.value
    val rec = e.recording.value
    val sim = e.simulation.value
    val acc = e.reg.value("gps.accuracy"); val sats = e.reg.value("gps.sats")
    val outs = e.media.outputs().filter { it.isBluetooth }
    androidx.compose.material3.AlertDialog(onDismissRequest = close,
        confirmButton = { androidx.compose.material3.TextButton(close) { Text("Close") } },
        dismissButton = { androidx.compose.material3.TextButton(diagnostics) { Text("Diagnostics") } },
        title = { Text("Connections") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KV("Motorcycle ECU", when { sim -> "Simulation"; ecu == null -> "No adapter session"; else -> ecu.phase.name.lowercase().replaceFirstChar { it.uppercase() } + if (ecu.adapter.isNotBlank()) " · ${ecu.adapter}" else "" })
                KV("GPS", if (acc != null) "Fix ±%.0f m · %s satellites".format(acc, sats?.toInt() ?: "?") else "No fix")
                KV("Helmet audio", outs.firstOrNull()?.let { "${it.name} (${it.type})" } ?: "Not connected")
                KV("Recording", rec.rideId?.let { "On · ${Fmt.duration(System.currentTimeMillis() - rec.startMs)}" } ?: "Off")
            }
        })
}

@Composable
private fun Dot(label: String, c: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(c))
        Text(" $label", color = LocalPalette.current.dim, style = Type.label.copy(fontSize = 9.sp))
    }
}

// ---------------------------------------------------------------- dashboard

@Composable
fun RideDashboard(e: Engine, landscape: Boolean) {
    val layouts by e.rideLayouts.collectAsState()
    val layout = if (landscape) layouts.landscape else layouts.portrait
    var expanded by remember { mutableStateOf<String?>(null) }
    val now = rememberTick(250)
    val showMap = layout.showMap && expanded != "graph"
    val showGraph = layout.showGraph && expanded != "map"
    val toggle: (String) -> Unit = { k -> expanded = if (expanded == k) null else k }
    if (!landscape) {
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showMap || showGraph) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showMap) NavPanel(e, now, { toggle("map") }, Modifier.weight(if (showGraph) layout.mapWeight else 1f).fillMaxHeight())
                if (showGraph) GraphPanel(e, layout, now, { toggle("graph") }, Modifier.weight(if (showMap) 1f - layout.mapWeight else 1f).fillMaxHeight())
            } else Spacer(Modifier.weight(1f))
            TileGrid(e, layout, now, Modifier.fillMaxWidth().height(170.dp))
            WarningStrip(e)
        }
    } else {
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showMap) NavPanel(e, now, { toggle("map") }, Modifier.weight(if (expanded == "map" || !layout.showGraph) 1f else layout.mapWeight).fillMaxHeight())
            if (expanded != "map") Column(Modifier.weight(1f - layout.mapWeight).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showGraph) GraphPanel(e, layout, now, { toggle("graph") }, Modifier.fillMaxWidth().weight(1.15f), compact = true) else Spacer(Modifier.weight(0.2f))
                if (expanded != "graph") TileGrid(e, layout, now, Modifier.fillMaxWidth().weight(1f))
                WarningStrip(e)
            }
        }
    }
}

// ---------------------------------------------------------------- navigation preview

/**
 * Lightweight native track preview: recorded breadcrumb, loaded GPX route, waypoints and position on a plain grid.
 * It is not a map; Gaia GPS is one tap away (opens beside Doggyfree in split screen).
 */
@Composable
fun NavPanel(e: Engine, now: Long, onTap: () -> Unit, modifier: Modifier, showGaia: Boolean = true) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val nav by e.nav.collectAsState()
    val rec by e.recording.collectAsState()
    val slow = now / 3000
    val track = remember(slow, rec.rideId) { rec.rideId?.let { e.db.track(it).takeLast(4000) } ?: emptyList() }
    val wps = remember(slow / 4) { e.db.waypoints() }
    val fix = e.currentFix()
    val heading = e.reg.value("gps.heading") ?: e.reg.value("phone.compass")
    // target priority: chosen waypoint → camp → start
    val target: Triple<String, Double, Double>? = when {
        nav.targetLat != null -> Triple(nav.targetName ?: "Waypoint", nav.targetLat!!, nav.targetLon!!)
        nav.campLat != null -> Triple("Camp", nav.campLat!!, nav.campLon!!)
        nav.startLat != null -> Triple("Start", nav.startLat!!, nav.startLon!!)
        else -> null
    }
    val settings by e.settings.collectAsState()
    var mapFailed by remember { mutableStateOf(false) }
    val useMap = settings.mapBackground && !mapFailed && fix != null
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(p.mapBg).clickable(onClick = onTap)) {
        if (useMap) MapLayer(MapContent(track, nav.route?.track?.map { it.lat to it.lon } ?: emptyList(), wps.map { it.lat to it.lon },
            fix?.let { it.lat to it.lon }, nav.startLat?.let { it to nav.startLon!! }), Modifier.fillMaxSize()) { mapFailed = true }
        // transparent overlay so a tap anywhere expands the panel even over the map
        if (useMap) Box(Modifier.fillMaxSize().clickable(onClick = onTap))
        if (!useMap) Canvas(Modifier.fillMaxSize()) {
            val step = 28.dp.toPx()
            var x = 0f; while (x < size.width) { drawLine(p.line.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1f); x += step }
            var y = 0f; while (y < size.height) { drawLine(p.line.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f); y += step }
            val pts = track.map { it.lat to it.lon } + (nav.route?.track?.map { it.lat to it.lon } ?: emptyList()) + listOfNotNull(fix?.let { it.lat to it.lon })
            if (pts.isEmpty()) return@Canvas
            val cLat = fix?.lat ?: pts.last().first; val cLon = fix?.lon ?: pts.last().second
            val k = kotlin.math.cos(Math.toRadians(cLat))
            val maxD = pts.maxOf { kotlin.math.max(kotlin.math.abs(it.first - cLat), kotlin.math.abs(it.second - cLon) * k) }.coerceAtLeast(0.003)
            val scale = size.minDimension / 2 / maxD.toFloat() * 0.85f
            fun o(lat: Double, lon: Double) = Offset(center.x + ((lon - cLon) * k).toFloat() * scale, center.y - (lat - cLat).toFloat() * scale)
            nav.route?.track?.takeIf { it.size > 1 }?.let { r ->
                val path = Path(); r.forEachIndexed { i, q -> val pt = o(q.lat, q.lon); if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                drawPath(path, p.route, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            }
            if (track.size > 1) {
                val path = Path(); track.forEachIndexed { i, q -> val pt = o(q.lat, q.lon); if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                drawPath(path, p.track, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
            wps.forEach { w -> drawCircle(if (w.type == "danger" || w.type == "emergency") p.critical else p.normal, 4.dp.toPx(), o(w.lat, w.lon)) }
            nav.startLat?.let { drawCircle(p.text, 5.dp.toPx(), o(it, nav.startLon!!), style = Stroke(2.dp.toPx())) }
            fix?.let { f ->
                val c = o(f.lat, f.lon); val r = 9.dp.toPx()
                drawCircle(p.route.copy(alpha = 0.25f), r * 2, c)
                rotate((heading ?: 0.0).toFloat(), c) {
                    val path = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r * 0.7f, c.y + r * 0.8f); lineTo(c.x, c.y + r * 0.4f); lineTo(c.x - r * 0.7f, c.y + r * 0.8f); close() }
                    drawPath(path, p.route); drawPath(path, Color.White, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
        // heading chip
        Chip(heading?.let { "${Geo.cardinal(it)} %03.0f°".format(it) } ?: "NO HEADING", Modifier.align(Alignment.TopStart).padding(6.dp))
        // mini north arrow
        Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(p.card), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(16.dp)) {
                rotate(-(heading ?: 0.0).toFloat()) {
                    val path = Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(size.width / 2, size.height * 0.7f); lineTo(0f, size.height); close() }
                    drawPath(path, p.critical)
                }
            }
        }
        if (fix == null) Text("Waiting for GPS", Modifier.align(Alignment.Center), color = p.dim, style = Type.label)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp)) {
            if (target != null && fix != null) {
                val d = Geo.distanceM(fix.lat, fix.lon, target.second, target.third) / 1000
                val b = PhoneSensors.bearing(fix.lat, fix.lon, target.second, target.third)
                Column(Modifier.clip(RoundedCornerShape(5.dp)).background(p.card).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("DISTANCE TO ${target.first.uppercase()}", color = p.dim, style = Type.label.copy(fontSize = 8.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(if (d < 10) "%.2f".format(d) else "%.1f".format(d), color = p.text, style = Type.number.copy(fontSize = 18.sp))
                        Text(" km  ", color = p.dim, style = Type.unit)
                        Text("↗ %03.0f°".format(b), color = p.normal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (useMap) "" else if (mapFailed) "TRACK PREVIEW · MAP UNAVAILABLE" else "TRACK PREVIEW · NOT A MAP", color = p.dim.copy(alpha = 0.8f),
                    style = Type.label.copy(fontSize = 7.sp), modifier = Modifier.weight(1f))
                if (showGaia) NavApps.gaia(ctx)?.let { g -> Chip("GAIA ↗", Modifier.clickable { NavApps.open(ctx, g, true) }) }
            }
        }
    }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    val p = LocalPalette.current
    Text(text, modifier.clip(RoundedCornerShape(5.dp)).background(p.card).padding(horizontal = 8.dp, vertical = 4.dp), color = color ?: p.text,
        fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

// ---------------------------------------------------------------- graph panel

@Composable
fun GraphPanel(e: Engine, layout: RideLayout, now: Long, onTap: () -> Unit, modifier: Modifier, compact: Boolean = false) {
    val p = LocalPalette.current
    val presets by e.presets.collectAsState()
    val preset = presets.firstOrNull { it.id == layout.presetId } ?: presets.firstOrNull()
    val ids = preset?.sensors.orEmpty()
    val states = e.reg.states.value
    val primary = ids.firstOrNull()?.let { states[it] }
    val zone = primary?.reading?.value?.let { v -> e.warnings.limits(primary.def.id)?.let { e.warnings.zoneOf(it, v).first } } ?: Zone.NORMAL
    val earliest = ids.mapNotNull { e.reg.history(it, now - layout.windowSec * 1000L).firstOrNull()?.first }.minOrNull() ?: now
    val start = maxOf(now - layout.windowSec * 1000L, minOf(earliest, now - 60_000L))
    Column(modifier.clip(RoundedCornerShape(7.dp)).background(p.card).clickable(onClick = onTap).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((preset?.name ?: "No graph").uppercase(), color = p.dim, style = Type.label.copy(fontSize = 9.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            Text("⇄", color = p.dim, fontSize = 13.sp, modifier = Modifier.clickable {
                if (presets.isNotEmpty()) {
                    val i = presets.indexOfFirst { it.id == layout.presetId }
                    val next = presets[(i + 1).mod(presets.size)]
                    val l = e.rideLayouts.value
                    val land = l.landscape.presetId == layout.presetId && l.portrait.presetId != layout.presetId
                    e.saveRideLayouts(if (land) l.copy(landscape = l.landscape.copy(presetId = next.id)) else l.copy(portrait = l.portrait.copy(presetId = next.id), landscape = l.landscape.copy(presetId = next.id)))
                }
            }.padding(horizontal = 4.dp))
        }
        val lanes = ids.take(4).mapIndexedNotNull { i, id ->
            val d = e.reg.def(id) ?: return@mapIndexedNotNull null
            val st = e.reg.states.value[id]
            val lim = e.warnings.limits(id)
            val z = st?.reading?.value?.let { v -> lim?.let { e.warnings.zoneOf(it, v).first } } ?: Zone.NORMAL
            Lane(Series(ShortNames.of(id, d.name), d.unit, SeriesColors[i % SeriesColors.size], e.reg.history(id, start), d.scaleMin, d.scaleMax), lim, Num.format(st, now), z)
        }
        if (lanes.isEmpty()) Text("No graph selected", color = p.dim, fontSize = 12.sp)
        StackedChart(lanes, start, now, Modifier.weight(1f).padding(top = 4.dp), showTime = !compact)
        val shown = ((now - start) / 1000).toInt()
        if (!compact) Text("LIVE · ${if (shown >= 60) "${shown / 60} MIN" else "$shown S"}" + if (shown < layout.windowSec) " OF ${layout.windowSec / 60} MIN" else "",
            Modifier.fillMaxWidth().padding(top = 4.dp), color = p.dim, style = Type.label.copy(fontSize = 9.sp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// ---------------------------------------------------------------- tiles

@Composable
fun TileGrid(e: Engine, layout: RideLayout, now: Long, modifier: Modifier, onTileTap: ((Int) -> Unit)? = null) {
    val ids = (layout.tiles + List(8) { "" }).take(8)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        ids.chunked(4).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEachIndexed { c, id ->
                    Tile(e, id, layout.tileStyle, now, Modifier.weight(1f).fillMaxHeight().then(if (onTileTap != null) Modifier.clickable { onTileTap(r * 4 + c) } else Modifier))
                }
            }
        }
    }
}

/** One telemetry tile: compact name, large value (sized to fit, never truncated), unit, optional bar. */
@Composable
fun Tile(e: Engine, id: String, style: TileStyle, now: Long, modifier: Modifier) {
    val p = LocalPalette.current
    val s = e.reg.states.value[id]
    val def = s?.def ?: e.reg.def(id)
    val q = s?.effectiveQuality(now) ?: Quality.UNAVAILABLE
    val zone = s?.reading?.value?.let { v -> e.warnings.limits(id)?.let { e.warnings.zoneOf(it, v).first } } ?: Zone.NORMAL
    val value = Num.format(s, now)
    val valueColor = when {
        q == Quality.UNAVAILABLE -> p.dim
        q == Quality.STALE -> p.caution
        zone != Zone.NORMAL -> p.zone(zone)
        else -> p.text
    }
    BoxWithConstraints(modifier.clip(RoundedCornerShape(6.dp)).background(if (zone == Zone.CRITICAL) p.critical.copy(alpha = 0.18f) else p.card)
        .padding(horizontal = 7.dp, vertical = 4.dp)) {
        val short = maxHeight < 64.dp
        val density = LocalDensity.current
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (def == null) "EMPTY" else ShortNames.of(id, def.name), color = p.dim, style = Type.label.copy(fontSize = 9.sp, letterSpacing = 0.3.sp), maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Clip, modifier = Modifier.weight(1f))
                Num.tag(q)?.let { Text(it, color = p.quality(q), style = Type.label.copy(fontSize = 7.sp, letterSpacing = 0.sp), maxLines = 1, modifier = Modifier.padding(start = 3.dp)) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // number sized to the space it has: never truncated, never wrapped
                val unitChars = if (short) (def?.unit?.length ?: 0) + 1 else 0
                val chars = (value.length + unitChars * 0.55f).coerceAtLeast(2f)
                val byWidth = with(density) { (maxWidth.toPx() / (chars * 0.62f)).toSp() }
                val byHeight = with(density) { (maxHeight.toPx() * 0.82f).toSp() }
                val size = minOf(byWidth.value, byHeight.value, 30f).sp
                Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.Bottom) {
                    Text(value, color = valueColor, style = Type.number.copy(fontSize = size), maxLines = 1, softWrap = false)
                    if (short && def != null) Text(" " + def.unit, color = p.dim, style = Type.unit.copy(fontSize = 10.sp), maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
                }
            }
            if (!short) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(def?.unit ?: "", color = p.dim, style = Type.unit.copy(fontSize = 10.sp), maxLines = 1)
                if (style == TileStyle.VALUE_BAR && def != null && def.type == DataType.NUMBER) {
                    val v = s?.reading?.value
                    val frac = if (v == null || q == Quality.UNAVAILABLE) 0f else ((v - def.scaleMin) / (def.scaleMax - def.scaleMin)).toFloat().coerceIn(0f, 1f)
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(p.line)) {
                        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(if (zone == Zone.NORMAL) p.normal else p.zone(zone)))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- warnings

/** Thin strip with the most relevant warning; critical warnings always show and can be expanded. */
@Composable
fun WarningStrip(e: Engine) {
    val p = LocalPalette.current
    val active by e.activeWarnings.collectAsState()
    val shutdown by e.shutdownAt.collectAsState()
    var open by remember { mutableStateOf(false) }
    val sorted = active.sortedByDescending { it.zone.ordinal }
    val top = sorted.firstOrNull()
    val tick = rememberTick(1000)
    if (top == null && shutdown == null) return
    val bg = when (top?.zone) { Zone.CRITICAL -> p.critical.copy(alpha = 0.30f); Zone.CAUTION -> p.caution.copy(alpha = 0.22f); else -> p.cardHi }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(bg).clickable { if (shutdown != null) e.cancelShutdown() else open = !open }.padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (top?.zone == Zone.CRITICAL) "⛔" else if (top != null) "⚠" else "⏻", color = top?.let { p.zone(it.zone) } ?: p.text, fontSize = 14.sp)
            val msg = when {
                shutdown != null -> "Ignition off — saving in ${((shutdown!! - tick) / 1000).coerceAtLeast(0)} s (tap to keep running)"
                top == null -> "No active alerts"
                else -> "${if (top.zone == Zone.CRITICAL) "CRITICAL" else "CAUTION"} · ${e.reg.def(top.sensorId)?.name ?: top.sensorId} ${top.reason}"
            }
            Text("  $msg", Modifier.weight(1f), color = p.text, fontSize = if (top?.zone == Zone.CRITICAL) 14.sp else 12.sp,
                fontWeight = if (top != null) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sorted.size > 1) Text("+${sorted.size - 1}", color = p.text, style = Type.label)
        }
        if (open) sorted.drop(1).forEach { w ->
            Text("${w.zone.name} · ${e.reg.def(w.sensorId)?.name ?: w.sensorId} ${w.reason}", color = p.zone(w.zone), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        }
    }
}
