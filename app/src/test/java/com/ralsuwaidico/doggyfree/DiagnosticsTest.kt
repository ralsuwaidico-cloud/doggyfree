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

    @Test fun throttlesIdenticalDataRepeats() {
        var now = 0L
        val log = DiagLog(tmp(), clock = { now })
        repeat(10) { log.add("obd", DiagKind.STALE, "same"); now += 1000 }
        assertEquals(1, log.size)
        now += 60_000; log.add("obd", DiagKind.STALE, "same")
        assertEquals(2, log.size)
    }

    @Test fun connectionEventsAreNeverThrottled() {
        var now = 0L
        val log = DiagLog(tmp(), clock = { now })
        repeat(4) { log.add("helmet1", DiagKind.UNEXPECTED_DISCONNECT, "Bluetooth link down"); log.add("helmet1", DiagKind.RECONNECT_OK, "Bluetooth link up"); now += 1000 }
        assertEquals(8, log.size)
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
        assertEquals(DiagStatus.FAILED, sensor.checks.first { it.id == "stability" }.status) // 2 GATT 133 failures + connection timeout
        // Current health and historical reliability are separate: the strap is connected and sending data now.
        assertEquals(DiagStatus.FAILED, sensor.reliability)
        assertNotEquals(DiagStatus.FAILED, sensor.current)
        assertEquals(DiagStatus.PASSED, sensor.checks.first { it.id == "link" }.status)
        assertEquals("12 %", sensor.checks.first { it.id == "battery" }.explanation)
        val helmet = res.first { it.snapshot.slot.category == DeviceCategory.HELMET_PRIMARY }
        assertEquals(DiagStatus.PASSED, helmet.checks.first { it.id == "audio_route" }.status)
        assertEquals(DiagStatus.UNSUPPORTED, helmet.checks.first { it.id == "audio_ctrl" }.status)
    }

    @Test fun unbondedBleSensorIsNotAProblemUnlessPairingIsRequired() {
        val hr = sims.first { it.slot.category == DeviceCategory.SENSOR }
        val ok = DiagEngine.evaluate(hr).checks.first { it.id == "bond" }
        assertEquals(DiagStatus.PASSED, ok.status); assertEquals(CheckScope.INFO, ok.scope)
        val authFail = hr.copy(events = hr.events + DiagEvent(hr.now - 1000, "sensors", "CONNECT_FAIL", "GATT connection failed", 5, true))
        assertEquals(DiagStatus.WARNING, DiagEngine.evaluate(authFail).checks.first { it.id == "bond" }.status)
        val classic = sims.first { it.slot.category == DeviceCategory.HELMET_PRIMARY }.copy(bonded = false)
        assertEquals(DiagStatus.FAILED, DiagEngine.evaluate(classic).checks.first { it.id == "bond" }.status)
    }

    @Test fun reliabilityCountersMatchRecordedEvents() {
        sims.forEach { snap ->
            val c = DiagEngine.evaluate(snap).checks.first { it.id == "stability" }
            val drops = snap.events.count { it.kind == "UNEXPECTED_DISCONNECT" }
            val fails = snap.events.count { it.kind in setOf("CONNECT_FAIL", "RECONNECT_FAIL", "TIMEOUT") }
            val oks = snap.events.count { it.kind in setOf("CONNECTED", "RECONNECT_OK") }
            assertTrue(c.explanation, c.explanation.startsWith("$drops unexpected disconnection"))
            assertTrue(c.explanation, c.explanation.contains("$fails failed connection attempt"))
            assertTrue(c.explanation, c.explanation.contains("$oks successful connection"))
            assertEquals(drops + fails, c.detail.lines().count { it.isNotBlank() })   // every counted event is listed, nothing else
        }
        // ECU request time-outs are data delays and must not be counted as connection failures.
        val obd = DiagEngine.evaluate(sims.first { it.slot.category == DeviceCategory.OBD })
        assertTrue(obd.checks.first { it.id == "stability" }.explanation.contains("0 failed connection attempts"))
        assertTrue(obd.checks.first { it.id == "data_history" }.explanation.contains("request timeout"))
    }

    @Test fun connectedSinceMatchesLastSuccessfulConnection() {
        sims.forEach { snap ->
            val lastOk = snap.events.filter { it.kind == "CONNECTED" || it.kind == "RECONNECT_OK" }.maxOf { it.t }
            val since = snap.ecu?.connectedSinceMs ?: snap.connectedSinceMs
            assertEquals(snap.slot.label, lastOk, since)
            assertEquals(lastOk, snap.slot.lastConnectedMs)
            val link = DiagEngine.evaluate(snap).checks.first { it.id == "link" }
            assertTrue(link.explanation, link.explanation.contains(fmtTime(lastOk)) && link.explanation.contains(fmtDuration(snap.now - lastOk)))
        }
    }

    @Test fun advertisedAndRespondingPidsAreSeparate() {
        val obd = DiagEngine.evaluate(sims.first { it.slot.category == DeviceCategory.OBD })
        val adv = obd.checks.first { it.id == "ecu_pids_adv" }
        val ok = obd.checks.first { it.id == "ecu_pids_ok" }
        assertTrue(adv.explanation, adv.explanation.startsWith("10 standard readings advertised"))  // 0x20 range marker excluded
        assertTrue(ok.explanation, ok.explanation.startsWith("8 of 10 advertised readings returned valid data; 1 advertised but returned no data"))
        assertTrue(ok.detail.contains("Advertised, no data (dropped from polling): 2F"))
        assertTrue(ok.detail.contains("not read by Doggyfree") || ok.detail.contains("not yet answered"))
        assertEquals(DiagStatus.WARNING, ok.status)
    }

    @Test fun ecuTrackerProducesOneEventPerTransition() {
        val t = com.ralsuwaidico.doggyfree.diag.EcuEventTracker()
        val base = com.ralsuwaidico.doggyfree.ecu.EcuStatus()
        val seq = listOf(
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.CONNECTING),
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.RECONNECTING, reconnects = 1, lastError = "socket"),      // first attempt failed
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.POLLING, reconnects = 1, connectedSinceMs = 5),          // first success
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.POLLING, reconnects = 1, connectedSinceMs = 5, timeouts = 3, requests = 50),
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.RECONNECTING, reconnects = 2, connectedSinceMs = 5, timeouts = 3, lastError = "lost"),
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.RECONNECTING, reconnects = 3, connectedSinceMs = 5, timeouts = 3, lastError = "lost"),
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.POLLING, reconnects = 3, connectedSinceMs = 9, timeouts = 3),
            base.copy(phase = com.ralsuwaidico.doggyfree.ecu.EcuPhase.STOPPED, reconnects = 3, connectedSinceMs = 9, timeouts = 3),
        )
        val kinds = seq.flatMap { t.on(it) }.map { it.first }
        assertEquals(listOf(DiagKind.CONNECT_FAIL, DiagKind.CONNECTED, DiagKind.REQUEST_TIMEOUT, DiagKind.UNEXPECTED_DISCONNECT, DiagKind.RECONNECT_FAIL, DiagKind.RECONNECT_OK, DiagKind.DISCONNECTED), kinds)
    }

    @Test fun durationsAreReadable() {
        assertEquals("45 s", fmtDuration(45_000)); assertEquals("2 min 05 s", fmtDuration(125_000)); assertEquals("1 h 07 min", fmtDuration(4_020_000))
        assertEquals("2026-12-07 19:17:30 +00:00", fmtTime(1796671050000L, java.util.TimeZone.getTimeZone("UTC")))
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
        assertTrue(txt.contains("SIMULATED")); assertTrue(txt.startsWith("DOGGYFREE DIAGNOSTIC REPORT — SIMULATED DEMONSTRATION"))
        assertTrue(txt.contains("App Doggyfree 0.1.x (build 99"))
        // Every device, check and event line from a simulated device carries the [SIM] marker.
        txt.lines().filter { it.trimStart().startsWith("[Passed]") || it.trimStart().startsWith("[Warning]") || it.trimStart().startsWith("[Failed]") }.let { assertTrue("unmarked simulated result: $it", it.isEmpty()) }
        assertTrue(txt.contains("Power and torque are ESTIMATES")); assertFalse(txt.contains("00:00:00:00:00:01")); assertFalse(txt.contains("SIM ELM327")); assertFalse(txt.contains("SIM Helmet")); assertFalse(txt.contains("SIM HR strap"))
        val json = DiagReport.json(app, diags, emptyList(), include = false)
        val root = Json.parseToJsonElement(json) as JsonObject
        val devices = root["devices"]!!.jsonArray
        assertEquals(3, devices.size)
        assertTrue(devices.all { it.jsonObject["address"]!!.jsonPrimitive.content.startsWith("device-") })
        assertEquals("true", root["app"]!!.jsonObject["simulationMode"]!!.jsonPrimitive.content)
        assertEquals("true", root["containsSimulatedData"]!!.jsonPrimitive.content)
        assertTrue(devices.all { it.jsonObject["source"]!!.jsonPrimitive.content == "SIMULATED" })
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
