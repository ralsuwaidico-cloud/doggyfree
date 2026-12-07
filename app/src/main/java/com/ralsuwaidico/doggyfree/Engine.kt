package com.ralsuwaidico.doggyfree

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import com.ralsuwaidico.doggyfree.bluetooth.BtManager
import com.ralsuwaidico.doggyfree.bluetooth.Capability
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.HeartRateDriver
import com.ralsuwaidico.doggyfree.core.*
import com.ralsuwaidico.doggyfree.dashboard.Dashboard
import com.ralsuwaidico.doggyfree.dashboard.DefaultDashboards
import com.ralsuwaidico.doggyfree.dashboard.RideLayouts
import com.ralsuwaidico.doggyfree.ecu.BleUartTransport
import com.ralsuwaidico.doggyfree.ecu.EcuStatus
import com.ralsuwaidico.doggyfree.ecu.Elm327Session
import com.ralsuwaidico.doggyfree.ecu.SppTransport
import com.ralsuwaidico.doggyfree.media.MediaHub
import com.ralsuwaidico.doggyfree.rides.GpxRoute
import com.ralsuwaidico.doggyfree.rides.RideDb
import com.ralsuwaidico.doggyfree.rides.RideEvent
import com.ralsuwaidico.doggyfree.rides.TrackPoint
import com.ralsuwaidico.doggyfree.sensors.PhoneSensors
import com.ralsuwaidico.doggyfree.service.RideService
import com.ralsuwaidico.doggyfree.warnings.Limits
import com.ralsuwaidico.doggyfree.warnings.WarningEngine
import com.ralsuwaidico.doggyfree.warnings.WarningEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

@Serializable
data class GraphPreset(val id: String, val name: String, val sensors: List<String>, val normalized: Boolean = false, val windowSec: Int = 60)

data class RecordingState(val rideId: Long? = null, val startMs: Long = 0, val simulated: Boolean = false)

data class TripState(val a: Double = 0.0, val b: Double = 0.0, val rally: Double = 0.0, val rallyCorrections: Int = 0)

data class NavState(
    val startLat: Double? = null, val startLon: Double? = null,
    val campLat: Double? = null, val campLon: Double? = null,
    val targetName: String? = null, val targetLat: Double? = null, val targetLon: Double? = null,
    val route: GpxRoute? = null, val routeIndex: Int = 0, val offRouteM: Double? = null, val reversed: Boolean = false,
    val capHeading: Double? = null,
)

