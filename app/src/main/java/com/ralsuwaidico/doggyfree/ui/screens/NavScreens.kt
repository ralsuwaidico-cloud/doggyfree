package com.ralsuwaidico.doggyfree.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.Section
import com.ralsuwaidico.doggyfree.core.Geo
import com.ralsuwaidico.doggyfree.rides.Exporter
import com.ralsuwaidico.doggyfree.rides.Gpx
import com.ralsuwaidico.doggyfree.rides.GpxPoint
import com.ralsuwaidico.doggyfree.rides.GpxRoute
import com.ralsuwaidico.doggyfree.sensors.PhoneSensors
import com.ralsuwaidico.doggyfree.ui.*

object NavApps {
    const val GMAPS = "com.google.android.apps.maps"
    const val WAZE = "com.waze"
    val GAIA = listOf("com.trailbehind.android.gaiagps.pro", "com.trailbehind.android.gaiagps.lite")
    fun installed(ctx: Context, pkg: String) = ctx.packageManager.getLaunchIntentForPackage(pkg) != null
    fun gaia(ctx: Context) = GAIA.firstOrNull { installed(ctx, it) }

    /** Launch next to Doggyfree in split-screen when [split] is true. */
    fun launch(ctx: Context, i: Intent, split: Boolean) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (split) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        runCatching { ctx.startActivity(i) }
    }
    fun googleNav(ctx: Context, lat: Double, lon: Double, split: Boolean) =
        launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lon&mode=l")).setPackage(GMAPS), split)
    fun googleSearch(ctx: Context, q: String, split: Boolean) =
        launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q))).setPackage(GMAPS), split)
    fun waze(ctx: Context, lat: Double?, lon: Double?, q: String?, split: Boolean) =
        launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(if (lat != null) "https://waze.com/ul?ll=$lat,$lon&navigate=yes" else "https://waze.com/ul?q=" + Uri.encode(q ?: ""))).setPackage(WAZE), split)
    fun open(ctx: Context, pkg: String, split: Boolean) { ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { launch(ctx, it, split) } }
}

@Composable
fun RoadScreen(e: Engine, back: () -> Unit, go: (Section) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(true) }
    val nav by e.nav.collectAsState()
    DashboardScreen(e, "road", back, go) {
        Card(Modifier.fillMaxWidth()) {
            Title("Navigate")
            MovingLock(e, "Typing a destination") {
                Column {
                    TextField("Destination (place or address)", query) { query = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("Google Maps", Modifier.weight(1f)) { NavApps.googleSearch(ctx, query, split) }
                        SmallButton("Waze", Modifier.weight(1f)) { NavApps.waze(ctx, null, null, query, split) }
                    }
                }
            }
            nav.targetLat?.let { lat -> SmallButton("Navigate to ${nav.targetName ?: "target"}", Modifier.fillMaxWidth()) { NavApps.googleNav(ctx, lat, nav.targetLon!!, split) } }
            ToggleRow("Open beside the dashboard (split screen)", split) { split = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("Open Google Maps", Modifier.weight(1f)) { NavApps.open(ctx, NavApps.GMAPS, split) }
                SmallButton("Open Waze", Modifier.weight(1f)) { NavApps.open(ctx, NavApps.WAZE, split) }
                NavApps.gaia(ctx)?.let { g -> SmallButton("Open Gaia GPS", Modifier.weight(1f)) { NavApps.open(ctx, g, split) } }
            }
            Label("Google Maps is launched in two-wheeler mode. Installed: " + listOfNotNull(
                "Google Maps".takeIf { NavApps.installed(ctx, NavApps.GMAPS) }, "Waze".takeIf { NavApps.installed(ctx, NavApps.WAZE) }, "Gaia GPS".takeIf { NavApps.gaia(ctx) != null }).joinToString().ifBlank { "none found" })
        }
    }
}

