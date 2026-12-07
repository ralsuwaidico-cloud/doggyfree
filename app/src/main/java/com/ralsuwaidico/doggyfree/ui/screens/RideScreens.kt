package com.ralsuwaidico.doggyfree.ui.screens

import android.content.ContentValues
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.rides.Exporter
import com.ralsuwaidico.doggyfree.rides.Gpx
import com.ralsuwaidico.doggyfree.rides.Ride
import com.ralsuwaidico.doggyfree.rides.TrackPoint
import com.ralsuwaidico.doggyfree.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import java.util.Calendar

@Composable
fun HistoryTab(e: Engine, open: (Long) -> Unit) {
    var query by remember { mutableStateOf("") }
    var showSim by remember { mutableStateOf(e.simulation.value) }
    var filter by remember { mutableStateOf("All") }
    var compare by remember { mutableStateOf(setOf<Long>()) }
    var comparing by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val rides = remember(query, showSim, version) { e.db.rides(showSim, query) }.filter { filter == "All" || (filter == "Off-road") == it.offroad }
    if (comparing) { CompareView(e, rides.filter { it.id in compare }) { comparing = false }; return }
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextField("Search name or notes", query) { query = it }
        ChipRow(listOf("All", "Road", "Off-road"), setOf(filter)) { filter = it }
        ToggleRow("Show simulation rides", showSim) { showSim = it }
        Stats(rides)
        if (compare.size >= 2) BigButton("Compare ${compare.size} rides", Modifier.fillMaxWidth()) { comparing = true }
        var lastMonth = ""
        rides.forEach { r ->
            val month = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.UK).format(java.util.Date(r.startMs))
            if (month != lastMonth) { Title(month); lastMonth = month }
            val thumb = remember(r.id) { e.db.trackPreview(r.id) }
            val maxCoolant = remember(r.id) { e.db.maxOf(r.id, "ecu.coolant") }
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(if (r.id in compare) p.cardHi else p.card)
                .clickable { open(r.id) }.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.size(56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(p.mapBg)) {
                    if (thumb.size > 1) RouteView(thumb, Modifier.fillMaxSize().padding(4.dp))
                }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Text(if (r.offroad) "Off-road ride" else "Road ride", color = p.text, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                        if (r.simulated) androidx.compose.material3.Text("  SIMULATION", color = androidx.compose.ui.graphics.Color(0xFFFF4FD8), fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        androidx.compose.material3.Text(java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.UK).format(java.util.Date(r.startMs)), color = p.dim, fontSize = 11.sp)
                    }
                    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Stat("%.1f".format(r.distanceM / 1000), "km"); Stat(Fmt.duration(r.movingMs), ""); Stat("%.0f".format(r.avgSpeed), "avg km/h"); Stat("%.0f".format(r.maxSpeed), "max")
                    }
                    val extra = listOfNotNull(maxCoolant?.let { "coolant max %.0f °C".format(it) }, if (r.warnings > 0) "⚠ ${r.warnings} warnings" else null).joinToString(" · ")
                    if (extra.isNotBlank()) androidx.compose.material3.Text(extra, color = if (r.warnings > 0) p.caution else p.dim, fontSize = 11.sp, maxLines = 1)
                }
                androidx.compose.material3.Checkbox(r.id in compare, { compare = if (r.id in compare) compare - r.id else compare + r.id })
            }
        }
        if (rides.isEmpty()) Label("No rides yet. Recording starts automatically above ${e.settings.value.autoRecordSpeedKmh.toInt()} km/h, or press ● Rec on the dashboard.")
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun Stat(v: String, unit: String) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.Bottom) {
        androidx.compose.material3.Text(v, color = p.text, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, style = Type.number)
        if (unit.isNotBlank()) androidx.compose.material3.Text(" $unit", color = p.dim, fontSize = 10.sp, modifier = Modifier.padding(bottom = 2.dp))
    }
}

