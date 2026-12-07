package com.ralsuwaidico.doggyfree.core

import com.ralsuwaidico.doggyfree.core.SensorGroup.*
import com.ralsuwaidico.doggyfree.core.SourceKind.*

/**
 * Candidate sensors from the mandate. A sensor listed here is NOT assumed to exist on the bike:
 * it stays "Unavailable" until a source actually reports it (see Device Lab / sensor matrix).
 */
object SensorCatalog {
    private fun n(id: String, name: String, unit: String, g: SensorGroup, s: SourceKind, d: Int = 0, min: Double = 0.0, max: Double = 100.0, stale: Long = 3000, est: Boolean = false, note: String = "") =
        SensorDef(id, name, unit, g, s, DataType.NUMBER, d, min, max, stale, est, note)
    private fun b(id: String, name: String, g: SensorGroup, s: SourceKind, note: String = "") =
        SensorDef(id, name, "", g, s, DataType.BOOLEAN, 0, 0.0, 1.0, 5000, false, note)
    private fun t(id: String, name: String, g: SensorGroup, s: SourceKind, note: String = "") =
        SensorDef(id, name, "", g, s, DataType.TEXT, 0, 0.0, 1.0, 10000, false, note)

    val all: List<SensorDef> = listOf(
        // Engine (standard OBD where the bike supports the PID)
        n("ecu.rpm", "Engine RPM", "rpm", ENGINE, ECU, 0, 0.0, 11000.0),
        n("ecu.speed", "Motorcycle speed", "km/h", ENGINE, ECU, 0, 0.0, 220.0),
        n("ecu.load", "Engine load", "%", ENGINE, ECU, 0),
        n("ecu.tps", "Throttle position", "%", ENGINE, ECU, 0),
        n("ecu.app", "Accelerator position", "%", ENGINE, ECU, 0),
        n("ecu.coolant", "Coolant temperature", "°C", ENGINE, ECU, 0, 0.0, 130.0),
        n("ecu.oil_temp", "Engine oil temperature", "°C", ENGINE, ECU, 0, 0.0, 150.0),
        n("ecu.oil_press", "Engine oil pressure", "kPa", ENGINE, ECU, 0, 0.0, 700.0, note = "No standard OBD PID; manufacturer-specific only"),
        n("ecu.iat", "Intake air temperature", "°C", ENGINE, ECU, 0, -10.0, 80.0),
        n("ecu.map", "Intake manifold pressure", "kPa", ENGINE, ECU, 0, 0.0, 255.0),
        n("ecu.baro", "Atmospheric pressure", "kPa", ENGINE, ECU, 0, 60.0, 110.0),
        n("ecu.maf", "Mass air flow", "g/s", ENGINE, ECU, 1, 0.0, 60.0),
        n("ecu.fuel_press", "Fuel pressure", "kPa", ENGINE, ECU, 0, 0.0, 765.0),
        n("ecu.inj_timing", "Fuel injection timing", "°", ENGINE, ECU, 1, -210.0, 302.0),
        n("ecu.ign_timing", "Ignition timing advance", "°", ENGINE, ECU, 1, -64.0, 64.0),
        n("ecu.o2_v", "Oxygen sensor (bank 1, sensor 1)", "V", ENGINE, ECU, 2, 0.0, 1.275),
        n("ecu.lambda", "Air-fuel equivalence (λ)", "λ", ENGINE, ECU, 3, 0.5, 1.5),
        n("ecu.afr", "Air-to-fuel ratio", ":1", ENGINE, ECU, 1, 8.0, 20.0, note = "λ × 14.7 (petrol)"),
        n("ecu.stft", "Short-term fuel trim", "%", ENGINE, ECU, 1, -25.0, 25.0),
        n("ecu.ltft", "Long-term fuel trim", "%", ENGINE, ECU, 1, -25.0, 25.0),
        n("ecu.runtime", "Engine runtime (since start)", "s", ENGINE, ECU, 0, 0.0, 36000.0, stale = 10000),
        b("ecu.fan", "Radiator fan", ENGINE, ECU, "Manufacturer-specific"),
        n("calc.torque", "Estimated torque", "Nm", ENGINE, CALC, 0, 0.0, 80.0, est = true, note = "Estimate only: ECU engine load × approximate curve from published peak figures (70 Nm/6,500 rpm, 80 hp/9,250 rpm). Not a dyno measurement; crankshaft basis, ignores heat, altitude and wear. Use for trends."),
        n("calc.hp", "Estimated horsepower", "hp", ENGINE, CALC, 0, 0.0, 90.0, est = true, note = "Estimate only: estimated torque × RPM; never from throttle alone. Crankshaft basis, so rear-wheel power is lower. Use for trends, not absolute values."),
        n("ecu.gear", "Gear position", "", ENGINE, ECU, 0, 0.0, 6.0, note = "Manufacturer-specific"),
        b("ecu.neutral", "Neutral", ENGINE, ECU, "Manufacturer-specific"),
        b("ecu.clutch", "Clutch", ENGINE, ECU, "Manufacturer-specific"),
        b("ecu.sidestand", "Side stand", ENGINE, ECU, "Manufacturer-specific"),
        b("ecu.quickshifter", "Quickshifter", ENGINE, ECU, "Manufacturer-specific"),

        // Fuel & electrical
        n("ecu.fuel_level", "Fuel level", "%", FUEL_ELECTRICAL, ECU, 0),
        n("calc.fuel_remaining", "Fuel remaining", "L", FUEL_ELECTRICAL, CALC, 1, 0.0, 18.0),
        n("calc.fuel_rate", "Fuel consumption", "L/h", FUEL_ELECTRICAL, CALC, 2, 0.0, 15.0, est = true),
        n("calc.economy_inst", "Instant fuel economy", "km/L", FUEL_ELECTRICAL, CALC, 1, 0.0, 50.0, est = true),
        n("calc.economy_avg", "Average fuel economy", "km/L", FUEL_ELECTRICAL, CALC, 1, 0.0, 50.0, est = true),
        n("calc.range", "Estimated remaining range", "km", FUEL_ELECTRICAL, CALC, 0, 0.0, 500.0, est = true),
        n("calc.fuel_to_dest", "Fuel needed to destination", "L", FUEL_ELECTRICAL, CALC, 1, 0.0, 18.0, est = true),
        n("calc.fuel_to_start", "Fuel needed to return to start", "L", FUEL_ELECTRICAL, CALC, 1, 0.0, 18.0, est = true),
        n("calc.fuel_used", "Fuel used this ride", "L", FUEL_ELECTRICAL, CALC, 2, 0.0, 18.0, est = true),
        n("calc.dist_refuel", "Distance since refuelling", "km", FUEL_ELECTRICAL, CALC, 1, 0.0, 500.0),
        n("ecu.battery_v", "Battery / module voltage", "V", FUEL_ELECTRICAL, ECU, 2, 10.0, 16.0, note = "ELM327 ATRV reading at the diagnostic connector"),
        n("ecu.charge_v", "Charging voltage (engine running)", "V", FUEL_ELECTRICAL, CALC, 2, 10.0, 16.0),
        b("ecu.headlight", "Headlight", FUEL_ELECTRICAL, ECU, "Manufacturer-specific"),
        b("ecu.indicator", "Indicators", FUEL_ELECTRICAL, ECU, "Manufacturer-specific"),
        b("ecu.brakelight", "Brake light", FUEL_ELECTRICAL, ECU, "Manufacturer-specific"),

        // Motorcycle electronics (manufacturer-specific; no verified read-only protocol yet)
        t("ecu.ride_mode", "Riding mode", ELECTRONICS, ECU, "Manufacturer-specific"),
        t("ecu.abs", "ABS status", ELECTRONICS, ECU, "Manufacturer-specific"),
        n("ecu.tc_level", "Traction control level", "", ELECTRONICS, ECU, 0, 0.0, 8.0, note = "Manufacturer-specific"),
        b("ecu.tc_active", "Traction control intervention", ELECTRONICS, ECU, "Manufacturer-specific"),
        n("ecu.eb", "Engine braking setting", "", ELECTRONICS, ECU, 0, 0.0, 3.0, note = "Manufacturer-specific"),
        n("ecu.map_sel", "Engine map", "", ELECTRONICS, ECU, 0, 0.0, 4.0, note = "Manufacturer-specific"),
        b("ecu.cruise", "Cruise control", ELECTRONICS, ECU, "Manufacturer-specific"),
        n("ecu.wheel_f", "Front wheel speed", "km/h", ELECTRONICS, ECU, 0, 0.0, 220.0, note = "Manufacturer-specific"),
        n("ecu.wheel_r", "Rear wheel speed", "km/h", ELECTRONICS, ECU, 0, 0.0, 220.0, note = "Manufacturer-specific"),
        n("calc.slip", "Estimated wheel slip", "%", ELECTRONICS, CALC, 1, -20.0, 50.0, est = true),
        n("ecu.dtc_count", "Stored fault codes", "", ELECTRONICS, ECU, 0, 0.0, 20.0, stale = 120_000),
        b("ecu.mil", "Check-engine (MIL) lamp", ELECTRONICS, ECU),
        n("ecu.dist_mil", "Distance with MIL on", "km", ELECTRONICS, ECU, 0, 0.0, 10000.0, stale = 120_000),
        n("ecu.dist_clear", "Distance since codes cleared", "km", ELECTRONICS, ECU, 0, 0.0, 65535.0, stale = 120_000),

        // Samsung internal sensors
        n("gps.speed", "GPS speed", "km/h", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 220.0, stale = 4000),
        n("gps.lat", "Latitude", "°", SensorGroup.PHONE, SourceKind.PHONE, 6, -90.0, 90.0, stale = 4000),
        n("gps.lon", "Longitude", "°", SensorGroup.PHONE, SourceKind.PHONE, 6, -180.0, 180.0, stale = 4000),
        n("gps.accuracy", "GPS accuracy", "m", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 50.0, stale = 4000),
        n("gps.sats", "Satellites used in fix", "", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 40.0, stale = 5000),
        n("gps.heading", "GPS heading (course)", "°", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 360.0, stale = 4000),
        n("phone.compass", "Compass heading", "°", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 360.0),
        n("gps.alt", "GPS altitude", "m", SensorGroup.PHONE, SourceKind.PHONE, 0, -100.0, 3000.0, stale = 4000),
        n("phone.baro", "Barometric pressure", "hPa", SensorGroup.PHONE, SourceKind.PHONE, 1, 700.0, 1100.0),
        n("phone.baro_alt", "Barometric altitude", "m", SensorGroup.PHONE, SourceKind.PHONE, 0, -100.0, 3000.0),
        n("phone.accel", "Acceleration (magnitude)", "m/s²", SensorGroup.PHONE, SourceKind.PHONE, 2, 0.0, 30.0),
        n("phone.gyro", "Rotation rate", "°/s", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 360.0),
        n("phone.mag", "Magnetic field", "µT", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 100.0),
        n("phone.pitch", "Estimated pitch", "°", SensorGroup.PHONE, SourceKind.PHONE, 0, -45.0, 45.0, est = true, note = "Depends on phone mount calibration"),
        n("phone.roll", "Estimated roll", "°", SensorGroup.PHONE, SourceKind.PHONE, 0, -60.0, 60.0, est = true, note = "Depends on phone mount calibration"),
        n("phone.lean", "Estimated lean angle", "°", SensorGroup.PHONE, SourceKind.PHONE, 0, -60.0, 60.0, est = true, note = "Fused gyro/accel estimate; not a calibrated IMU"),
        n("phone.long_g", "Longitudinal acceleration", "g", SensorGroup.PHONE, SourceKind.PHONE, 2, -1.5, 1.5),
        n("phone.g_total", "G-force", "g", SensorGroup.PHONE, SourceKind.PHONE, 2, 0.0, 3.0),
        n("phone.vibration", "Vibration (RMS)", "m/s²", SensorGroup.PHONE, SourceKind.PHONE, 2, 0.0, 10.0),
        n("phone.light", "Ambient light", "lx", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 100000.0),
        n("phone.battery", "Phone battery", "%", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 100.0, stale = 120_000),
        b("phone.charging", "Phone charging", SensorGroup.PHONE, SourceKind.PHONE),
        n("phone.batt_temp", "Phone battery temperature", "°C", SensorGroup.PHONE, SourceKind.PHONE, 1, 0.0, 60.0, stale = 120_000),
        n("phone.thermal", "Phone thermal status", "", SensorGroup.PHONE, SourceKind.PHONE, 0, 0.0, 6.0, stale = 120_000, note = "0 none · 1 light · 2 moderate · 3 severe · 4 critical · 5 emergency · 6 shutdown"),

        // External sensors (populated by BLE drivers)
        n("ext.tpms_f_p", "Front tyre pressure", "bar", SensorGroup.EXTERNAL, SourceKind.EXTERNAL, 2, 0.0, 4.0, stale = 120_000),
        n("ext.tpms_r_p", "Rear tyre pressure", "bar", SensorGroup.EXTERNAL, SourceKind.EXTERNAL, 2, 0.0, 4.0, stale = 120_000),
        n("ext.tpms_f_t", "Front tyre temperature", "°C", SensorGroup.EXTERNAL, SourceKind.EXTERNAL, 0, 0.0, 100.0, stale = 120_000),
        n("ext.tpms_r_t", "Rear tyre temperature", "°C", SensorGroup.EXTERNAL, SourceKind.EXTERNAL, 0, 0.0, 100.0, stale = 120_000),
        n("ext.hr", "Heart rate", "bpm", SensorGroup.EXTERNAL, SourceKind.EXTERNAL, 0, 40.0, 200.0, stale = 6000),
        n("ext.temp", "External temperature", "°C", SensorGroup.EXTERNAL, SourceKind.EXTERNAL, 1, -10.0, 70.0, stale = 60_000),

        // Ride metrics
        n("speed", "Speed (ECU, else GPS)", "km/h", RIDE, CALC, 0, 0.0, 220.0, stale = 4000, note = "Motorcycle speed when the ECU reports it, otherwise GPS speed"),
        n("ride.distance", "Ride distance", "km", RIDE, CALC, 1, 0.0, 1000.0, stale = 60_000),
        n("ride.moving_time", "Moving time", "min", RIDE, CALC, 0, 0.0, 600.0, stale = 60_000),
        n("ride.stopped_time", "Stopped time", "min", RIDE, CALC, 0, 0.0, 600.0, stale = 60_000),
        n("ride.avg_speed", "Average speed", "km/h", RIDE, CALC, 0, 0.0, 200.0, stale = 60_000),
        n("ride.max_speed", "Maximum speed", "km/h", RIDE, CALC, 0, 0.0, 220.0, stale = 60_000),
        n("ride.elev_gain", "Elevation gain", "m", RIDE, CALC, 0, 0.0, 5000.0, stale = 60_000),
        n("ride.elev_loss", "Elevation loss", "m", RIDE, CALC, 0, 0.0, 5000.0, stale = 60_000),
        n("ride.gradient", "Estimated gradient", "%", RIDE, CALC, 1, -30.0, 30.0, est = true),
        n("trip.a", "Trip A", "km", RIDE, CALC, 2, 0.0, 1000.0, stale = 600_000),
        n("trip.b", "Trip B", "km", RIDE, CALC, 2, 0.0, 1000.0, stale = 600_000),
        n("trip.rally", "Rally trip", "km", RIDE, CALC, 2, 0.0, 1000.0, stale = 600_000),
        n("nav.wp_dist", "Distance to waypoint", "km", RIDE, CALC, 2, 0.0, 500.0, stale = 10_000),
        n("nav.wp_bearing", "Bearing to waypoint", "°", RIDE, CALC, 0, 0.0, 360.0, stale = 10_000),
        n("nav.start_dist", "Distance to start", "km", RIDE, CALC, 2, 0.0, 500.0, stale = 10_000),
    )

    /** Sensors that a live graph can chart (every numeric one). */
    val numeric: List<SensorDef> get() = all.filter { it.type == DataType.NUMBER }
}
