package com.ralsuwaidico.doggyfree.warnings

import kotlinx.serialization.Serializable

enum class Zone { NORMAL, CAUTION, CRITICAL }

@Serializable
enum class LimitOrigin(val title: String) {
    USER("Your informational limit"),
    MANUFACTURER("Manufacturer specification (verified)"),
}

/** Thresholds for one sensor. Every value is optional. */
@Serializable
data class Limits(
    val sensorId: String,
    val enabled: Boolean = true,
    val upperWarn: Double? = null,
    val upperCrit: Double? = null,
    val lowerWarn: Double? = null,
    val lowerCrit: Double? = null,
    /** Max allowed rate of change, units per second (absolute). */
    val rateWarnPerS: Double? = null,
    val persistMs: Long = 2_000,
    val hysteresis: Double = 0.0,
    val cooldownMs: Long = 60_000,
    val announce: Boolean = true,
    val origin: LimitOrigin = LimitOrigin.USER,
    val source: String = "",
)

data class WarningEvent(
    val sensorId: String,
    val zone: Zone,
    val reason: String,
    val startMs: Long,
    var endMs: Long? = null,
    val value: Double,
    var peak: Double,
)

/**
 * Evaluates readings against limits with persistence (must stay out of range for persistMs),
 * hysteresis (must come back inside by `hysteresis` to clear), and cooldown between announcements.
 * Pure Kotlin, no Android dependencies, unit-tested.
 */
class WarningEngine {
    private val limits = HashMap<String, Limits>()
    private val pendingSince = HashMap<String, Pair<Zone, Long>>()
    private val active = HashMap<String, WarningEvent>()
    private val lastAnnounce = HashMap<String, Long>()
    private val lastValue = HashMap<String, Pair<Long, Double>>()

    var onRaise: ((WarningEvent, Boolean) -> Unit)? = null
    var onClear: ((WarningEvent) -> Unit)? = null

    fun setLimits(l: Limits) { limits[l.sensorId] = l }
    fun removeLimits(id: String) { limits.remove(id); active.remove(id); pendingSince.remove(id) }
    fun limits(id: String): Limits? = limits[id]
    fun allLimits(): List<Limits> = limits.values.toList()
    fun active(): List<WarningEvent> = active.values.toList()

    fun zoneOf(l: Limits, v: Double): Pair<Zone, String> {
        if (l.upperCrit != null && v >= l.upperCrit) return Zone.CRITICAL to "above critical ${l.upperCrit}"
        if (l.lowerCrit != null && v <= l.lowerCrit) return Zone.CRITICAL to "below critical ${l.lowerCrit}"
        if (l.upperWarn != null && v >= l.upperWarn) return Zone.CAUTION to "above ${l.upperWarn}"
        if (l.lowerWarn != null && v <= l.lowerWarn) return Zone.CAUTION to "below ${l.lowerWarn}"
        return Zone.NORMAL to ""
    }

    /** True when v is back inside the band by at least the hysteresis margin. */
    private fun clearedWithHysteresis(l: Limits, v: Double): Boolean {
        val h = l.hysteresis
        val upper = l.upperWarn ?: l.upperCrit
        val lower = l.lowerWarn ?: l.lowerCrit
        if (upper != null && v > upper - h) return false
        if (lower != null && v < lower + h) return false
        return true
    }

    fun evaluate(id: String, v: Double, now: Long) {
        val l = limits[id] ?: return
        if (!l.enabled) return
        var (zone, reason) = zoneOf(l, v)

        val prev = lastValue[id]
        lastValue[id] = now to v
        if (zone == Zone.NORMAL && l.rateWarnPerS != null && prev != null && now > prev.first) {
            val rate = (v - prev.second) / ((now - prev.first) / 1000.0)
            if (kotlin.math.abs(rate) >= l.rateWarnPerS) { zone = Zone.CAUTION; reason = "changing %.1f/s".format(rate) }
        }

        val cur = active[id]
        if (cur != null) {
            cur.peak = if (cur.reason.startsWith("below")) minOf(cur.peak, v) else maxOf(cur.peak, v)
            if (zone == Zone.NORMAL) {
                if (clearedWithHysteresis(l, v) || l.rateWarnPerS != null && l.upperWarn == null && l.lowerWarn == null) {
                    cur.endMs = now; active.remove(id); pendingSince.remove(id); onClear?.invoke(cur)
                }
                return
            }
            if (zone.ordinal > cur.zone.ordinal) {
                val up = cur.copy(zone = zone, reason = reason); up.endMs = null
                active[id] = up; announce(id, up, l, now)
            }
            return
        }

        if (zone == Zone.NORMAL) { pendingSince.remove(id); return }
        val p = pendingSince[id]
        if (p == null || p.first != zone) { pendingSince[id] = zone to now; if (l.persistMs > 0) return }
        val since = pendingSince[id]!!.second
        if (now - since >= l.persistMs) {
            val ev = WarningEvent(id, zone, reason, since, null, v, v)
            active[id] = ev
            announce(id, ev, l, now)
        }
    }

    private fun announce(id: String, ev: WarningEvent, l: Limits, now: Long) {
        val last = lastAnnounce[id] ?: Long.MIN_VALUE / 2
        val speak = l.announce && now - last >= l.cooldownMs
        if (speak) lastAnnounce[id] = now
        onRaise?.invoke(ev, speak)
    }
}
