package com.ralsuwaidico.doggyfree.dashboard

import kotlinx.serialization.Serializable

@Serializable
enum class TileStyle { VALUE, VALUE_BAR }

/** Main Ride dashboard configuration for one orientation. */
@Serializable
data class RideLayout(
    val tiles: List<String> = DEFAULT_TILES,
    val showMap: Boolean = true,
    val showGraph: Boolean = true,
    /** Share of the upper area given to the navigation panel (0.25–0.75). */
    val mapWeight: Float = 0.5f,
    val presetId: String = "p2",
    val windowSec: Int = 300,
    val tileStyle: TileStyle = TileStyle.VALUE_BAR,
) {
    companion object {
        val DEFAULT_TILES = listOf("speed", "ecu.rpm", "ecu.tps", "calc.hp", "ecu.coolant", "ecu.battery_v", "ecu.fuel_level", "trip.a")
    }
}

@Serializable
data class RideLayouts(
    val portrait: RideLayout = RideLayout(),
    val landscape: RideLayout = RideLayout(mapWeight = 0.42f),
)

/** Compact labels for tiles and legends (never truncated). */
object ShortNames {
    private val map = mapOf(
        "speed" to "SPEED", "ecu.speed" to "BIKE SPD", "gps.speed" to "GPS SPD", "ecu.rpm" to "RPM", "ecu.tps" to "THROTTLE", "ecu.app" to "GRIP",
        "calc.hp" to "POWER EST.", "calc.torque" to "TORQUE EST.", "ecu.coolant" to "COOLANT", "ecu.oil_temp" to "OIL TEMP", "ecu.iat" to "INTAKE",
        "ecu.battery_v" to "BATTERY", "ecu.charge_v" to "CHARGING", "ecu.fuel_level" to "FUEL", "calc.fuel_remaining" to "FUEL LEFT",
        "calc.range" to "RANGE", "calc.fuel_rate" to "FUEL RATE", "calc.economy_inst" to "ECONOMY", "calc.economy_avg" to "AVG ECON.",
        "trip.a" to "TRIP", "trip.b" to "TRIP B", "trip.rally" to "RALLY", "ecu.load" to "LOAD", "ecu.map" to "MAP", "ecu.baro" to "BARO",
        "ecu.ign_timing" to "TIMING", "ecu.stft" to "STFT", "ecu.ltft" to "LTFT", "ecu.afr" to "AFR", "ecu.lambda" to "LAMBDA", "ecu.maf" to "MAF",
        "gps.alt" to "ALTITUDE", "gps.heading" to "COURSE", "phone.compass" to "HEADING", "phone.lean" to "LEAN EST.", "phone.pitch" to "PITCH EST.",
        "phone.roll" to "ROLL EST.", "phone.g_total" to "G-FORCE", "phone.long_g" to "ACCEL G", "phone.battery" to "PHONE BATT", "phone.batt_temp" to "PHONE TEMP",
        "phone.thermal" to "PHONE HEAT", "ext.hr" to "HEART", "ride.distance" to "RIDE DIST", "ride.avg_speed" to "AVG SPD", "ride.max_speed" to "MAX SPD",
        "ride.moving_time" to "MOVING", "ride.elev_gain" to "CLIMB", "ride.gradient" to "GRADIENT", "nav.wp_dist" to "WAYPOINT", "nav.wp_bearing" to "BEARING", "calc.fuel_to_dest" to "FUEL DEST", "calc.slip" to "SLIP EST.", "nav.start_dist" to "TO START",
        "calc.fuel_to_start" to "FUEL HOME", "ecu.dtc_count" to "FAULTS", "gps.accuracy" to "GPS ACC.", "gps.sats" to "SATS", "phone.baro" to "PRESSURE",
        "ecu.runtime" to "RUNTIME", "calc.dist_refuel" to "SINCE FUEL", "ext.tpms_f_p" to "FRONT TYRE", "ext.tpms_r_p" to "REAR TYRE",
    )
    fun of(id: String, fullName: String): String = map[id] ?: fullName.uppercase().replace("ESTIMATED ", "").replace("ENGINE ", "").take(12)
}