@Composable
private fun Stats(rides: List<Ride>) {
    val cal = Calendar.getInstance()
    fun sumSince(field: Int): Pair<Double, Long> {
        val c = Calendar.getInstance(); when (field) {
            Calendar.WEEK_OF_YEAR -> { c.set(Calendar.DAY_OF_WEEK, c.firstDayOfWeek) }
            Calendar.MONTH -> c.set(Calendar.DAY_OF_MONTH, 1)
            Calendar.YEAR -> c.set(Calendar.DAY_OF_YEAR, 1)
        }
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0)
        val rs = rides.filter { it.startMs >= c.timeInMillis && !it.simulated }
        return rs.sumOf { it.distanceM } / 1000 to rs.sumOf { it.movingMs }
    }
    val w = sumSince(Calendar.WEEK_OF_YEAR); val m = sumSince(Calendar.MONTH); val y = sumSince(Calendar.YEAR)
    val all = rides.filter { !it.simulated }
    Card(Modifier.fillMaxWidth()) {
        Row { listOf("This week" to w, "This month" to m, "This year" to y).forEach { (n, v) -> Column(Modifier.weight(1f)) { Label(n); Body("%.0f km".format(v.first), bold = true); Label(Fmt.duration(v.second)) } } }
        Label("All time: ${all.size} rides · %.0f km · ${Fmt.duration(all.sumOf { it.movingMs })} moving · %.0f km off-road".format(all.sumOf { it.distanceM } / 1000, all.filter { it.offroad }.sumOf { it.distanceM } / 1000))
        Label("Totals count real rides only. Simulation rides are never added to them.", size = 11)
        val sim = rides.filter { it.simulated }
        if (sim.isNotEmpty()) Label("Simulation (listed, not counted): ${sim.size} rides · %.1f km".format(sim.sumOf { it.distanceM } / 1000), size = 11, color = androidx.compose.ui.graphics.Color(0xFFFF4FD8))
    }
    cal.timeInMillis
}

@Composable
fun RouteView(track: List<TrackPoint>, modifier: Modifier, cursor: TrackPoint? = null, events: List<Pair<Double, Double>> = emptyList()) {
    val p = LocalPalette.current
    Canvas(modifier) {
        if (track.size < 2) return@Canvas
        val minLat = track.minOf { it.lat }; val maxLat = track.maxOf { it.lat }; val minLon = track.minOf { it.lon }; val maxLon = track.maxOf { it.lon }
        val k = kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2))
        val spanX = ((maxLon - minLon) * k).coerceAtLeast(1e-5); val spanY = (maxLat - minLat).coerceAtLeast(1e-5)
        val s = minOf(size.width / spanX, size.height / spanY).toFloat() * 0.92f
        fun o(lat: Double, lon: Double) = Offset(size.width / 2 + ((lon - (minLon + maxLon) / 2) * k).toFloat() * s, size.height / 2 - (lat - (minLat + maxLat) / 2).toFloat() * s)
        val path = Path(); track.forEachIndexed { i, t -> val q = o(t.lat, t.lon); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
        drawPath(path, p.accent, style = Stroke(5f))
        drawCircle(p.normal, 10f, o(track.first().lat, track.first().lon)); drawCircle(p.critical, 10f, o(track.last().lat, track.last().lon))
        events.forEach { (la, lo) -> drawCircle(p.caution, 9f, o(la, lo)) }
        cursor?.let { drawCircle(p.text, 14f, o(it.lat, it.lon), style = Stroke(5f)) }
    }
}

