package com.ralsuwaidico.doggyfree

import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.DeviceSlot
import com.ralsuwaidico.doggyfree.diag.*
import com.ralsuwaidico.doggyfree.ui.ChartScale
import com.ralsuwaidico.doggyfree.warnings.Limits
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DiagLogTest {
    private fun tmp() = File.createTempFile("diag", ".jsonl").apply { delete() }

    @Test fun persistsAndReloads() {
        val f = tmp(); var now = 1_000_000L
        val log = DiagLog(f, clock = { now })
        log.add("obd", DiagKind.TIMEOUT, "010C timed out", 0); now += 60_000
        log.add("helmet1", DiagKind.UNEXPECTED_DISCONNECT, "audio dropped")
        val again = DiagLog(f, clock = { now })
        assertEquals(2, again.size)
        assertEquals(listOf("TIMEOUT"), again.failures("obd").map { it.kind })
    }

    @Test fun throttlesIdenticalRepeats() {
        var now = 0L
        val log = DiagLog(tmp(), clock = { now })
        repeat(10) { log.add("obd", DiagKind.TIMEOUT, "same"); now += 1000 }
        assertEquals(1, log.size)
        now += 60_000; log.add("obd", DiagKind.TIMEOUT, "same")
        assertEquals(2, log.size)
    }

    @Test fun boundedSizeAndRetention() {
        var now = 0L
        val log = DiagLog(tmp(), maxEvents = 50, retentionDays = 1, clock = { now })
        repeat(200) { i -> log.add("obd", DiagKind.INFO, "event $i"); now += 10 }
        log.prune()
        assertTrue(log.size <= 50)
        now += 2 * 86_400_000L
        log.add("obd", DiagKind.INFO, "new"); log.prune()
        assertEquals(1, log.size)
    }
}

class RedactorTest {
    @Test fun removesIdentifiersByDefault() {
        val raw = "Adapter 00:1D:A5:68:98:8B VIN ZD4KZ0003NS000123 at 24.201153, 55.754712 call +971 50 123 4567 mail a@b.com https://x.y/z"
        val r = Redactor.text(raw, include = false)
        assertFalse(r.contains("00:1D:A5")); assertFalse(r.contains("ZD4KZ0003NS000123")); assertFalse(r.contains("24.201153"))
        assertFalse(r.contains("123 4567")); assertFalse(r.contains("a@b.com")); assertFalse(r.contains("https://"))
        assertTrue(r.contains("device-"))
    }
    @Test fun keepsEverythingWhenUserIncludes() {
        val raw = "Adapter 00:1D:A5:68:98:8B"
        assertEquals(raw, Redactor.text(raw, include = true))
    }
    @Test fun stableAnonymousAddress() {
        assertEquals(Redactor.mac("00:1D:A5:68:98:8B", false), Redactor.mac("00:1d:a5:68:98:8b", false))
    }
}

class DiagEngineTest {
    private val sims = DiagEngine.simulatedSnapshots(now = 10_000_000_000L)

    @Test fun simulatedDevicesAreMarkedAndEvaluated() {
        val res = sims.map { DiagEngine.evaluate(it) }
        assertTrue(res.all { it.snapshot.simulated })
        val obd = res.first { it.snapshot.slot.category == DeviceCategory.OBD }
        assertEquals(DiagStatus.PASSED, obd.checks.first { it.id == "ecu_safe" }.status)   // read-only gate verified
        assertEquals(DiagStatus.PASSED, obd.checks.first { it.id == "ecu_proto" }.status)
        val sensor = res.first { it.snapshot.slot.category == DeviceCategory.SENSOR }
        assertEquals(DiagStatus.FAILED, sensor.checks.first { it.id == "stability" }.status) // 2 GATT 133 failures + timeout
        assertEquals(DiagStatus.FAILED, sensor.overall)
        assertEquals("12 %", sensor.checks.first { it.id == "battery" }.explanation)
        val helmet = res.first { it.snapshot.slot.category == DeviceCategory.HELMET_PRIMARY }
        assertEquals(DiagStatus.PASSED, helmet.checks.first { it.id == "audio_route" }.status)
        assertEquals(DiagStatus.UNSUPPORTED, helmet.checks.first { it.id == "audio_ctrl" }.status)
    }

    @Test fun unassignedSlotIsNotTestedNotFailed() {
        val s = sims.first().copy(slot = DeviceSlot("dev1", "Device 1", DeviceCategory.OTHER), events = emptyList(), simulated = false)
        val d = DiagEngine.evaluate(s)
        assertEquals(DiagStatus.NOT_TESTED, d.checks.first { it.id == "assigned" }.status)
        assertNotEquals(DiagStatus.FAILED, d.overall)
    }

    @Test fun missingPermissionIsAFailureWithAdvice() {
        val d = DiagEngine.evaluate(sims.first().copy(missingPermissions = listOf("android.permission.BLUETOOTH_CONNECT")))
        val c = d.checks.first { it.id == "perm" }
        assertEquals(DiagStatus.FAILED, c.status); assertTrue(c.suggestion.isNotBlank())
    }

    @Test fun noBatteryServiceIsUnavailableNotFailed() {
        val d = DiagEngine.evaluate(sims.first { it.slot.category == DeviceCategory.HELMET_PRIMARY })
        assertEquals(DiagStatus.UNAVAILABLE, d.checks.first { it.id == "battery" }.status)
    }

    @Test fun reportsAreRedactedAndValidJson() {
        val diags = sims.map { DiagEngine.evaluate(it) }
        val app = AppInfo("0.1.x", 99, "samsung SM-S921B", "14", 34, mapOf("android.permission.BLUETOOTH_CONNECT" to true), simulation = true)
        val txt = DiagReport.text(app, diags, emptyList(), include = false)
        assertTrue(txt.contains("SIMULATED")); assertFalse(txt.contains("00:00:00:00:00:01")); assertFalse(txt.contains("SIM ELM327")); assertFalse(txt.contains("SIM Helmet")); assertFalse(txt.contains("SIM HR strap"))
        val json = DiagReport.json(app, diags, emptyList(), include = false)
        val root = Json.parseToJsonElement(json) as JsonObject
        val devices = root["devices"]!!.jsonArray
        assertEquals(3, devices.size)
        assertTrue(devices.all { it.jsonObject["address"]!!.jsonPrimitive.content.startsWith("device-") })
        assertEquals("true", root["app"]!!.jsonObject["simulation"]!!.jsonPrimitive.content)
    }
}

class ChartScaleTest {
    @Test fun coolantScaleIncludesItsOwnLimitsOnly() {
        val (lo, hi) = ChartScale.range(listOf(80.0, 95.0), 0.0, 130.0, Limits("ecu.coolant", upperWarn = 105.0, upperCrit = 112.0))
        assertEquals(0.0, lo, 0.0); assertEquals(130.0, hi, 0.0)
    }
    @Test fun rpmLaneUnaffectedByCoolantLimits() {
        val (lo, hi) = ChartScale.range(listOf(3000.0, 7000.0), 0.0, 11000.0, null)
        assertEquals(0.0, lo, 0.0); assertEquals(11000.0, hi, 0.0)
    }
    @Test fun autoScaleWidensToShowLimit() {
        val (_, hi) = ChartScale.range(listOf(12.5, 13.8), null, null, Limits("ecu.battery_v", upperCrit = 15.5))
        assertTrue(hi >= 15.5)
    }
}
