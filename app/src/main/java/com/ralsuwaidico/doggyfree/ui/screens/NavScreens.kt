package com.ralsuwaidico.doggyfree.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.core.Geo
import com.ralsuwaidico.doggyfree.dashboard.TileStyle
import com.ralsuwaidico.doggyfree.rides.Exporter
import com.ralsuwaidico.doggyfree.rides.Gpx
import com.ralsuwaidico.doggyfree.rides.GpxPoint
import com.ralsuwaidico.doggyfree.rides.GpxRoute
import com.ralsuwaidico.doggyfree.rides.TrackPoint
import com.ralsuwaidico.doggyfree.sensors.PhoneSensors
import com.ralsuwaidico.doggyfree.ui.*
import com.ralsuwaidico.doggyfree.ui.ride.NavPanel
import com.ralsuwaidico.doggyfree.ui.ride.Tile
import com.ralsuwaidico.doggyfree.ui.ride.WarningStrip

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

/** Compact action used in the riding tabs (min 48 dp tall for gloves). */
@Composable
fun Action(text: String, modifier: Modifier = Modifier, highlight: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).background(if (highlight) p.accent.copy(alpha = 0.25f) else p.card).clickable(onClick = onClick)
        .padding(horizontal = 4.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
    }
}

// ---------------------------------------------------------------- Off-road

