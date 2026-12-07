package com.ralsuwaidico.doggyfree.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.core.Geo
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorState
import com.ralsuwaidico.doggyfree.dashboard.Widget
import com.ralsuwaidico.doggyfree.dashboard.WidgetType
import com.ralsuwaidico.doggyfree.warnings.Zone
import kotlinx.coroutines.delay

/** Recomposes at a fixed rate rather than on every sensor update (saves battery and heat). */
@Composable
fun rememberTick(periodMs: Long = 200): Long {
    var t by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(periodMs) { while (true) { delay(periodMs); t = System.currentTimeMillis() } }
    return t
}

@Composable
fun WidgetView(e: Engine, w: Widget, now: Long, cellH: Int, nav: (String) -> Unit) {
    val p = LocalPalette.current
    val states = e.reg.states.value
    val s = w.sensorId?.let { states[it] }
    val zone = s?.let { st -> st.reading?.value?.let { v -> e.warnings.limits(st.def.id)?.let { e.warnings.zoneOf(it, v).first } } } ?: Zone.NORMAL
    val hi = if (zone != Zone.NORMAL) p.zone(zone) else null
    val color = Color(w.color)
    val height = (cellH * w.h).dp
    Card(Modifier.fillMaxWidth().height(height), highlight = hi) {
        when (w.type) {
            WidgetType.DIGITAL -> Digital(s, now, w, hi ?: p.text)
            WidgetType.CIRCULAR -> Circular(s, now, w, hi ?: color)
            WidgetType.HBAR, WidgetType.VBAR -> Bar(s, now, w, hi ?: color, vertical = w.type == WidgetType.VBAR)
            WidgetType.SPARK -> { Header(s, now, w); Spark(e, listOfNotNull(w.sensorId), now, w.windowSec, Modifier.weight(1f)) }
            WidgetType.MULTI_GRAPH -> { Label(w.label ?: "Live graph", bold = true); Spark(e, listOfNotNull(w.sensorId) + w.extraSensors, now, w.windowSec, Modifier.weight(1f), normalized = true) }
            WidgetType.WARNINGS -> WarningsPanel(e)
            WidgetType.COMPASS -> Compass(e, now)
            WidgetType.TRACK -> TrackMini(e, Modifier.fillMaxSize())
            WidgetType.MEDIA -> MiniMedia(e)
            WidgetType.BLUETOOTH -> BtStatus(e)
            WidgetType.NAV -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("Navigate", Modifier.weight(1f)) { nav("road") }; SmallButton("Off-road", Modifier.weight(1f)) { nav("offroad") }
            }
            WidgetType.CLOCK -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date(now)), color = p.text, fontSize = 44.sp, fontWeight = FontWeight.Bold)
            }
            WidgetType.TRIP -> TripWidget(e)
        }
    }
}

@Composable
private fun Header(s: SensorState?, now: Long, w: Widget) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(w.label ?: s?.def?.name ?: "No sensor", Modifier.weight(1f), maxLines = 1)
        s?.let { QualityBadge(it.effectiveQuality(now), compact = w.w < 2) }
    }
}

@Composable
private fun ColumnScope.Digital(s: SensorState?, now: Long, w: Widget, c: Color) {
    Header(s, now, w)
    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        val big = if (w.h >= 2) 72.sp else if (w.w >= 2) 40.sp else 30.sp
        Row(verticalAlignment = Alignment.Bottom) {
            Text(Fmt.state(s, now, w.decimals), color = if (s?.effectiveQuality(now) == Quality.STALE) LocalPalette.current.caution else c,
                fontSize = big, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1)
            Text(" " + (s?.def?.unit ?: ""), color = LocalPalette.current.dim, fontSize = 14.sp)
        }
    }
}