/** The whole running system. One instance for the app process. */
class Engine(val ctx: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = JsonStore(ctx)
    val reg = SensorRegistry()
    val db = RideDb(ctx)
    val bt = BtManager(ctx, store, scope)
    val phone = PhoneSensors(ctx, reg)
    val media = MediaHub(ctx)
    val warnings = WarningEngine()
    private val hr = HeartRateDriver(ctx, reg)
    /** Bounded passive diagnostic event log (Bluetooth/ECU failures), used by the Device Diagnostics Centre. */
    val diagLog = com.ralsuwaidico.doggyfree.diag.DiagLog(java.io.File(ctx.filesDir, "diag/events.jsonl"))
    val diagCenter by lazy { com.ralsuwaidico.doggyfree.diag.DiagCenter(this) }

    private val _settings = MutableStateFlow(store.load("settings", Settings.serializer()) { Settings() })
    val settings: StateFlow<Settings> = _settings.asStateFlow()
    private val _garage = MutableStateFlow(store.load("garage", Garage.serializer()) { Garage.default() })
    val garage: StateFlow<Garage> = _garage.asStateFlow()
    private val _dashboards = MutableStateFlow(store.load("dashboards", ListSerializer(Dashboard.serializer())) { DefaultDashboards.all })
    val dashboards: StateFlow<List<Dashboard>> = _dashboards.asStateFlow()
    private val _presets = MutableStateFlow(store.load("graph_presets", ListSerializer(GraphPreset.serializer())) { defaultPresets() })
    val presets: StateFlow<List<GraphPreset>> = _presets.asStateFlow()
    private val _ride = MutableStateFlow(store.load("ride_layout", RideLayouts.serializer()) { RideLayouts() })
    val rideLayouts: StateFlow<RideLayouts> = _ride.asStateFlow()
    fun saveRideLayouts(l: RideLayouts) { _ride.value = l; store.save("ride_layout", RideLayouts.serializer(), l) }
    private val _limits = MutableStateFlow(store.load("limits", ListSerializer(Limits.serializer())) { defaultLimits() })
    val limits: StateFlow<List<Limits>> = _limits.asStateFlow()

    private val _ecu = MutableStateFlow<EcuStatus?>(null)
    val ecu: StateFlow<EcuStatus?> = _ecu.asStateFlow()
    private var ecuJob: Job? = null
    private var ecuSession: Elm327Session? = null

    private val _rec = MutableStateFlow(RecordingState())
    val recording: StateFlow<RecordingState> = _rec.asStateFlow()
    private var metrics = RideMetrics()
    private val _trip = MutableStateFlow(TripState())
    val trip: StateFlow<TripState> = _trip.asStateFlow()
    private val _nav = MutableStateFlow(NavState())
    val nav: StateFlow<NavState> = _nav.asStateFlow()
    private val _active = MutableStateFlow<List<WarningEvent>>(emptyList())
    val activeWarnings: StateFlow<List<WarningEvent>> = _active.asStateFlow()
    private val _simulation = MutableStateFlow(false)
    val simulation: StateFlow<Boolean> = _simulation.asStateFlow()
    private val _shutdownAt = MutableStateFlow<Long?>(null)
    val shutdownAt: StateFlow<Long?> = _shutdownAt.asStateFlow()

    private var started = false
    private var simJob: Job? = null
    private var lastFix: TrackPoint? = null
    private var aboveSpeedSince = 0L
    private var refuelBaseKm = 0.0
    private var fuelUsedL = 0.0

    fun start() {
        if (started) return
        started = true
        _limits.value.forEach { warnings.setLimits(it) }
        warnings.onRaise = ::onWarning
        warnings.onClear = ::onWarningClear
        media.warningVolume = _settings.value.warningVolume
        phone.onLocation = onLoc@{ loc ->
            if (_simulation.value) return@onLoc
            if (_nav.value.startLat == null) _nav.update { it.copy(startLat = loc.latitude, startLon = loc.longitude) }
            onFix(TrackPoint(loc.time, loc.latitude, loc.longitude, if (loc.hasAltitude()) loc.altitude else null, if (loc.hasSpeed()) loc.speed * 3.6 else null), loc.accuracy.toDouble())
        }
        phone.start(); bt.start(); media.start()
        diagLog.retentionDays = _settings.value.diagRetentionDays
        diagCenter.startPassive()
        recoverUnfinishedRides()
        scope.launch { calcLoop() }
        scope.launch { sampleLoop() }
        connectAuto()
    }

    fun onPermissionsGranted() { phone.onPermissionsChanged(); bt.start(); connectAuto(); ensureService() }

    // ---------- settings & persistence ----------
    fun updateSettings(f: (Settings) -> Settings) { _settings.update(f); store.save("settings", Settings.serializer(), _settings.value); media.warningVolume = _settings.value.warningVolume }
    fun updateGarage(f: (Garage) -> Garage) { _garage.update(f); store.save("garage", Garage.serializer(), _garage.value) }
    fun saveDashboards(list: List<Dashboard>) { _dashboards.value = list; store.save("dashboards", ListSerializer(Dashboard.serializer()), list) }
    fun savePresets(list: List<GraphPreset>) { _presets.value = list; store.save("graph_presets", ListSerializer(GraphPreset.serializer()), list) }
    fun saveLimits(l: Limits) {
        val list = _limits.value.filterNot { it.sensorId == l.sensorId } + l
        _limits.value = list; warnings.setLimits(l)
        store.save("limits", ListSerializer(Limits.serializer()), list)
    }
    fun removeLimits(id: String) {
        _limits.value = _limits.value.filterNot { it.sensorId == id }; warnings.removeLimits(id)
        store.save("limits", ListSerializer(Limits.serializer()), _limits.value)
    }

    private fun defaultPresets() = listOf(
        GraphPreset("p1", "Power", listOf("ecu.tps", "ecu.rpm", "speed", "calc.hp"), normalized = true),
        GraphPreset("p2", "Engine monitor", listOf("ecu.coolant", "ecu.load", "ecu.rpm", "ecu.tps"), normalized = true),
        GraphPreset("p3", "Charging", listOf("ecu.battery_v", "ecu.rpm")),
        GraphPreset("p4", "Fuel", listOf("calc.fuel_rate", "speed")),
        GraphPreset("p5", "Terrain", listOf("gps.alt", "gps.speed", "phone.pitch", "phone.roll"), normalized = true),
        GraphPreset("p6", "Torque & power", listOf("ecu.tps", "ecu.rpm", "calc.torque", "calc.hp"), normalized = true),
        GraphPreset("p7", "Climb", listOf("speed", "gps.alt", "ride.gradient"), normalized = true),
    )

    /** Informational starting limits — clearly marked as user limits, not Aprilia specifications. Editable or removable. */
    private fun defaultLimits() = listOf(
        Limits("ecu.coolant", upperWarn = 105.0, upperCrit = 112.0, hysteresis = 3.0, persistMs = 5000, rateWarnPerS = null, source = "Starting value — informational, adjust to your owner's manual"),
        Limits("ecu.battery_v", lowerWarn = 11.8, lowerCrit = 11.2, hysteresis = 0.2, persistMs = 10_000, source = "Typical 12 V lead-acid/LiFePO4 guidance; informational"),
        Limits("phone.thermal", upperWarn = 3.0, upperCrit = 4.0, persistMs = 0, source = "Android thermal status (severe / critical)"),
        Limits("phone.batt_temp", upperWarn = 45.0, upperCrit = 50.0, hysteresis = 2.0, persistMs = 10_000, source = "Informational; Samsung's own protection stays in control"),
    )

    // ---------- connections ----------
    fun connectAuto() {
        val obd = bt.slot(DeviceCategory.OBD)
        if (obd != null && obd.autoConnect && ecuJob?.isActive != true && !_simulation.value) connectEcu(obd.address!!, obd.useBle)
        bt.slots.value.filter { it.address != null && it.autoConnect && Capability.HEART_RATE in it.capabilities }.forEach { s -> bt.device(s.address!!)?.let { hr.connect(it) } }
    }

    fun connectEcu(address: String, ble: Boolean) {
        disconnectEcu()
        val dev = bt.device(address) ?: return
        val transport = if (ble) BleUartTransport(ctx, dev) else SppTransport(dev)
        val s = Elm327Session(transport, reg)
        s.thermalSlowdown = phone.isThermallyThrottled
        ecuSession = s
        ecuJob = scope.launch {
            launch { s.status.collect { st ->
                val prev = _ecu.value
                _ecu.value = st
                if (prev != null && prev.phase.name == "POLLING" && st.phase.name == "RECONNECTING") logInterruption("ECU link lost: ${st.lastError}")
            } }
            s.run()
        }
        bt.slots.value.firstOrNull { it.address == address }?.let { bt.logEvent(it.id, address, "ECU connect requested") }
    }

    fun disconnectEcu() { ecuJob?.cancel(); ecuJob = null; ecuSession = null }

    fun refreshEcuCodes() { val s = ecuSession ?: return; scope.launch { runCatching { s.readOnce() } } }

    // ---------- simulation (Device Lab only) ----------
    fun setSimulation(on: Boolean) {
        if (on == _simulation.value) return
        if (_rec.value.rideId != null) stopRecording()
        _simulation.value = on
        reg.setSimulationMode(on)
        simJob?.cancel()
        if (on) { disconnectEcu(); simJob = scope.launch { simulate() } } else connectAuto()
    }

    private suspend fun simulate() {
        var t = 0.0; var lat = 24.20; var lon = 55.75; var heading = 60.0; var alt = 120.0
        val sim = com.ralsuwaidico.doggyfree.core.Quality.SIMULATED
        val src = "Simulator"
        while (currentCoroutineContext().isActive) {
            t += 0.2
            val speed = (60 + 40 * kotlin.math.sin(t / 15)).coerceAtLeast(0.0)
            val rpm = 2500 + speed * 55 + 300 * kotlin.math.sin(t)
            val tps = (30 + 25 * kotlin.math.sin(t / 3)).coerceIn(0.0, 100.0)
            heading = (heading + 0.4 * kotlin.math.sin(t / 7)) % 360
            val d = speed / 3.6 * 0.2
            lat += d * kotlin.math.cos(Math.toRadians(heading)) / 111_320.0
            lon += d * kotlin.math.sin(Math.toRadians(heading)) / (111_320.0 * kotlin.math.cos(Math.toRadians(lat)))
            alt += 0.2 * kotlin.math.sin(t / 20)
            mapOf("ecu.speed" to speed, "ecu.rpm" to rpm, "ecu.tps" to tps, "ecu.load" to tps * 0.9, "ecu.coolant" to 92 + 14 * kotlin.math.sin(t / 40),
                "ecu.iat" to 38.0, "ecu.battery_v" to 13.9, "ecu.fuel_level" to (80 - t / 20).coerceAtLeast(5.0), "gps.speed" to speed, "gps.lat" to lat, "gps.lon" to lon,
                "gps.alt" to alt, "gps.heading" to heading, "gps.accuracy" to 4.0, "phone.lean" to 20 * kotlin.math.sin(t / 2), "phone.pitch" to 2.0, "phone.roll" to 20 * kotlin.math.sin(t / 2),
                "phone.compass" to heading, "phone.thermal" to 1.0, "phone.battery" to 85.0, "phone.batt_temp" to 38.0, "ext.hr" to 95 + 10 * kotlin.math.sin(t / 9),
            ).forEach { (k, v) -> reg.publish(k, v, sim, src) }
            onFix(TrackPoint(System.currentTimeMillis(), lat, lon, alt, speed), 4.0)
            delay(200)
        }
    }

    // ---------- calculations ----------
    private fun q(id: String) = reg.states.value[id]?.reading?.quality ?: Quality.UNAVAILABLE
    private fun calcQ(vararg ids: String): Quality = if (_simulation.value) Quality.SIMULATED else if (ids.any { q(it) == Quality.ESTIMATED }) Quality.ESTIMATED else Quality.CALCULATED

    private suspend fun calcLoop() {
        var lastT = System.currentTimeMillis()
        while (currentCoroutineContext().isActive) {
            delay(250)
            val now = System.currentTimeMillis(); val dtH = (now - lastT) / 3_600_000.0; lastT = now
            val v = _garage.value.active
            val ecuSpeed = reg.value("ecu.speed"); val gpsSpeed = reg.value("gps.speed")
            val speed = ecuSpeed ?: gpsSpeed
            if (speed != null) reg.publish("speed", speed, if (_simulation.value) Quality.SIMULATED else Quality.LIVE, if (ecuSpeed != null) "ECU" else "GPS")

            val rpm = reg.value("ecu.rpm"); val load = reg.value("ecu.load")
            if (rpm != null && load != null && q("ecu.load") != Quality.STALE) {
                Estimators.torque(rpm, load, v)?.let { tq ->
                    reg.publish("calc.torque", tq, calcQ().let { if (it == Quality.CALCULATED) Quality.ESTIMATED else it }, "Model")
                    reg.publish("calc.hp", Estimators.horsepower(tq, rpm), calcQ().let { if (it == Quality.CALCULATED) Quality.ESTIMATED else it }, "Model")
                }
            }
            val lvl = reg.value("ecu.fuel_level")
            val tank = v.tankLitres
            if (lvl != null && tank != null) {
                val rem = lvl / 100 * tank
                reg.publish("calc.fuel_remaining", rem, calcQ("ecu.fuel_level"), "ECU fuel level × tank")
            }
            val rate = reg.value("calc.fuel_rate")
            if (rate != null && speed != null) {
                fuelUsedL += rate * dtH
                if (speed > 3) reg.publish("calc.economy_inst", speed / rate.coerceAtLeast(0.05), Quality.ESTIMATED.takeUnless { _simulation.value } ?: Quality.SIMULATED, "ECU fuel rate")
                reg.publish("calc.fuel_used", fuelUsedL, Quality.ESTIMATED.takeUnless { _simulation.value } ?: Quality.SIMULATED, "ECU fuel rate")
                val km = metrics.distanceM / 1000
                if (fuelUsedL > 0.05 && km > 1) {
                    val econ = km / fuelUsedL
                    val sq = Quality.ESTIMATED.takeUnless { _simulation.value } ?: Quality.SIMULATED
                    reg.publish("calc.economy_avg", econ, sq, "Ride")
                    reg.value("calc.fuel_remaining")?.let { reg.publish("calc.range", it * econ, sq, "Ride economy") }
                    reg.value("nav.start_dist")?.let { reg.publish("calc.fuel_to_start", it * 1.3 / econ, sq, "Straight line × 1.3 ÷ economy") }
                    reg.value("nav.wp_dist")?.let { reg.publish("calc.fuel_to_dest", it * 1.3 / econ, sq, "Straight line × 1.3 ÷ economy") }
                }
            }
            val wf = reg.value("ecu.wheel_f"); val wr = reg.value("ecu.wheel_r")
            if (wf != null && wr != null) Estimators.slip(wf, wr)?.let { reg.publish("calc.slip", it, calcQ(), "Wheel speeds") }

            // feed warning engine
            for (l in warnings.allLimits()) reg.value(l.sensorId)?.let { warnings.evaluate(l.sensorId, it, now) }
            _active.value = warnings.active()

            // ignition-off shutdown timer
            _shutdownAt.value?.let { if (now >= it) performShutdown() }
            phone.isThermallyThrottled.let { ecuSession?.thermalSlowdown = it }
            autoRecord(speed, now)
        }
    }

    private fun autoRecord(speed: Double?, now: Long) {
        val s = _settings.value
        if (!s.autoRecord || _rec.value.rideId != null || _simulation.value) return
        if (speed != null && speed >= s.autoRecordSpeedKmh) {
            if (aboveSpeedSince == 0L) aboveSpeedSince = now
            if (now - aboveSpeedSince > 10_000) startRecording()
        } else aboveSpeedSince = 0
    }

    private fun onFix(p: TrackPoint, accuracy: Double) {
        val prev = lastFix
        lastFix = p
        val sim = _simulation.value
        val cq = if (sim) Quality.SIMULATED else Quality.CALCULATED
        if (prev != null && accuracy <= 25) {
            val d = Geo.distanceM(prev.lat, prev.lon, p.lat, p.lon)
            if ((p.speed ?: 0.0) > 3 && d < 500) {
                _trip.update { it.copy(a = it.a + d / 1000, b = it.b + d / 1000, rally = it.rally + d / 1000) }
                refuelBaseKm += d / 1000
            }
        }
        val t = _trip.value
        reg.publish("trip.a", t.a, cq, "GPS"); reg.publish("trip.b", t.b, cq, "GPS"); reg.publish("trip.rally", t.rally, cq, "GPS")
        reg.publish("calc.dist_refuel", refuelBaseKm, cq, "GPS")
        metrics.addFix(p.t, p.lat, p.lon, accuracy, p.speed, p.alt)
        if (_rec.value.rideId != null) {
            reg.publish("ride.distance", metrics.distanceM / 1000, cq, "Ride"); reg.publish("ride.moving_time", metrics.movingMs / 60000.0, cq, "Ride")
            reg.publish("ride.stopped_time", metrics.stoppedMs / 60000.0, cq, "Ride"); reg.publish("ride.avg_speed", metrics.avgSpeedKmh, cq, "Ride")
            reg.publish("ride.max_speed", metrics.maxSpeedKmh, cq, "Ride"); reg.publish("ride.elev_gain", metrics.elevGainM, cq, "Ride")
            reg.publish("ride.elev_loss", metrics.elevLossM, cq, "Ride")
            metrics.gradientPct?.let { reg.publish("ride.gradient", it, if (sim) Quality.SIMULATED else Quality.ESTIMATED, "GPS") }
            _rec.value.rideId?.let { if (accuracy <= 30) db.insertTrack(it, p) }
        }
        val n = _nav.value
        n.startLat?.let { reg.publish("nav.start_dist", Geo.distanceM(p.lat, p.lon, it, n.startLon!!) / 1000, cq, "GPS") }
        // waypoint / route following
        var tLat = n.targetLat; var tLon = n.targetLon
        val route = n.route
        if (route != null && route.track.isNotEmpty()) {
            val pts = if (n.reversed) route.track.reversed() else route.track
            var best = n.routeIndex; var bestD = Double.MAX_VALUE
            val from = (n.routeIndex - 20).coerceAtLeast(0); val to = (n.routeIndex + 200).coerceAtMost(pts.size - 1)
            for (i in from..to) { val d = Geo.distanceM(p.lat, p.lon, pts[i].lat, pts[i].lon); if (d < bestD) { bestD = d; best = i } }
            val ahead = pts[(best + 5).coerceAtMost(pts.size - 1)]
            tLat = ahead.lat; tLon = ahead.lon
            val wasOff = (n.offRouteM ?: 0.0) > 100
            _nav.update { it.copy(routeIndex = best, offRouteM = bestD) }
            if (bestD > 100 && !wasOff) { media.speak("Off route"); logEvent("route", null, null, null, "Off route by ${bestD.toInt()} m") }
        }
        if (tLat != null && tLon != null) {
            reg.publish("nav.wp_dist", Geo.distanceM(p.lat, p.lon, tLat, tLon) / 1000, cq, "GPS")
            reg.publish("nav.wp_bearing", PhoneSensors.bearing(p.lat, p.lon, tLat, tLon), cq, "GPS")
        }
    }

    // ---------- trips & navigation ----------
    fun resetTrip(which: Char) = _trip.update { when (which) { 'a' -> it.copy(a = 0.0); 'b' -> it.copy(b = 0.0); else -> it.copy(rally = 0.0, rallyCorrections = 0) } }
    fun adjustRally(deltaKm: Double) = _trip.update { it.copy(rally = (it.rally + deltaKm).coerceAtLeast(0.0), rallyCorrections = it.rallyCorrections + 1) }
    fun setRally(km: Double) = _trip.update { it.copy(rally = km.coerceAtLeast(0.0)) }
    fun markRefuel() { refuelBaseKm = 0.0; fuelUsedL = 0.0 }
    fun setTarget(name: String?, lat: Double?, lon: Double?) = _nav.update { it.copy(targetName = name, targetLat = lat, targetLon = lon) }
    fun setCamp(lat: Double, lon: Double) = _nav.update { it.copy(campLat = lat, campLon = lon) }
    fun setStartHere() { lastFix?.let { f -> _nav.update { it.copy(startLat = f.lat, startLon = f.lon) } } }
    fun setCap(deg: Double?) = _nav.update { it.copy(capHeading = deg) }
    fun loadRoute(r: GpxRoute?, reversed: Boolean = false) = _nav.update { it.copy(route = r, routeIndex = 0, offRouteM = null, reversed = reversed) }
    fun currentFix(): TrackPoint? = lastFix

    // ---------- warnings ----------
    private fun onWarning(e: WarningEvent, speak: Boolean) {
        val name = reg.def(e.sensorId)?.name ?: e.sensorId
        if (speak && _settings.value.announceWarnings) media.speak("${if (e.zone.name == "CRITICAL") "Critical" else "Caution"}: $name ${e.reason}")
        logEvent("warning", e.sensorId, e.zone.name, e.value, "$name ${e.reason}", e.peak)
    }
    private fun onWarningClear(e: WarningEvent) {
        val rid = _rec.value.rideId
        db.insertEvent(rid, RideEvent(e.endMs ?: System.currentTimeMillis(), "warning_end", e.sensorId, e.zone.name, null, e.peak, e.endMs, lastFix?.lat, lastFix?.lon,
            "Lasted ${((e.endMs ?: e.startMs) - e.startMs) / 1000} s, peak ${"%.1f".format(e.peak)}"))
    }

    private fun logEvent(type: String, sensor: String?, zone: String?, value: Double?, detail: String, peak: Double? = null) {
        val related = listOf("speed", "ecu.rpm", "ecu.coolant", "ecu.tps", "ecu.battery_v").mapNotNull { id -> reg.value(id)?.let { "$id=${"%.1f".format(it)}" } }.joinToString(" ")
        db.insertEvent(_rec.value.rideId, RideEvent(System.currentTimeMillis(), type, sensor, zone, value, peak, null, lastFix?.lat, lastFix?.lon, "$detail | $related"))
        if (type == "warning") _rec.value.rideId?.let { id -> db.updateRide(id, ContentValues().apply { put("warnings", (db.ride(id)?.warnings ?: 0) + 1) }) }
    }

    private fun logInterruption(msg: String) {
        logEvent("interruption", null, null, null, msg)
        _rec.value.rideId?.let { id -> db.updateRide(id, ContentValues().apply { put("interruptions", (db.ride(id)?.interruptions ?: 0) + 1) }) }
    }

    fun markPosition(type: String, name: String) { lastFix?.let { db.addWaypoint(name, type, it.lat, it.lon) } }

    // ---------- recording ----------
    fun startRecording() {
        if (_rec.value.rideId != null) return
        val sim = _simulation.value
        val id = db.startRide(System.currentTimeMillis(), sim)
        metrics = RideMetrics()
        fuelUsedL = 0.0
        _rec.value = RecordingState(id, System.currentTimeMillis(), sim)
        ensureService()
    }

    fun stopRecording() {
        val id = _rec.value.rideId ?: return
        finishRide(id)
        _rec.value = RecordingState()
        aboveSpeedSince = 0
    }

    private fun finishRide(id: Long) {
        db.updateRide(id, ContentValues().apply {
            put("end_ms", System.currentTimeMillis()); put("distance_m", metrics.distanceM); put("moving_ms", metrics.movingMs); put("stopped_ms", metrics.stoppedMs)
            put("max_speed", metrics.maxSpeedKmh); put("avg_speed", metrics.avgSpeedKmh); put("elev_gain", metrics.elevGainM); put("elev_loss", metrics.elevLossM)
            put("name", "Ride " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK).format(java.util.Date(_rec.value.startMs.takeIf { it > 0 } ?: System.currentTimeMillis())))
        })
    }

    private suspend fun sampleLoop() {
        var tick = 0L
        while (currentCoroutineContext().isActive) {
            delay(1000); tick++
            val id = _rec.value.rideId ?: continue
            val now = System.currentTimeMillis()
            val values = reg.states.value.values.mapNotNull { s ->
                val q = s.effectiveQuality(now)
                val v = s.reading?.value
                if (v == null || q == Quality.STALE || q == Quality.UNAVAILABLE) null else Triple(s.def.id, v, q.name)
            }
            if (values.isNotEmpty()) runCatching { db.insertSamples(id, now, values) }
            // checkpoint ride totals every 30 s so a crash loses at most 30 s of summary
            if (tick % 30 == 0L) runCatching { db.updateRide(id, ContentValues().apply { put("distance_m", metrics.distanceM); put("moving_ms", metrics.movingMs); put("max_speed", metrics.maxSpeedKmh) }) }
        }
    }

    /** After a crash or power loss, close any ride left open using its last track point time. */
    private fun recoverUnfinishedRides() {
        db.unfinishedRides().forEach { r ->
            val track = db.track(r.id)
            val end = track.lastOrNull()?.t ?: r.startMs
            val m = RideMetrics(); track.forEach { m.addFix(it.t, it.lat, it.lon, null, it.speed, it.alt) }
            db.updateRide(r.id, ContentValues().apply {
                put("end_ms", end); put("notes", (r.notes + " [Recovered after unexpected shutdown]").trim())
                put("distance_m", m.distanceM); put("moving_ms", m.movingMs); put("stopped_ms", m.stoppedMs); put("max_speed", m.maxSpeedKmh)
                put("avg_speed", m.avgSpeedKmh); put("elev_gain", m.elevGainM); put("elev_loss", m.elevLossM)
                put("name", "Ride " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK).format(java.util.Date(r.startMs)))
            })
            db.insertEvent(r.id, RideEvent(end, "recovery", null, null, null, null, null, null, null, "Ride closed automatically after app restart"))
        }
    }

    // ---------- ignition / power ----------
    fun onPowerConnected() {
        _shutdownAt.value = null
        if (_settings.value.autoStartOnPower) { ensureService(); connectAuto() }
    }

    fun onPowerDisconnected() {
        if (!_settings.value.autoStartOnPower) return
        _shutdownAt.value = System.currentTimeMillis() + _settings.value.shutdownDelaySec * 1000L
    }

    fun cancelShutdown() { _shutdownAt.value = null }

    private fun performShutdown() {
        _shutdownAt.value = null
        stopRecording()
        disconnectEcu()
        ctx.stopService(Intent(ctx, RideService::class.java))
    }

    fun ensureService() {
        // A foreground service needs Bluetooth or location permission first; never start it without (avoids a startup crash).
        if (!com.ralsuwaidico.doggyfree.sensors.Permissions.hasBluetooth(ctx) && !com.ralsuwaidico.doggyfree.sensors.Permissions.hasLocation(ctx)) return
        runCatching { ctx.startForegroundService(Intent(ctx, RideService::class.java)) }
    }

    // ---------- backup ----------
    fun backupJson(): String {
        val m = store.allFiles().associate { it.name to it.readText() }
        return store.json.encodeToString(MapSerializer(String.serializer(), String.serializer()), m)
    }

    fun restoreJson(text: String): Int {
        val m = store.json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), text)
        m.forEach { (k, v) -> if (k.endsWith(".json") && !k.contains("/")) store.restore(k, v) }
        return m.size
    }

    companion object {
        @Volatile private var instance: Engine? = null
        fun get(ctx: Context): Engine = instance ?: synchronized(this) { instance ?: Engine(ctx.applicationContext).also { instance = it } }
    }
}