@Composable
fun OffroadTab(e: Engine, landscape: Boolean) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val now = rememberTick(250)
    val nav by e.nav.collectAsState()
    val trip by e.trip.collectAsState()
    val rec by e.recording.collectAsState()
    var msg by remember { mutableStateOf<String?>(null) }
    var markMenu by remember { mutableStateOf(false) }
    var routeMenu by remember { mutableStateOf(false) }
    var waypoints by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { Gpx.parse(it, "Imported route") } }
            .onSuccess { r -> e.loadRoute(r); r.waypoints.forEach { w -> e.db.addWaypoint(w.name ?: "GPX waypoint", "gpx", w.lat, w.lon) }; msg = "Loaded ${r.name}: ${r.track.size} points" }
            .onFailure { msg = "Could not read GPX: ${it.message}" }
    }
    val gaia = NavApps.gaia(ctx)
    val fix = e.currentFix()

    @Composable fun readings(mod: Modifier) {
        Column(mod, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("gps.speed", "gps.alt", "ecu.coolant", "ecu.fuel_level").forEach { Tile(e, it, TileStyle.VALUE, now, Modifier.weight(1f).fillMaxHeight()) }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TripTile("TRIP A", trip.a, Modifier.weight(1f).fillMaxHeight()) { e.resetTrip('a') }
                TripTile("TRIP B", trip.b, Modifier.weight(1f).fillMaxHeight()) { e.resetTrip('b') }
                Tile(e, "nav.start_dist", TileStyle.VALUE, now, Modifier.weight(1f).fillMaxHeight())
                Tile(e, "calc.fuel_to_start", TileStyle.VALUE, now, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }

    @Composable fun actions(mod: Modifier) {
        Row(mod, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.weight(1f)) {
                Action("Mark ▾", Modifier.fillMaxWidth()) { markMenu = true }
                DropdownMenu(markMenu, { markMenu = false }) {
                    listOf("camp" to "Camp", "fuel" to "Fuel", "danger" to "Obstacle", "meet" to "Meeting point", "emergency" to "Emergency", "point" to "Position").forEach { (t, n) ->
                        DropdownMenuItem(text = { Text(n) }, onClick = {
                            markMenu = false
                            if (fix == null) msg = "No GPS fix yet" else { e.markPosition(t, n + " " + Fmt.time(System.currentTimeMillis())); if (t == "camp") e.setCamp(fix.lat, fix.lon); msg = "$n marked" }
                        })
                    }
                    DropdownMenuItem(text = { Text("Set start point here") }, onClick = { markMenu = false; e.setStartHere(); msg = "Start point set" })
                }
            }
            Action("Waypoints", Modifier.weight(1f)) { waypoints = true }
            Box(Modifier.weight(1f)) {
                Action("Route ▾", Modifier.fillMaxWidth(), highlight = nav.route != null) { routeMenu = true }
                DropdownMenu(routeMenu, { routeMenu = false }) {
                    DropdownMenuItem(text = { Text("Import GPX…") }, onClick = { routeMenu = false; pick.launch(arrayOf("*/*")) })
                    DropdownMenuItem(text = { Text("Backtrack this ride") }, onClick = {
                        routeMenu = false
                        val t = rec.rideId?.let { e.db.track(it) }.orEmpty()
                        if (t.size < 2) msg = "Nothing recorded yet in this ride" else { e.loadRoute(GpxRoute("Backtrack", t.map { GpxPoint(it.lat, it.lon, it.alt) }, emptyList()), reversed = true); msg = "Backtracking" }
                    })
                    DropdownMenuItem(text = { Text("Reverse route") }, enabled = nav.route != null, onClick = { routeMenu = false; nav.route?.let { e.loadRoute(it, !nav.reversed) } })
                    DropdownMenuItem(text = { Text("Share route as GPX (Gaia)") }, onClick = {
                        routeMenu = false
                        val r = nav.route
                        val tp = r?.track?.map { TrackPoint(0, it.lat, it.lon, it.ele, null) } ?: rec.rideId?.let { e.db.track(it) }.orEmpty()
                        if (tp.isEmpty()) msg = "No route or ride to share" else Exporter.share(ctx, Exporter.write(ctx, "doggyfree-route.gpx", Gpx.write(r?.name ?: "Doggyfree ride", tp, e.db.waypoints())), "application/gpx+xml")
                    })
                    DropdownMenuItem(text = { Text("Clear route") }, enabled = nav.route != null, onClick = { routeMenu = false; e.loadRoute(null) })
                    DropdownMenuItem(text = { Text("Calibrate level (bike upright)") }, onClick = { routeMenu = false; e.phone.calibrateLevel(); msg = "Level calibrated" })
                }
            }
            Action(if (gaia != null) "Gaia ⧉" else "Gaia n/a", Modifier.weight(1f)) {
                if (gaia != null) NavApps.open(ctx, gaia, true) else msg = "Gaia GPS is not installed (install from Google Play; download offline maps inside Gaia)"
            }
        }
    }

    @Composable fun routeLine() {
        val r = nav.route
        val line = when {
            msg != null -> msg!!
            r != null -> "${r.name}${if (nav.reversed) " (reversed)" else ""} · ${nav.routeIndex + 1}/${r.track.size}" + (nav.offRouteM?.let { " · off route %.0f m".format(it) } ?: "")
            fix != null -> Geo.formatLatLon(fix.lat, fix.lon) + " · ±%.0f m".format(e.reg.value("gps.accuracy") ?: 0.0)
            else -> "Waiting for GPS"
        }
        val off = (nav.offRouteM ?: 0.0) > 100
        Text(line, Modifier.fillMaxWidth().clickable { msg = null }, color = if (off) p.critical else p.dim, fontSize = 11.sp, maxLines = 1)
    }

    if (!landscape) Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NavPanel(e, now, {}, Modifier.fillMaxWidth().weight(1f), showGaia = false)
        routeLine()
        readings(Modifier.fillMaxWidth().height(150.dp))
        actions(Modifier.fillMaxWidth())
        WarningStrip(e)
    } else Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NavPanel(e, now, {}, Modifier.weight(0.52f).fillMaxHeight(), showGaia = false)
        Column(Modifier.weight(0.48f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            readings(Modifier.fillMaxWidth().weight(1f).heightIn(min = 130.dp))
            if (msg != null || (nav.offRouteM ?: 0.0) > 100) routeLine()
            actions(Modifier.fillMaxWidth())
            WarningStrip(e)
        }
    }

    if (waypoints) AlertDialog(onDismissRequest = { waypoints = false }, confirmButton = { TextButton({ waypoints = false }) { Text("Close") } },
        title = { Text("Waypoints") }, text = {
            val wps = remember { e.db.waypoints() }
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (wps.isEmpty()) Text("None yet. Use Mark to save positions, or import a GPX file.")
                wps.forEach { w ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(w.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(fix?.let { "%.2f km · %03.0f°".format(Geo.distanceM(it.lat, it.lon, w.lat, w.lon) / 1000, PhoneSensors.bearing(it.lat, it.lon, w.lat, w.lon)) } ?: Geo.formatLatLon(w.lat, w.lon), fontSize = 12.sp)
                        }
                        TextButton({ e.setTarget(w.name, w.lat, w.lon); waypoints = false }) { Text("Go") }
                        TextButton({ e.db.deleteWaypoint(w.id); waypoints = false }) { Text("Delete") }
                    }
                }
                if (nav.targetLat != null) TextButton({ e.setTarget(null, null, null); waypoints = false }) { Text("Clear current target") }
            }
        })
}

