package com.ralsuwaidico.doggyfree.core

/**
 * Transparent estimation models. Results are always published as ESTIMATED.
 * Torque: calculated engine load (% of peak airflow, from the ECU) × a torque curve built from the
 * vehicle's published peak-torque and peak-power points. Horsepower is derived from that torque × RPM.
 * Throttle position alone is never used.
 */
object Estimators {
    /** Approximate full-load torque at [rpm] from the two published points. */
    fun fullLoadTorque(rpm: Double, v: Vehicle): Double? {
        val tPeak = v.peakTorqueNm ?: return null; val rT = v.peakTorqueRpm ?: return null
        val pPeak = v.peakPowerHp ?: return null; val rP = v.peakPowerRpm ?: return null
        val tAtPowerPeak = pPeak * 7121.0 / rP
        val idle = 1500.0
        return when {
            rpm <= idle -> tPeak * 0.55
            rpm <= rT -> tPeak * (0.55 + 0.45 * (rpm - idle) / (rT - idle))
            rpm <= rP -> tPeak + (tAtPowerPeak - tPeak) * (rpm - rT) / (rP - rT)
            else -> tAtPowerPeak * (1 - 0.25 * ((rpm - rP) / 1500.0).coerceAtMost(1.0))
        }
    }

    fun torque(rpm: Double, loadPct: Double, v: Vehicle): Double? =
        fullLoadTorque(rpm, v)?.let { it * (loadPct / 100.0).coerceIn(0.0, 1.0) }

    /** Mechanical horsepower from torque (Nm) and rpm. */
    fun horsepower(torqueNm: Double, rpm: Double): Double = torqueNm * rpm / 7121.0

    /** Wheel slip in % from front/rear wheel speeds (positive = rear spinning faster). */
    fun slip(front: Double, rear: Double): Double? = if (front < 5) null else (rear - front) / front * 100.0
}