@Composable
fun RideDetailScreen(e: Engine, id: Long, back: () -> Unit) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val ride = remember(id, version) { e.db.ride(id) } ?: run { Screen("Ride", back) { Label("Ride not found") }; return }
    val track = remember(id) { e.db.track(id) }
    val sensors = remember(id) { e.db.sensorsInRide(id) }
    val events = remember(id) { e.db.events(id) }
    var chosen by remember { mutableStateOf(listOfNotNull(sensors.firstOrNull { it.sensor == "speed" }?.sensor ?: sensors.firstOrNull()?.sensor)) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    var playing by remember { mutableStateOf(false) }
    val end = ride.endMs ?: (track.lastOrNull()?.t ?: ride.startMs + 1000)
    var winStart by remember { mutableLongStateOf(ride.startMs) }
    var winEnd by remember { mutableLongStateOf(end) }
    LaunchedEffect(playing) {
        while (playing) { kotlinx.coroutines.delay(100); val c = (cursor ?: ride.startMs) + (end - ride.startMs) / 300; cursor = c; if (c >= end) playing = false }
    }
    Screen(ride.name, back) {
        Card(Modifier.fillMaxWidth()) {
            if (ride.simulated) Label("SIMULATION RIDE — not real data", color = LocalPalette.current.critical, bold = true)
            KV("Start", Fmt.date(ride.startMs)); KV("Finish", ride.endMs?.let { Fmt.date(it) } ?: "—")
            KV("Distance", "%.2f km".format(ride.distanceM / 1000)); KV("Moving / stopped", "${Fmt.duration(ride.movingMs)} / ${Fmt.duration(ride.stoppedMs)}")
            KV("Average / max speed", "%.0f / %.0f km/h".format(ride.avgSpeed, ride.maxSpeed)); KV("Elevation gain / loss", "%.0f / %.0f m".format(ride.elevGain, ride.elevLoss))
            KV("Warnings / interruptions", "${ride.warnings} / ${ride.interruptions}")
            sensors.filter { it.sensor in setOf("ecu.rpm", "ecu.coolant", "ecu.battery_v", "ecu.tps", "calc.hp", "calc.torque", "calc.fuel_used") }.forEach { s ->
                KV(e.reg.def(s.sensor)?.name ?: s.sensor, "min %.1f · avg %.1f · max %.1f".format(s.min, s.avg, s.max))
            }
        }
        val cursorPt = cursor?.let { c -> track.minByOrNull { kotlin.math.abs(it.t - c) } }
        Card(Modifier.fillMaxWidth().height(260.dp)) { RouteView(track, Modifier.fillMaxSize(), cursorPt, events.filter { it.type == "warning" && it.lat != null }.map { it.lat!! to it.lon!! }) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(if (playing) "⏸ Pause playback" else "▶ Play route", Modifier.weight(1f)) { if (cursor == null || cursor!! >= end) cursor = ride.startMs; playing = !playing }
            SmallButton("Whole ride", Modifier.weight(1f)) { winStart = ride.startMs; winEnd = end }
        }
        Card(Modifier.fillMaxWidth().height((100 * chosen.size.coerceIn(1, 4) + 20).dp)) {
            val lanes = chosen.mapIndexed { i, sn ->
                val d = e.reg.def(sn)
                val pts = remember(sn) { e.db.series(id, sn) }
                Lane(Series(com.ralsuwaidico.doggyfree.dashboard.ShortNames.of(sn, d?.name ?: sn), d?.unit ?: "", SeriesColors[i % SeriesColors.size], pts, d?.scaleMin, d?.scaleMax),
                    e.warnings.limits(sn), cursor?.let { c -> pts.minByOrNull { kotlin.math.abs(it.first - c) }?.second?.let { "%.1f".format(it) } } ?: "max %.1f".format(pts.maxOfOrNull { it.second } ?: 0.0))
            }
            StackedChart(lanes, winStart, winEnd, Modifier.fillMaxSize(), cursorMs = cursor, markers = events.filter { it.type == "warning" }.map { it.t }, onTap = { cursor = it },
                onZoomPan = { z, pan -> val span = ((winEnd - winStart) / z).toLong().coerceAtLeast(10_000); val mid = (winStart + winEnd) / 2 + (pan * (winEnd - winStart)).toLong()
                    winStart = (mid - span / 2).coerceAtLeast(ride.startMs); winEnd = (winStart + span).coerceAtMost(end) })
        }
        cursor?.let { c ->
            Card(Modifier.fillMaxWidth()) {
                Body("At ${Fmt.time(c)}", bold = true)
                cursorPt?.let { Label(com.ralsuwaidico.doggyfree.core.Geo.formatLatLon(it.lat, it.lon)) }
                val vals = remember(c / 1000) { e.db.valuesAt(id, c) }
                vals.filter { e.reg.def(it.first)?.group?.name != "PHONE" || it.first in setOf("gps.speed", "phone.lean", "gps.alt") }.take(14).forEach { (s, v) -> KV(e.reg.def(s)?.name ?: s, "%.1f %s".format(v, e.reg.def(s)?.unit ?: "")) }
            }
        }
        Label("Sensors recorded in this ride (tap to graph):", bold = true)
        ChipRow(sensors.map { it.sensor }, chosen.toSet()) { s -> chosen = if (s in chosen) chosen - s else (chosen + s).takeLast(4) }
        if (events.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
            Title("Events")
            events.forEach { ev -> Column(Modifier.fillMaxWidth().clickable { cursor = ev.t }.padding(vertical = 4.dp)) {
                Body("${Fmt.time(ev.t)} · ${ev.type}${ev.zone?.let { " · $it" } ?: ""}", bold = true); Label(ev.detail, maxLines = 3) } }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Edit")
            TextField("Name", ride.name) { e.db.updateRide(id, ContentValues().apply { put("name", it) }) }
            TextField("Notes", ride.notes) { e.db.updateRide(id, ContentValues().apply { put("notes", it) }) }
            ToggleRow("Off-road ride", ride.offroad) { e.db.updateRide(id, ContentValues().apply { put("offroad", if (it) 1 else 0) }); version++ }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("Export CSV", Modifier.weight(1f)) { Exporter.share(ctx, Exporter.write(ctx, "ride-$id.csv", Exporter.rideCsv(e.db, id)), "text/csv") }
            SmallButton("Export JSON", Modifier.weight(1f)) { Exporter.share(ctx, Exporter.write(ctx, "ride-$id.json", Exporter.rideJson(e.db, id)), "application/json") }
            SmallButton("Export GPX", Modifier.weight(1f)) { Exporter.share(ctx, Exporter.write(ctx, "ride-$id.gpx", Gpx.write(ride.name, track)), "application/gpx+xml") }
        }
        var confirm by remember { mutableStateOf(false) }
        SmallButton(if (confirm) "Tap again to delete permanently" else "Delete ride", Modifier.fillMaxWidth(), color = if (confirm) LocalPalette.current.critical else null) {
            if (confirm) { e.db.deleteRide(id); back() } else confirm = true
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun CompareView(e: Engine, rides: List<Ride>, close: () -> Unit) {
    val common = remember(rides) { rides.map { r -> e.db.sensorsInRide(r.id).map { it.sensor }.toSet() }.reduceOrNull { a, b -> a intersect b }.orEmpty().sorted() }
    var sensor by remember { mutableStateOf(common.firstOrNull { it == "speed" } ?: common.firstOrNull()) }
    Screen("Compare rides", close) {
        rides.forEachIndexed { i, r -> Label("${r.name}: %.1f km · ${Fmt.duration(r.movingMs)} · avg %.0f · max %.0f km/h".format(r.distanceM / 1000, r.avgSpeed, r.maxSpeed), color = SeriesColors[i % SeriesColors.size], bold = true) }
        ChipRow(common, setOfNotNull(sensor)) { sensor = it }
        sensor?.let { s ->
            // align by elapsed time from each ride's start
            val series = rides.mapIndexed { i, r -> Series(r.name, "", SeriesColors[i % SeriesColors.size], e.db.series(r.id, s).map { (t, v) -> (t - r.startMs) to v }) }
            val maxT = series.maxOfOrNull { it.points.lastOrNull()?.first ?: 0 } ?: 1
            Card(Modifier.fillMaxWidth().height(300.dp)) { LineChart(series, 0, maxT, Modifier.fillMaxSize()) }
            Label("Horizontal axis: time since each ride started.", size = 12)
        }
        if (common.isEmpty()) Label("These rides have no sensors in common.")
    }
}