@Composable
fun OffroadScreen(e: Engine, back: () -> Unit) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val now = rememberTick(500)
    val nav by e.nav.collectAsState()
    val trip by e.trip.collectAsState()
    val rec by e.recording.collectAsState()
    var msg by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { Gpx.parse(it, "Imported route") } }
            .onSuccess { r -> e.loadRoute(r); r.waypoints.forEach { w -> e.db.addWaypoint(w.name ?: "GPX waypoint", "gpx", w.lat, w.lon) }; msg = "Loaded ${r.name}: ${r.track.size} points, ${r.waypoints.size} waypoints" }
            .onFailure { msg = "Could not read GPX: ${it.message}" }
    }
    Screen("Off-road", back) {
        StatusStrip(e)
        Card(Modifier.fillMaxWidth()) {
            Title("Gaia GPS")
            val gaia = NavApps.gaia(ctx)
            if (gaia == null) Label("Gaia GPS is not installed. Install it from Google Play; download offline maps inside Gaia (Gaia's own subscription and map rules apply).")
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton("Gaia full screen", Modifier.weight(1f)) { NavApps.open(ctx, gaia, false) }
                BigButton("Gaia + telemetry (split)", Modifier.weight(1f)) { NavApps.open(ctx, gaia, true) }
            }
            Label("Telemetry, warnings, helmet announcements and breadcrumb recording keep running in the background while Gaia is open. Return here with the recent-apps button.", size = 12)
        }
        Card(Modifier.fillMaxWidth().height(320.dp)) { TrackMini(e, Modifier.fillMaxSize()) }
        Label("Offline breadcrumb view: orange = this ride, blue = loaded route, white ring = start. Full offline maps (MapLibre) arrive in a later build.", size = 12)
        Card(Modifier.fillMaxWidth().height(160.dp)) { Compass(e, now) }
        val fix = e.currentFix()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.weight(1f)) { Label("GPS speed"); Big(e.reg.value("gps.speed")?.let { "%.0f".format(it) } ?: "—", "km/h") }
            Card(Modifier.weight(1f)) { Label("Altitude"); Big(e.reg.value("gps.alt")?.let { "%.0f".format(it) } ?: "—", "m") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.weight(1f)) { Label("Pitch (est.)"); Big(e.reg.value("phone.pitch")?.let { "%.0f°".format(it) } ?: "—", "") }
            Card(Modifier.weight(1f)) { Label("Roll (est.)"); Big(e.reg.value("phone.roll")?.let { "%.0f°".format(it) } ?: "—", "") }
            Card(Modifier.weight(1f)) { Label("Gradient (est.)"); Big(e.reg.value("ride.gradient")?.let { "%.0f%%".format(it) } ?: "—", "") }
        }
        SmallButton("Calibrate level (bike upright on flat ground)", Modifier.fillMaxWidth()) { e.phone.calibrateLevel() }
        Card(Modifier.fillMaxWidth()) {
            Body(fix?.let { Geo.formatLatLon(it.lat, it.lon) } ?: "Waiting for GPS…", bold = true)
            Label("Accuracy ${e.reg.value("gps.accuracy")?.let { "%.0f m".format(it) } ?: "—"} · satellites ${e.reg.value("gps.sats")?.toInt() ?: "—"}")
            if (fix != null) {
                nav.startLat?.let { KV("Start", "%.2f km · %03.0f°".format(Geo.distanceM(fix.lat, fix.lon, it, nav.startLon!!) / 1000, PhoneSensors.bearing(fix.lat, fix.lon, it, nav.startLon!!))) }
                nav.campLat?.let { KV("Camp", "%.2f km · %03.0f°".format(Geo.distanceM(fix.lat, fix.lon, it, nav.campLon!!) / 1000, PhoneSensors.bearing(fix.lat, fix.lon, it, nav.campLon!!))) }
            }
            KV("Fuel needed to return (est.)", e.reg.value("calc.fuel_to_start")?.let { "%.1f L".format(it) } ?: "needs ECU fuel data")
            KV("Fuel remaining", e.reg.value("calc.fuel_remaining")?.let { "%.1f L".format(it) } ?: "—")
            KV("Engine temperature", e.reg.value("ecu.coolant")?.let { "%.0f °C".format(it) } ?: "—")
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Trip meters")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { Label("Trip A"); Big("%.2f".format(trip.a), "km"); SmallButton("Reset A") { e.resetTrip('a') } }
                Column(Modifier.weight(1f)) { Label("Trip B"); Big("%.2f".format(trip.b), "km"); SmallButton("Reset B") { e.resetTrip('b') } }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Mark this position")
            val marks = listOf("camp" to "Camp", "fuel" to "Fuel", "danger" to "Obstacle", "meet" to "Meeting point", "emergency" to "Emergency", "point" to "Position")
            marks.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (t, n) -> BigButton(n, Modifier.weight(1f)) {
                        if (fix == null) msg = "No GPS fix yet" else { e.markPosition(t, n + " " + Fmt.time(System.currentTimeMillis())); if (t == "camp") e.setCamp(fix.lat, fix.lon); msg = "$n marked" }
                    } }
                }
                Spacer(Modifier.height(6.dp))
            }
            SmallButton("Set start point here", Modifier.fillMaxWidth()) { e.setStartHere() }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Routes")
            nav.route?.let { r ->
                Body("${r.name}${if (nav.reversed) " (reversed)" else ""} — point ${nav.routeIndex + 1} of ${r.track.size}")
                nav.offRouteM?.let { Label("Off route by %.0f m".format(it), color = if (it > 100) p.critical else p.normal, bold = true) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("Import GPX", Modifier.weight(1f)) { pick.launch(arrayOf("*/*")) }
                SmallButton("Reverse", Modifier.weight(1f)) { nav.route?.let { e.loadRoute(it, !nav.reversed) } }
                SmallButton("Clear", Modifier.weight(1f)) { e.loadRoute(null) }
            }
            SmallButton("Backtrack: follow this ride back to the start", Modifier.fillMaxWidth()) {
                val id = rec.rideId
                val t = id?.let { e.db.track(it) }.orEmpty()
                if (t.size < 2) msg = "Nothing recorded yet in this ride" else { e.loadRoute(GpxRoute("Backtrack", t.map { GpxPoint(it.lat, it.lon, it.alt) }, emptyList()), reversed = true); msg = "Backtracking ${t.size} points" }
            }
            SmallButton("Send current route to Gaia GPS / other app (GPX)", Modifier.fillMaxWidth()) {
                val r = nav.route
                val tp = r?.track?.map { com.ralsuwaidico.doggyfree.rides.TrackPoint(0, it.lat, it.lon, it.ele, null) } ?: rec.rideId?.let { e.db.track(it) }.orEmpty()
                if (tp.isEmpty()) msg = "No route or ride to share" else Exporter.share(ctx, Exporter.write(ctx, "doggyfree-route.gpx", Gpx.write(r?.name ?: "Doggyfree ride", tp, e.db.waypoints())), "application/gpx+xml")
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Waypoints")
            val wps = remember(now / 5000) { e.db.waypoints() }
            if (wps.isEmpty()) Label("None yet")
            wps.take(30).forEach { w ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Body(w.name)
                        Label(fix?.let { "%.2f km · %03.0f°".format(Geo.distanceM(it.lat, it.lon, w.lat, w.lon) / 1000, PhoneSensors.bearing(it.lat, it.lon, w.lat, w.lon)) } ?: Geo.formatLatLon(w.lat, w.lon))
                    }
                    SmallButton("Go") { e.setTarget(w.name, w.lat, w.lon) }
                    Spacer(Modifier.width(6.dp))
                    SmallButton("✕") { e.db.deleteWaypoint(w.id) }
                }
            }
        }
        msg?.let { Label(it, color = p.accent, bold = true) }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun Big(v: String, unit: String) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
        Text(v, color = LocalPalette.current.text, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Label(" $unit")
    }
}