@Composable
private fun ColumnScope.Circular(s: SensorState?, now: Long, w: Widget, c: Color) {
    val p = LocalPalette.current
    val def = s?.def
    val min = w.scaleMin ?: def?.scaleMin ?: 0.0; val max = w.scaleMax ?: def?.scaleMax ?: 100.0
    val v = s?.reading?.value
    val frac = if (v == null) 0f else ((v - min) / (max - min)).toFloat().coerceIn(0f, 1f)
    Header(s, now, w)
    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val d = minOf(size.width, size.height); val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
            drawArc(p.line, 135f, 270f, false, tl, Size(d, d), style = Stroke(d * 0.09f, cap = StrokeCap.Round))
            drawArc(c, 135f, 270f * frac, false, tl, Size(d, d), style = Stroke(d * 0.09f, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(Fmt.state(s, now, w.decimals), color = p.text, fontSize = if (w.h >= 2) 40.sp else 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Label(def?.unit ?: "")
        }
    }
}

@Composable
private fun ColumnScope.Bar(s: SensorState?, now: Long, w: Widget, c: Color, vertical: Boolean) {
    val p = LocalPalette.current
    val def = s?.def
    val min = w.scaleMin ?: def?.scaleMin ?: 0.0; val max = w.scaleMax ?: def?.scaleMax ?: 100.0
    val frac = s?.reading?.value?.let { ((it - min) / (max - min)).toFloat().coerceIn(0f, 1f) } ?: 0f
    Header(s, now, w)
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Text(Fmt.state(s, now, w.decimals) + " " + (def?.unit ?: ""), color = p.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(120.dp))
        Canvas(Modifier.weight(1f).fillMaxHeight().padding(4.dp)) {
            drawRect(p.line)
            if (vertical) drawRect(c, Offset(0f, size.height * (1 - frac)), Size(size.width, size.height * frac))
            else drawRect(c, Offset.Zero, Size(size.width * frac, size.height))
        }
    }
}

@Composable
fun Spark(e: Engine, ids: List<String>, now: Long, windowSec: Int, modifier: Modifier, normalized: Boolean = false) {
    val series = ids.mapIndexedNotNull { i, id ->
        val d = e.reg.def(id) ?: return@mapIndexedNotNull null
        Series(d.name, d.unit, SeriesColors[i % SeriesColors.size], e.reg.history(id, now - windowSec * 1000L), d.scaleMin.takeIf { !normalized }, d.scaleMax.takeIf { !normalized })
    }
    LineChart(series, now - windowSec * 1000L, now, modifier, normalized = normalized, limits = ids.firstOrNull()?.let { e.warnings.limits(it) })
}

@Composable
fun WarningsPanel(e: Engine) {
    val active by e.activeWarnings.collectAsState()
    val p = LocalPalette.current
    if (active.isEmpty()) { Label("No active warnings", color = p.normal, bold = true); return }
    active.forEach { w ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.zone(w.zone).copy(alpha = 0.25f)).padding(8.dp)) {
            Body("${if (w.zone == Zone.CRITICAL) "CRITICAL" else "CAUTION"} · ${e.reg.def(w.sensorId)?.name ?: w.sensorId} ${w.reason}", bold = true)
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** Compass with GPS course (when moving) or magnetic heading, plus CAP target and waypoint bearing. */
@Composable
fun Compass(e: Engine, now: Long, big: Boolean = false) {
    val p = LocalPalette.current
    val nav by e.nav.collectAsState()
    val heading = e.reg.value("gps.heading") ?: e.reg.value("phone.compass")
    val wp = e.reg.value("nav.wp_bearing")
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.weight(1f).fillMaxHeight().padding(4.dp)) {
            val r = size.minDimension / 2; val c = center
            drawCircle(p.line, r, c, style = Stroke(6f))
            rotate(-(heading ?: 0.0).toFloat(), c) {
                for (i in 0 until 36) { val a = Math.toRadians(i * 10.0); val len = if (i % 9 == 0) 0.2f else 0.08f
                    drawLine(p.dim, Offset(c.x + (r * kotlin.math.sin(a)).toFloat(), c.y - (r * kotlin.math.cos(a)).toFloat()),
                        Offset(c.x + (r * (1 - len) * kotlin.math.sin(a)).toFloat(), c.y - (r * (1 - len) * kotlin.math.cos(a)).toFloat()), 3f) }
                drawCircle(p.critical, r * 0.07f, Offset(c.x, c.y - r * 0.85f))
                nav.capHeading?.let { cap -> val a = Math.toRadians(cap); drawLine(p.accent, c, Offset(c.x + (r * 0.9 * kotlin.math.sin(a)).toFloat(), c.y - (r * 0.9 * kotlin.math.cos(a)).toFloat()), 10f, cap = StrokeCap.Round) }
                wp?.let { b -> val a = Math.toRadians(b); drawLine(p.normal, c, Offset(c.x + (r * 0.75 * kotlin.math.sin(a)).toFloat(), c.y - (r * 0.75 * kotlin.math.cos(a)).toFloat()), 7f, cap = StrokeCap.Round) }
            }
            val path = Path().apply { moveTo(c.x, c.y - r * 0.35f); lineTo(c.x - r * 0.12f, c.y + r * 0.1f); lineTo(c.x + r * 0.12f, c.y + r * 0.1f); close() }
            drawPath(path, p.text)
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(heading?.let { "%03.0f°".format(it) } ?: "—", maxLines = 1, softWrap = false, color = p.text, fontSize = if (big) 48.sp else 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Label(heading?.let { Geo.cardinal(it) + if (e.reg.value("gps.heading") != null) " · GPS course" else " · magnetic" } ?: "No heading")
            nav.capHeading?.let { cap ->
                Text("CAP %03.0f°".format(cap), color = p.accent, fontSize = if (big) 34.sp else 22.sp, fontWeight = FontWeight.Bold)
                heading?.let { h -> val d = ((cap - h + 540) % 360) - 180; Label(if (kotlin.math.abs(d) < 5) "On CAP" else "%s %.0f°".format(if (d > 0) "Right" else "Left", kotlin.math.abs(d)), color = p.accent, size = 18, bold = true) }
            }
        }
    }
}

