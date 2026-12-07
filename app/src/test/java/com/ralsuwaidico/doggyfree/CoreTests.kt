package com.ralsuwaidico.doggyfree

import com.ralsuwaidico.doggyfree.bluetooth.HeartRateDriver
import com.ralsuwaidico.doggyfree.core.*
import com.ralsuwaidico.doggyfree.dashboard.DefaultDashboards
import com.ralsuwaidico.doggyfree.ecu.CommandGuard
import com.ralsuwaidico.doggyfree.ecu.ObdParser
import com.ralsuwaidico.doggyfree.warnings.Limits
import com.ralsuwaidico.doggyfree.warnings.WarningEngine
import com.ralsuwaidico.doggyfree.warnings.Zone
import org.junit.Assert.*
import org.junit.Test

class CommandGuardTest {
    @Test fun allowsReadOnly() {
        listOf("ATZ", "ATE0", "ATSP0", "ATRV", "0100", "010C", "01 0D", "03", "07", "0A", "0902", "ATST32").forEach { assertTrue(it, CommandGuard.isAllowed(it)) }
    }
    @Test fun blocksWritesAndUnknown() {
        listOf("04", "14FF00", "2E1234AB", "2F0101", "3101FF00", "1002", "2701", "1101", "0801", "ATMA", "ATBRD23", "22F190", "AT@3", "").forEach { assertFalse(it, CommandGuard.isAllowed(it)) }
    }
    @Test(expected = SecurityException::class) fun clearCodesThrows() { CommandGuard.check("04") }
}

class ObdParserTest {
    @Test fun rpm() {
        val d = ObdParser.decode("41 0C 1A F8\r\r>", 0x0C)!!
        assertEquals("ecu.rpm", d[0].sensorId); assertEquals(1726.0, d[0].value, 0.01)
    }
    @Test fun rpmWithSearchingAndHeaderlessCan() {
        assertEquals(1726.0, ObdParser.decode("SEARCHING...\r410C1AF8\r", 0x0C)!![0].value, 0.01)
    }
    @Test fun coolantAndSpeed() {
        assertEquals(50.0, ObdParser.decode("41 05 5A", 0x05)!![0].value, 0.01)
        assertEquals(88.0, ObdParser.decode("41 0D 58", 0x0D)!![0].value, 0.01)
    }
    @Test fun noDataIsNull() { assertNull(ObdParser.decode("NO DATA\r>", 0x0C)); assertTrue(ObdParser.isError("NO DATA")) }
    @Test fun supportedPids() {
        // BE 1F A8 13 → standard example: 01,03,04,05,06,07,0C,0D,0E,0F,10,11,13,15,1C,1F,20
        val s = ObdParser.supported("41 00 BE 1F A8 13", 0x00)
        assertEquals(setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20), s)
    }
    @Test fun dtcsLegacy() { assertEquals(listOf("P0133", "P0300"), ObdParser.dtcs("43 01 33 03 00 00 00")) }
    @Test fun dtcsCanWithCount() { assertEquals(listOf("P0133"), ObdParser.dtcs("43 01 01 33")) }
    @Test fun voltage() { assertEquals(12.6, ObdParser.voltage("12.6V")!!, 0.001) }
    @Test fun milStatus() {
        val d = ObdParser.decode("41 01 82 07 65 04", 0x01)!!
        assertEquals(1.0, d.first { it.sensorId == "ecu.mil" }.value, 0.0); assertEquals(2.0, d.first { it.sensorId == "ecu.dtc_count" }.value, 0.0)
    }
}

class WarningEngineTest {
    @Test fun persistenceAndHysteresis() {
        val w = WarningEngine(); var raised = 0; var cleared = 0
        w.onRaise = { _, _ -> raised++ }; w.onClear = { cleared++ }
        w.setLimits(Limits("t", upperWarn = 100.0, upperCrit = 110.0, persistMs = 2000, hysteresis = 3.0, cooldownMs = 0))
        w.evaluate("t", 101.0, 0); assertEquals(0, raised)
        w.evaluate("t", 101.0, 1000); assertEquals(0, raised)
        w.evaluate("t", 101.0, 2100); assertEquals(1, raised); assertEquals(Zone.CAUTION, w.active().single().zone)
        w.evaluate("t", 99.0, 3000); assertEquals(0, cleared) // inside but within hysteresis
        w.evaluate("t", 111.0, 3500); assertEquals(Zone.CRITICAL, w.active().single().zone)
        w.evaluate("t", 96.0, 4000); assertEquals(1, cleared); assertTrue(w.active().isEmpty())
    }
    @Test fun shortSpikeIgnored() {
        val w = WarningEngine(); var raised = 0; w.onRaise = { _, _ -> raised++ }
        w.setLimits(Limits("t", upperWarn = 100.0, persistMs = 2000))
        w.evaluate("t", 120.0, 0); w.evaluate("t", 90.0, 500); w.evaluate("t", 120.0, 1000); w.evaluate("t", 120.0, 2500)
        assertEquals(0, raised)
    }
    @Test fun cooldownSuppressesSpeech() {
        val w = WarningEngine(); val spoke = mutableListOf<Boolean>(); w.onRaise = { _, s -> spoke += s }
        w.setLimits(Limits("t", lowerWarn = 11.8, persistMs = 0, cooldownMs = 60_000))
        w.evaluate("t", 11.0, 0); w.evaluate("t", 13.0, 1000); w.evaluate("t", 11.0, 2000)
        assertEquals(listOf(true, false), spoke)
    }
}