@Composable
fun TripTile(label: String, km: Double, modifier: Modifier, onReset: () -> Unit) {
    val p = LocalPalette.current
    var confirm by remember { mutableStateOf(false) }
    Column(modifier.clip(RoundedCornerShape(6.dp)).background(p.card).clickable { if (confirm) { onReset(); confirm = false } else confirm = true }.padding(horizontal = 7.dp, vertical = 5.dp)) {
        Text(label, color = p.dim, style = Type.label.copy(fontSize = 9.sp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val size = minOf(maxHeight.value * 0.8f, maxWidth.value / 3.2f, 30f)
            Text("%.2f".format(km), Modifier.align(Alignment.CenterStart), color = p.text, style = Type.number.copy(fontSize = size.sp), maxLines = 1, softWrap = false)
        }
        Text(if (confirm) "TAP AGAIN TO RESET" else "km", color = if (confirm) p.caution else p.dim, fontSize = 9.sp, maxLines = 1, softWrap = false)
    }
}

// ---------------------------------------------------------------- Rally

@Composable
fun RallyTab(e: Engine, landscape: Boolean, setKeys: (((Int) -> Boolean)?) -> Unit) {
    val p = LocalPalette.current
    val now = rememberTick(250)
    val nav by e.nav.collectAsState()
    val trip by e.trip.collectAsState()
    // Handlebar remote: most rally remotes send media or volume keys.
    setKeys { code ->
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_DPAD_UP -> { e.adjustRally(0.01); true }
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_DPAD_DOWN -> { e.adjustRally(-0.01); true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_ENTER -> { e.resetTrip('r'); true }
            else -> false
        }
    }
    val heading = e.reg.value("gps.heading") ?: e.reg.value("phone.compass")

    @Composable fun capPanel(mod: Modifier) {
        Column(mod.clip(RoundedCornerShape(7.dp)).background(p.card).padding(8.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth()) { Compass(e, now, big = true) }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Action("−10", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: heading ?: 0.0) - 10 + 360) % 360) }
                Action("−1", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: heading ?: 0.0) - 1 + 360) % 360) }
                Action("CAP = HDG", Modifier.weight(1.4f), highlight = true) { e.setCap(heading) }
                Action("+1", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: heading ?: 0.0) + 1) % 360) }
                Action("+10", Modifier.weight(1f)) { e.setCap(((nav.capHeading ?: heading ?: 0.0) + 10) % 360) }
            }
        }
    }

    @Composable fun tripPanel(mod: Modifier) {
        Column(mod.clip(RoundedCornerShape(7.dp)).background(p.card).padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("RALLY TRIP", color = p.dim, style = Type.label, modifier = Modifier.weight(1f))
                Text("${trip.rallyCorrections} corrections", color = p.dim, fontSize = 10.sp)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                val size = minOf(maxHeight.value * 0.75f, maxWidth.value / 5f, 88f)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.2f".format(trip.rally), color = p.text, style = Type.number.copy(fontSize = size.sp), maxLines = 1)
                    Text(" km", color = p.dim, style = Type.unit.copy(fontSize = 14.sp), modifier = Modifier.padding(bottom = (size * 0.18f).dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Action("−1", Modifier.weight(1f)) { e.adjustRally(-1.0) }
                Action("−0.1", Modifier.weight(1f)) { e.adjustRally(-0.1) }
                Action("−.01", Modifier.weight(1f)) { e.adjustRally(-0.01) }
                Action("+.01", Modifier.weight(1f)) { e.adjustRally(0.01) }
                Action("+0.1", Modifier.weight(1f)) { e.adjustRally(0.1) }
                Action("+1", Modifier.weight(1f)) { e.adjustRally(1.0) }
                Action("RST", Modifier.weight(1f)) { e.resetTrip('r') }
            }
        }
    }

    @Composable fun tiles(mod: Modifier) {
        Column(mod, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TripTile("TRIP A", trip.a, Modifier.weight(1f).fillMaxHeight()) { e.resetTrip('a') }
                TripTile("TRIP B", trip.b, Modifier.weight(1f).fillMaxHeight()) { e.resetTrip('b') }
                Tile(e, "nav.wp_dist", TileStyle.VALUE, now, Modifier.weight(1f).fillMaxHeight())
                Tile(e, "nav.wp_bearing", TileStyle.VALUE, now, Modifier.weight(1f).fillMaxHeight())
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("gps.speed", "ecu.coolant", "ecu.fuel_level", "ecu.rpm").forEach { Tile(e, it, TileStyle.VALUE, now, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }

    if (!landscape) Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        capPanel(Modifier.fillMaxWidth().weight(1f))
        tripPanel(Modifier.fillMaxWidth().weight(0.8f))
        tiles(Modifier.fillMaxWidth().height(150.dp))
        nav.route?.let { r -> Text("Route ${r.name}: ${(100.0 * nav.routeIndex / r.track.size.coerceAtLeast(1)).toInt()} %", color = p.dim, fontSize = 11.sp) }
        WarningStrip(e)
    } else Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        capPanel(Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.weight(1.2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            tripPanel(Modifier.fillMaxWidth().weight(0.9f))
            tiles(Modifier.fillMaxWidth().weight(1f))
            WarningStrip(e)
        }
    }
}

// ---------------------------------------------------------------- Navigation preferences (Settings)

@Composable
fun NavPrefsScreen(e: Engine, back: () -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(true) }
    val nav by e.nav.collectAsState()
    Screen("Navigation", back) {
        Card(Modifier.fillMaxWidth()) {
            Title("Road navigation")
            MovingLock(e, "Typing a destination") {
                Column {
                    TextField("Destination (place or address)", query) { query = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("Google Maps", Modifier.weight(1f)) { NavApps.googleSearch(ctx, query, split) }
                        SmallButton("Waze", Modifier.weight(1f)) { NavApps.waze(ctx, null, null, query, split) }
                    }
                }
            }
            nav.targetLat?.let { lat -> SmallButton("Navigate to ${nav.targetName ?: "target"} with Google Maps", Modifier.fillMaxWidth()) { NavApps.googleNav(ctx, lat, nav.targetLon!!, split) } }
            ToggleRow("Open beside the dashboard (split screen)", split) { split = it }
        }
        Card(Modifier.fillMaxWidth()) {
            Title("Apps")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("Gaia GPS", Modifier.weight(1f)) { NavApps.gaia(ctx)?.let { NavApps.open(ctx, it, split) } }
                SmallButton("Google Maps", Modifier.weight(1f)) { NavApps.open(ctx, NavApps.GMAPS, split) }
                SmallButton("Waze", Modifier.weight(1f)) { NavApps.open(ctx, NavApps.WAZE, split) }
            }
            KV("Installed", listOfNotNull("Gaia GPS".takeIf { NavApps.gaia(ctx) != null }, "Google Maps".takeIf { NavApps.installed(ctx, NavApps.GMAPS) },
                "Waze".takeIf { NavApps.installed(ctx, NavApps.WAZE) }).joinToString().ifBlank { "none found" })
            Label("Gaia GPS is the off-road map: download offline maps inside Gaia. Doggyfree keeps recording, graphing and warning in the background while Gaia or Maps is open. The dashboard's left panel is Doggyfree's own track preview, not a Gaia map.", size = 12)
        }
    }
}