/** Breadcrumb track drawn from the recorded ride plus loaded route, waypoints and start point (works fully offline). */
@Composable
fun TrackMini(e: Engine, modifier: Modifier) {
    val p = LocalPalette.current
    val rec by e.recording.collectAsState()
    val nav by e.nav.collectAsState()
    val tick = rememberTick(2000)
    val track = remember(tick, rec.rideId) { rec.rideId?.let { e.db.track(it).takeLast(3000) } ?: emptyList() }
    val wps = remember(tick) { e.db.waypoints() }
    val fix = e.currentFix()
    Canvas(modifier) {
        val pts = track.map { it.lat to it.lon } + (nav.route?.track?.map { it.lat to it.lon } ?: emptyList()) + listOfNotNull(fix?.let { it.lat to it.lon })
        if (pts.isEmpty()) return@Canvas
        val cLat = fix?.lat ?: pts.last().first; val cLon = fix?.lon ?: pts.last().second
        val maxD = pts.maxOf { kotlin.math.max(kotlin.math.abs(it.first - cLat), kotlin.math.abs(it.second - cLon) * kotlin.math.cos(Math.toRadians(cLat))) }.coerceAtLeast(0.002)
        val scale = size.minDimension / 2 / maxD.toFloat() * 0.9f
        fun o(lat: Double, lon: Double) = Offset(center.x + ((lon - cLon) * kotlin.math.cos(Math.toRadians(cLat))).toFloat() * scale, center.y - (lat - cLat).toFloat() * scale)
        nav.route?.track?.let { r -> val path = Path(); r.forEachIndexed { i, q -> val pt = o(q.lat, q.lon); if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }; drawPath(path, Color(0xFF4FA3FF), style = Stroke(5f)) }
        if (track.size > 1) { val path = Path(); track.forEachIndexed { i, q -> val pt = o(q.lat, q.lon); if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }; drawPath(path, p.accent, style = Stroke(6f)) }
        wps.forEach { w -> drawCircle(if (w.type == "danger") p.critical else p.normal, 9f, o(w.lat, w.lon)) }
        nav.startLat?.let { drawCircle(p.text, 10f, o(it, nav.startLon!!), style = Stroke(4f)) }
        fix?.let { drawCircle(p.text, 12f, o(it.lat, it.lon)) }
    }
}

@Composable
fun MiniMedia(e: Engine) {
    val np by e.media.now.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Label(if (np.title.isBlank()) "No media playing" else "${np.title} · ${np.artist}", maxLines = 1, bold = true)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton("⏮", Modifier.weight(1f)) { e.media.previous() }
            SmallButton(if (np.playing) "⏸" else "▶", Modifier.weight(1f)) { e.media.playPause() }
            SmallButton("⏭", Modifier.weight(1f)) { e.media.next() }
        }
    }
}

@Composable
fun BtStatus(e: Engine) {
    val p = LocalPalette.current
    val slots by e.bt.slots.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val ecu by e.ecu.collectAsState()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        slots.filter { it.address != null }.take(5).forEach { s ->
            val on = s.address in audio || (s.category.name == "OBD" && ecu?.phase?.name == "POLLING")
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(14.dp).clip(RoundedCornerShape(7.dp)).background(if (on) p.normal else p.dim))
                Label(s.label, size = 11, maxLines = 1)
            }
        }
        if (slots.none { it.address != null }) Label("No devices assigned")
    }
}

@Composable
fun TripWidget(e: Engine) {
    val p = LocalPalette.current
    val t by e.trip.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Label("RALLY TRIP", bold = true)
        Text("%.2f".format(t.rally), color = p.text, fontSize = 64.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("−0.1", Modifier.weight(1f)) { e.adjustRally(-0.1) }
            SmallButton("+0.1", Modifier.weight(1f)) { e.adjustRally(0.1) }
            SmallButton("−0.01", Modifier.weight(1f)) { e.adjustRally(-0.01) }
            SmallButton("+0.01", Modifier.weight(1f)) { e.adjustRally(0.01) }
        }
    }
}
