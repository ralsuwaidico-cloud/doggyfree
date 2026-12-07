package com.ralsuwaidico.doggyfree.sensors

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorRegistry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Samsung S24 internal sensors → registry. Polling rate is reduced automatically under thermal stress.
 */
class PhoneSensors(private val ctx: Context, private val reg: SensorRegistry) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val src = "Samsung S24"
    private var running = false
    private var throttled = false

    /** Mount calibration: roll/pitch offsets captured when the bike is upright on level ground. */
    var rollOffset = 0.0
    var pitchOffset = 0.0
    private var lastRoll = 0.0
    private var lastPitch = 0.0
    private val rot = FloatArray(9)
    private val ori = FloatArray(3)
    private var vibAcc = 0.0
    private var vibN = 0
    private var lastPublish = HashMap<String, Long>()

    @Volatile var lastLocation: Location? = null; private set
    var onLocation: ((Location) -> Unit)? = null

    /**
     * Battery and thermal status are event-driven: Android only reports them when they change.
     * A heartbeat re-reads them every 30 s while the source is running, so an unchanged valid value
     * stays "Live"; it only becomes "Stale" if this source actually stops.
     */
    private val heartbeat = object : Runnable {
        override fun run() {
            if (!running) return
            reg.publish("phone.thermal", pm.currentThermalStatus.toDouble(), Quality.LIVE, src)
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { batteryRx.onReceive(ctx, it) }
            main.postDelayed(this, 30_000)
        }
    }

    fun start() {
        if (running) return
        running = true
        main.postDelayed(heartbeat, 30_000)
        registerSensors()
        ctx.registerReceiver(batteryRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        pm.addThermalStatusListener(ctx.mainExecutor, thermal)
        reg.publish("phone.thermal", pm.currentThermalStatus.toDouble(), Quality.LIVE, src)
        startLocation()
    }

    fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(heartbeat)
        sm.unregisterListener(this)
        runCatching { ctx.unregisterReceiver(batteryRx) }
        runCatching { pm.removeThermalStatusListener(thermal) }
        runCatching { lm.removeUpdates(locListener) }
        runCatching { lm.unregisterGnssStatusCallback(gnss) }
    }

    fun calibrateLevel() { rollOffset = lastRoll; pitchOffset = lastPitch }

    private fun registerSensors() {
        sm.unregisterListener(this)
        val rate = if (throttled) SensorManager.SENSOR_DELAY_NORMAL else SensorManager.SENSOR_DELAY_GAME
        listOf(Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_PRESSURE, Sensor.TYPE_LIGHT)
            .forEach { t -> sm.getDefaultSensor(t)?.let { sm.registerListener(this, it, rate) } }
    }

    private val thermal = PowerManager.OnThermalStatusChangedListener { status ->
        reg.publish("phone.thermal", status.toDouble(), Quality.LIVE, src)
        val shouldThrottle = status >= PowerManager.THERMAL_STATUS_MODERATE
        if (shouldThrottle != throttled) { throttled = shouldThrottle; if (running) registerSensors() }
    }

    val isThermallyThrottled get() = throttled

    private val batteryRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0) reg.publish("phone.battery", level * 100.0 / scale, Quality.LIVE, src)
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            reg.publish("phone.charging", if (plugged) 1.0 else 0.0, Quality.LIVE, src)
            val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (t != Int.MIN_VALUE) reg.publish("phone.batt_temp", t / 10.0, Quality.LIVE, src)
        }
    }

    private fun throttle(id: String, minIntervalMs: Long): Boolean {
        val now = System.currentTimeMillis()
        val last = lastPublish[id] ?: 0
        if (now - last < minIntervalMs) return false
        lastPublish[id] = now
        return true
    }

    override fun onSensorChanged(e: SensorEvent) {
        val every = if (throttled) 500L else 100L
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                SensorManager.getOrientation(rot, ori)
                val az = (Math.toDegrees(ori[0].toDouble()) + 360) % 360
                lastPitch = Math.toDegrees(ori[1].toDouble())
                lastRoll = Math.toDegrees(ori[2].toDouble())
                if (throttle("ori", every)) {
                    reg.publish("phone.compass", az, Quality.LIVE, src)
                    reg.publish("phone.pitch", lastPitch - pitchOffset, Quality.ESTIMATED, src)
                    reg.publish("phone.roll", lastRoll - rollOffset, Quality.ESTIMATED, src)
                    reg.publish("phone.lean", lastRoll - rollOffset, Quality.ESTIMATED, src)
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val (x, y, z) = Triple(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
                val mag = sqrt(x * x + y * y + z * z)
                vibAcc += mag * mag; vibN++
                if (throttle("lin", every)) {
                    reg.publish("phone.accel", mag, Quality.LIVE, src)
                    // Longitudinal = along the phone's Y axis (portrait mount, top facing forward).
                    reg.publish("phone.long_g", y / SensorManager.GRAVITY_EARTH, Quality.ESTIMATED, src)
                    reg.publish("phone.vibration", sqrt(vibAcc / vibN), Quality.LIVE, src)
                    vibAcc = 0.0; vibN = 0
                }
            }
            Sensor.TYPE_ACCELEROMETER -> if (throttle("acc", every)) {
                val (x, y, z) = Triple(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
                reg.publish("phone.g_total", sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH, Quality.LIVE, src)
            }
            Sensor.TYPE_GYROSCOPE -> if (throttle("gyro", every)) {
                val m = sqrt(e.values.sumOf { (it * it).toDouble() })
                reg.publish("phone.gyro", Math.toDegrees(m), Quality.LIVE, src)
            }
            Sensor.TYPE_MAGNETIC_FIELD -> if (throttle("mag", 500)) {
                reg.publish("phone.mag", sqrt(e.values.sumOf { (it * it).toDouble() }), Quality.LIVE, src)
            }
            Sensor.TYPE_PRESSURE -> if (throttle("baro", 500)) {
                val hpa = e.values[0].toDouble()
                reg.publish("phone.baro", hpa, Quality.LIVE, src)
                reg.publish("phone.baro_alt", SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, hpa.toFloat()).toDouble(), Quality.ESTIMATED, src)
            }
            Sensor.TYPE_LIGHT -> if (throttle("light", 1000)) reg.publish("phone.light", e.values[0].toDouble(), Quality.LIVE, src)
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private val locListener = LocationListener { loc ->
        lastLocation = loc
        reg.publish("gps.lat", loc.latitude, Quality.LIVE, src)
        reg.publish("gps.lon", loc.longitude, Quality.LIVE, src)
        if (loc.hasAccuracy()) reg.publish("gps.accuracy", loc.accuracy.toDouble(), Quality.LIVE, src)
        if (loc.hasSpeed()) reg.publish("gps.speed", loc.speed * 3.6, Quality.LIVE, src)
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 1.5f) reg.publish("gps.heading", loc.bearing.toDouble(), Quality.LIVE, src)
        if (loc.hasAltitude()) reg.publish("gps.alt", loc.altitude, Quality.LIVE, src)
        onLocation?.invoke(loc)
    }

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
            reg.publish("gps.sats", used.toDouble(), Quality.LIVE, src)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!Permissions.hasLocation(ctx)) return
        runCatching {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
            lm.registerGnssStatusCallback(gnss, main)
        }
    }

    /** Call after the user grants location permission. */
    fun onPermissionsChanged() { if (running) startLocation() }

    companion object {
        /** Simple bearing helper (degrees, 0..360). */
        fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2); val dl = Math.toRadians(lon2 - lon1)
            val y = kotlin.math.sin(dl) * kotlin.math.cos(p2)
            val x = kotlin.math.cos(p1) * kotlin.math.sin(p2) - kotlin.math.sin(p1) * kotlin.math.cos(p2) * kotlin.math.cos(dl)
            return (Math.toDegrees(atan2(y, x)) + 360) % 360
        }
        fun angleDiff(a: Double, b: Double): Double { val d = abs(a - b) % 360; return if (d > 180) 360 - d else d }
    }
}