class RegistryTest {
    @Test fun simulationIsolation() {
        val r = SensorRegistry { 1000L }
        assertFalse(r.publish("ecu.rpm", 3000.0, Quality.SIMULATED, "sim"))
        assertTrue(r.publish("ecu.rpm", 3000.0, Quality.LIVE, "ecu"))
        r.setSimulationMode(true)
        assertNull(r.value("ecu.rpm"))
        assertFalse(r.publish("ecu.rpm", 3000.0, Quality.LIVE, "ecu"))
    }
    @Test fun staleDetectionAndEstimatedForcing() {
        var now = 0L
        val r = SensorRegistry { now }
        r.publish("ecu.coolant", 90.0, Quality.LIVE, "ecu", time = 0)
        now = 1000; assertEquals(90.0, r.value("ecu.coolant")!!, 0.0)
        now = 10_000; assertNull(r.value("ecu.coolant"))
        r.publish("phone.lean", 10.0, Quality.LIVE, "phone", time = now)
        assertEquals(Quality.ESTIMATED, r.states.value["phone.lean"]!!.reading!!.quality)
    }
    @Test fun rejectsNaN() { assertFalse(SensorRegistry().publish("ecu.rpm", Double.NaN, Quality.LIVE, "x")) }
    @Test fun ringBuffer() {
        val b = RingBuffer(3); (1..5).forEach { b.add(it.toLong(), it.toDouble()) }
        assertEquals(listOf(3.0, 4.0, 5.0), b.snapshot(0).map { it.second })
    }
}

class MetricsTest {
    @Test fun distanceAndMovingTime() {
        val m = RideMetrics()
        // ~111 m per 0.001° latitude, 1 s apart, ~40 km/h
        for (i in 0..10) m.addFix(i * 10_000L, 24.0 + i * 0.001, 55.0, 5.0, 40.0, 100.0 + i * 5)
        assertEquals(1112.0, m.distanceM, 5.0)
        assertEquals(100_000L, m.movingMs)
        assertEquals(50.0, m.elevGainM, 0.5)
        assertTrue(m.avgSpeedKmh in 39.0..41.0)
    }
    @Test fun inaccurateFixesIgnored() {
        val m = RideMetrics()
        m.addFix(0, 24.0, 55.0, 5.0, 40.0, null); m.addFix(1000, 24.1, 55.0, 200.0, 40.0, null); m.addFix(2000, 24.00002, 55.0, 5.0, 40.0, null)
        assertTrue(m.distanceM < 50)
    }
    @Test fun haversine() { assertEquals(111_195.0, Geo.distanceM(0.0, 0.0, 1.0, 0.0), 10.0) }
}

class EstimatorTest {
    private val v = Garage.default().active
    @Test fun torquePeaksAtPeakRpm() { assertEquals(70.0, Estimators.fullLoadTorque(6500.0, v)!!, 0.01) }
    @Test fun powerAtPeakMatchesSpec() {
        val t = Estimators.fullLoadTorque(9250.0, v)!!
        assertEquals(80.0, Estimators.horsepower(t, 9250.0), 0.5)
    }
    @Test fun scalesWithLoadNotThrottle() { assertEquals(35.0, Estimators.torque(6500.0, 50.0, v)!!, 0.01) }
    @Test fun noSpecsNoEstimate() { assertNull(Estimators.fullLoadTorque(5000.0, v.copy(peakTorqueNm = null))) }
}

class MiscTest {
    @Test fun heartRate8and16bit() {
        assertEquals(72, HeartRateDriver.parse(byteArrayOf(0, 72)))
        assertEquals(300, HeartRateDriver.parse(byteArrayOf(1, 0x2C, 0x01)))
    }
    @Test fun defaultDashboardsReferenceKnownSensors() {
        val ids = SensorCatalog.all.map { it.id }.toSet()
        DefaultDashboards.all.flatMap { d -> d.pages.flatMap { it.widgets } }.forEach { w ->
            w.sensorId?.let { assertTrue("unknown sensor $it", it in ids) }; w.extraSensors.forEach { assertTrue(it in ids) }
        }
        assertEquals(9, DefaultDashboards.all.size)
    }
    @Test fun catalogIdsUnique() { assertEquals(SensorCatalog.all.size, SensorCatalog.all.map { it.id }.toSet().size) }
    @Test fun packRows() {
        val ws = DefaultDashboards.all.first().pages.first().widgets
        com.ralsuwaidico.doggyfree.ui.screens.pack(ws).forEach { row -> assertTrue(row.sumOf { it.w } <= 4) }
    }
}

class RideLayoutTest {
    @Test fun defaultTilesAreTheAgreedEight() {
        val ids = SensorCatalog.all.map { it.id }.toSet()
        val d = com.ralsuwaidico.doggyfree.dashboard.RideLayout()
        assertEquals(listOf("speed", "ecu.rpm", "ecu.tps", "calc.hp", "ecu.coolant", "ecu.battery_v", "ecu.fuel_level", "trip.a"), d.tiles)
        d.tiles.forEach { assertTrue(it in ids) }
    }
    @Test fun shortNamesFitTiles() {
        SensorCatalog.all.forEach { def ->
            val s = com.ralsuwaidico.doggyfree.dashboard.ShortNames.of(def.id, def.name)
            assertTrue("${def.id} -> $s", s.isNotBlank() && s.length <= 12)
        }
    }
}
