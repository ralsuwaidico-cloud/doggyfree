package com.ralsuwaidico.doggyfree.core

import kotlinx.serialization.Serializable

@Serializable
enum class Appearance(val title: String) { AUTO("Automatic"), DAY("Daylight (high contrast)"), NIGHT("Night"), RED("Red night") }

@Serializable
data class Settings(
    val appearance: Appearance = Appearance.AUTO,
    val autoStartOnPower: Boolean = true,
    val autoRecord: Boolean = true,
    val autoRecordSpeedKmh: Double = 10.0,
    val shutdownDelaySec: Int = 90,
    val announceWarnings: Boolean = true,
    val warningVolume: Float = 1.0f,
    /** Editing and complex screens are locked above this speed. */
    val motionLockKmh: Double = 8.0,
    val keepScreenOn: Boolean = true,
    val lastDashboardId: String = "road",
    val lastSection: String = "home",
    val burnInShift: Boolean = true,
    val crashDetection: Boolean = false,
    val emergencyContactName: String = "",
    val emergencyContactPhone: String = "",
    val inactivityMinutes: Int = 0,
    val setupDone: Boolean = false,
    /** Show an OpenStreetMap-based map behind the track (needs internet once per area; cached for offline use). */
    val mapBackground: Boolean = true,
    /** Days of Bluetooth/diagnostic events to keep. */
    val diagRetentionDays: Int = 30,
)

/** Vehicle profile. Specs marked as published are from Aprilia's public spec sheet and editable; nothing here is a verified safety limit. */
@Serializable
data class Vehicle(
    val id: String,
    val make: String,
    val model: String,
    val year: Int? = null,
    val vin: String = "",
    val odometerKm: Double? = null,
    val odometerSetMs: Long = 0,
    val engineHours: Double = 0.0,
    val tankLitres: Double? = null,
    val peakTorqueNm: Double? = null,
    val peakTorqueRpm: Double? = null,
    val peakPowerHp: Double? = null,
    val peakPowerRpm: Double? = null,
    val specSource: String = "",
    val ecuNotes: String = "",
)

@Serializable
data class ServiceItem(
    val id: String,
    val name: String,
    val everyKm: Double? = null,
    val everyMonths: Int? = null,
    val everyEngineHours: Double? = null,
    val lastDoneKm: Double? = null,
    val lastDoneMs: Long? = null,
    val lastDoneHours: Double? = null,
    val intervalSource: String = "Not set — enter from your owner's manual",
)

@Serializable
data class ServiceRecord(val id: String, val vehicleId: String, val timeMs: Long, val odometerKm: Double?, val item: String, val notes: String, val cost: String = "")

@Serializable
data class Garage(
    val vehicles: List<Vehicle>,
    val activeId: String,
    val items: Map<String, List<ServiceItem>> = emptyMap(),
    val records: List<ServiceRecord> = emptyList(),
) {
    val active: Vehicle get() = vehicles.first { it.id == activeId }

    companion object {
        fun default(): Garage {
            val t = Vehicle(
                id = "tuareg660", make = "Aprilia", model = "Tuareg 660",
                tankLitres = 18.0, peakTorqueNm = 70.0, peakTorqueRpm = 6500.0, peakPowerHp = 80.0, peakPowerRpm = 9250.0,
                specSource = "Aprilia published specification (please confirm against your owner's manual)",
                ecuNotes = "Euro 5 model. Aprilia diagnostic connector under the seat; an adapter cable to 16-pin OBD2 is needed for ELM327. " +
                    "Expected protocol ISO 15765-4 CAN — not yet verified on your bike; the Device Lab will confirm.",
            )
            // Item names only: intervals stay empty until entered from the owner's manual (no invented schedules).
            val names = listOf("Engine oil", "Oil filter", "Air filter", "Chain clean & lube", "Chain & sprockets", "Front tyre", "Rear tyre",
                "Brake pads", "Brake fluid", "Battery", "Coolant", "Spark plugs", "Valve clearance")
            return Garage(listOf(t), t.id, mapOf(t.id to names.mapIndexed { i, n -> ServiceItem("s$i", n) }))
        }
    }
}
