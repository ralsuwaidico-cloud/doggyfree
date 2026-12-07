package com.ralsuwaidico.doggyfree.dashboard

import kotlinx.serialization.Serializable

@Serializable
enum class WidgetType(val title: String, val needsSensor: Boolean = true) {
    DIGITAL("Digital number"), CIRCULAR("Circular gauge"), HBAR("Horizontal bar"), VBAR("Vertical bar"),
    SPARK("Mini live graph"), MULTI_GRAPH("Multi-sensor graph"), WARNINGS("Warning panel", false),
    COMPASS("Compass / CAP heading", false), TRACK("Track / map", false), MEDIA("Music controls", false),
    BLUETOOTH("Bluetooth status", false), NAV("Navigation shortcut", false), CLOCK("Clock", false),
    TRIP("Trip meter", false),
}

@Serializable
data class Widget(
    val id: String,
    val type: WidgetType,
    val sensorId: String? = null,
    val extraSensors: List<String> = emptyList(),
    /** Width in grid columns (of 4) and height in rows. */
    val w: Int = 2,
    val h: Int = 1,
    val color: Long = 0xFFFF8A00,
    val decimals: Int? = null,
    val scaleMin: Double? = null,
    val scaleMax: Double? = null,
    val visible: Boolean = true,
    val label: String? = null,
    val windowSec: Int = 60,
)

@Serializable
data class DashPage(val name: String, val widgets: List<Widget>)

@Serializable
data class Dashboard(val id: String, val name: String, val pages: List<DashPage>, val builtIn: Boolean = false)

object DefaultDashboards {
    private var n = 0
    private fun w(t: WidgetType, s: String? = null, w: Int = 2, h: Int = 1, extra: List<String> = emptyList(), color: Long = 0xFFFF8A00) =
        Widget("w${n++}", t, s, extra, w, h, color)

    /** Speed prefers the ECU and falls back to GPS (handled by the "speed" virtual sensor in the renderer). */
    val all: List<Dashboard> get() {
        n = 0
        return listOf(
            Dashboard("road", "Road", listOf(
                DashPage("Main", listOf(w(WidgetType.CIRCULAR, "speed", 2, 2), w(WidgetType.CIRCULAR, "ecu.rpm", 2, 2),
                    w(WidgetType.DIGITAL, "ecu.coolant", 1), w(WidgetType.DIGITAL, "ecu.fuel_level", 1), w(WidgetType.DIGITAL, "ecu.battery_v", 1), w(WidgetType.DIGITAL, "calc.range", 1),
                    w(WidgetType.NAV, null, 2), w(WidgetType.MEDIA, null, 2), w(WidgetType.WARNINGS, null, 4))),
                DashPage("Engine", listOf(w(WidgetType.SPARK, "ecu.rpm", 4), w(WidgetType.HBAR, "ecu.tps", 4), w(WidgetType.DIGITAL, "ecu.iat", 2), w(WidgetType.DIGITAL, "ecu.load", 2))),
            ), true),
            Dashboard("desert", "Desert", listOf(DashPage("Main", listOf(
                w(WidgetType.COMPASS, null, 2, 2), w(WidgetType.DIGITAL, "gps.speed", 2, 2),
                w(WidgetType.DIGITAL, "ecu.coolant", 2), w(WidgetType.DIGITAL, "phone.thermal", 2),
                w(WidgetType.DIGITAL, "nav.start_dist", 2), w(WidgetType.DIGITAL, "calc.fuel_to_start", 2),
                w(WidgetType.DIGITAL, "gps.alt", 2), w(WidgetType.DIGITAL, "phone.batt_temp", 2), w(WidgetType.WARNINGS, null, 4)))), true),
            Dashboard("offroad", "Off-road", listOf(DashPage("Main", listOf(
                w(WidgetType.TRACK, null, 4, 2), w(WidgetType.DIGITAL, "gps.speed", 2), w(WidgetType.DIGITAL, "trip.a", 2),
                w(WidgetType.DIGITAL, "phone.pitch", 1), w(WidgetType.DIGITAL, "phone.roll", 1), w(WidgetType.DIGITAL, "ride.gradient", 1), w(WidgetType.DIGITAL, "ecu.coolant", 1)))), true),
            Dashboard("rally", "Rally", listOf(DashPage("Main", listOf(
                w(WidgetType.COMPASS, null, 4, 2), w(WidgetType.TRIP, null, 4, 2), w(WidgetType.DIGITAL, "gps.speed", 2), w(WidgetType.DIGITAL, "nav.wp_dist", 2)))), true),
            Dashboard("touring", "Touring", listOf(DashPage("Main", listOf(
                w(WidgetType.DIGITAL, "speed", 2, 2), w(WidgetType.CLOCK, null, 2), w(WidgetType.DIGITAL, "calc.range", 2),
                w(WidgetType.DIGITAL, "ride.distance", 2), w(WidgetType.DIGITAL, "ride.avg_speed", 2), w(WidgetType.MEDIA, null, 4), w(WidgetType.BLUETOOTH, null, 4)))), true),
            Dashboard("engine", "Engine monitoring", listOf(DashPage("Main", listOf(
                w(WidgetType.CIRCULAR, "ecu.coolant", 2, 2), w(WidgetType.CIRCULAR, "ecu.oil_temp", 2, 2),
                w(WidgetType.MULTI_GRAPH, "ecu.coolant", 4, 2, listOf("ecu.rpm", "speed")),
                w(WidgetType.DIGITAL, "ecu.battery_v", 2), w(WidgetType.DIGITAL, "ecu.ign_timing", 2), w(WidgetType.DIGITAL, "ecu.stft", 2), w(WidgetType.DIGITAL, "ecu.ltft", 2),
                w(WidgetType.DIGITAL, "calc.torque", 2), w(WidgetType.DIGITAL, "calc.hp", 2)))), true),
            Dashboard("navigation", "Navigation", listOf(DashPage("Main", listOf(
                w(WidgetType.TRACK, null, 4, 3), w(WidgetType.DIGITAL, "speed", 2), w(WidgetType.DIGITAL, "nav.wp_dist", 2), w(WidgetType.NAV, null, 4)))), true),
            Dashboard("minimal", "Minimal", listOf(DashPage("Main", listOf(
                w(WidgetType.DIGITAL, "speed", 4, 3), w(WidgetType.DIGITAL, "ecu.coolant", 2), w(WidgetType.DIGITAL, "ecu.fuel_level", 2)))), true),
            Dashboard("custom", "My dashboard", listOf(DashPage("Page 1", listOf(w(WidgetType.DIGITAL, "speed", 2, 2), w(WidgetType.CLOCK, null, 2)))), false),
        )
    }
}