@Composable
fun RallyScreen(e: Engine, back: () -> Unit, setKeys: (((Int) -> Boolean)?) -> Unit) {
    val now = rememberTick(250)
    val nav by e.nav.collectAsState()
    val trip by e.trip.collectAsState()
    // Handlebar remote: most BLE/BT rally remotes send media or volume keys.
    setKeys { code ->
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_DPAD_UP -> { e.adjustRally(0.01); true }
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_DPAD_DOWN -> { e.adjustRally(-0.01); true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_ENTER -> { e.resetTrip('r'); true }
            else -> false
        }
    }
    Screen("Rally", back) {
        Card(Modifier.fillMaxWidth().height(220.dp)) { Compass(e, now, big = true) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton("CAP −10", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: e.reg.value("gps.heading") ?: 0.0) - 10 + 360) % 360) }
            BigButton("CAP −1", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: 0.0) - 1 + 360) % 360) }
            BigButton("CAP +1", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: 0.0) + 1) % 360) }
            BigButton("CAP +10", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: e.reg.value("gps.heading") ?: 0.0) + 10) % 360) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton("CAP = current heading", Modifier.weight(2f)) { e.setCap(e.reg.value("gps.heading") ?: e.reg.value("phone.compass")) }
            BigButton("Clear CAP", Modifier.weight(1f)) { e.setCap(null) }
        }
        Card(Modifier.fillMaxWidth().height(230.dp)) { TripWidget(e) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton("−1.0", Modifier.weight(1f)) { e.adjustRally(-1.0) }
            BigButton("+1.0", Modifier.weight(1f)) { e.adjustRally(1.0) }
            BigButton("Reset", Modifier.weight(1f)) { e.resetTrip('r') }
        }
        Label("Corrections this stage: ${trip.rallyCorrections}. Handlebar remote: Up/Next = +0.01, Down/Previous = −0.01, Play/Enter = reset.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.weight(1f)) { Label("GPS speed"); Big(e.reg.value("gps.speed")?.let { "%.0f".format(it) } ?: "—", "km/h") }
            Card(Modifier.weight(1f)) { Label("Waypoint"); Big(e.reg.value("nav.wp_dist")?.let { "%.2f".format(it) } ?: "—", "km") ; Label(e.reg.value("nav.wp_bearing")?.let { "bearing %03.0f°".format(it) } ?: "no waypoint") }
        }
        nav.route?.let { r -> Card(Modifier.fillMaxWidth()) { Body("Route progress: ${(100.0 * nav.routeIndex / r.track.size.coerceAtLeast(1)).toInt()} %"); Label(r.name) } }
        Label("Digital roadbook files (e.g. RNS) are not supported yet; GPX routes and waypoints are.", size = 12)
    }
}
