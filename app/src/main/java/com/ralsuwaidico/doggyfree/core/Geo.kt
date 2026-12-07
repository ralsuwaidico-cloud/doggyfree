package com.ralsuwaidico.doggyfree.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val R = 6_371_000.0
    /** Great-circle distance in metres. */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).let { it * it } + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
        return 2 * R * asin(sqrt(a))
    }
    fun cardinal(deg: Double): String {
        val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return names[(((deg % 360) + 360) % 360 / 45.0 + 0.5).toInt() % 8]
    }
    fun formatLatLon(lat: Double, lon: Double): String =
        "%.5f° %s  %.5f° %s".format(kotlin.math.abs(lat), if (lat >= 0) "N" else "S", kotlin.math.abs(lon), if (lon >= 0) "E" else "W")
}

/**
 * Ride metric accumulator. Pure Kotlin (unit-tested). Feeds the ride.* sensors.
 * Distance is only accumulated from fixes with acceptable accuracy, and jumps are rejected.
 */
class RideMetrics(
    private val movingThresholdKmh: Double = 4.0,
    private val maxAccuracyM: Double = 25.0,
    private val elevHysteresisM: Double = 3.0,
) {
    var distanceM = 0.0; private set
    var movingMs = 0L; private set
    var stoppedMs = 0L; private set
    var maxSpeedKmh = 0.0; private set
    var elevGainM = 0.0; private set
    var elevLossM = 0.0; private set
    var gradientPct: Double? = null; private set

    private var lastLat = Double.NaN; private var lastLon = Double.NaN; private var lastT = 0L; private var hasLast = false
    private var elevRef = Double.NaN
    private var gradDist = 0.0; private var gradElevStart = Double.NaN

    val avgSpeedKmh: Double get() = if (movingMs < 1000) 0.0 else distanceM / 1000.0 / (movingMs / 3_600_000.0)

    fun addFix(timeMs: Long, lat: Double, lon: Double, accuracyM: Double?, speedKmh: Double?, altM: Double?) {
        if (accuracyM != null && accuracyM > maxAccuracyM) { lastT = timeMs; hasLast = true; return }
        if (hasLast) {
            val dt = timeMs - lastT
            if (dt in 1..60_000) {
                val d = if (lastLat.isNaN()) 0.0 else Geo.distanceM(lastLat, lastLon, lat, lon)
                val impliedKmh = d / 1000.0 / (dt / 3_600_000.0)
                val v = speedKmh ?: impliedKmh
                if (impliedKmh < 400) {
                    if (v >= movingThresholdKmh) { movingMs += dt; distanceM += d; gradDist += d } else stoppedMs += dt
                }
                if (v > maxSpeedKmh && v < 400) maxSpeedKmh = v
            }
        }
        if (altM != null) addAltitude(altM)
        lastLat = lat; lastLon = lon; lastT = timeMs; hasLast = true
    }

    private fun addAltitude(alt: Double) {
        if (elevRef.isNaN()) { elevRef = alt; gradElevStart = alt; return }
        val diff = alt - elevRef
        if (diff >= elevHysteresisM) { elevGainM += diff; elevRef = alt }
        else if (diff <= -elevHysteresisM) { elevLossM += -diff; elevRef = alt }
        if (gradDist >= 100) {
            gradientPct = (alt - gradElevStart) / gradDist * 100.0
            gradDist = 0.0; gradElevStart = alt
        }
    }
}
