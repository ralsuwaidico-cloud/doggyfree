package com.ralsuwaidico.doggyfree

import com.ralsuwaidico.doggyfree.bluetooth.BtLogic
import com.ralsuwaidico.doggyfree.bluetooth.Capability
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.DeviceSlot
import com.ralsuwaidico.doggyfree.bluetooth.Discovered
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorRegistry
import com.ralsuwaidico.doggyfree.ecu.CommandGuard
import com.ralsuwaidico.doggyfree.ecu.EcuPhase
import com.ralsuwaidico.doggyfree.ecu.Elm327Session
import com.ralsuwaidico.doggyfree.ecu.ElmTransport
import com.ralsuwaidico.doggyfree.rides.Gpx
import com.ralsuwaidico.doggyfree.rides.TrackPoint
import com.ralsuwaidico.doggyfree.rides.Waypoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Simulated ELM327 + Tuareg-like ECU (CAN, supports PIDs 05, 0C, 0D). Used only in tests. */
class FakeElm(var failOpens: Int = 0, var dropAfter: Int = Int.MAX_VALUE) : ElmTransport {
    override val name = "FakeELM"
    val sent = mutableListOf<String>()
    var opens = 0
    private var count = 0
    private var broken = false
    override suspend fun open() { opens++; if (failOpens > 0) { failOpens--; throw IllegalStateException("simulated connect failure") }; count = 0; broken = false }
    override suspend fun exchange(line: String, timeoutMs: Long): String {
        sent += line
        if (++count > dropAfter) { dropAfter = Int.MAX_VALUE; broken = true }
        if (broken) throw IllegalStateException("simulated link drop")
        return when (line) {
            "ATZ", "ATI" -> "ELM327 v1.5"
            "AT@1" -> "OBDII to RS232 Interpreter"
            "ATDP" -> "ISO 15765-4 (CAN 11/500)"
            "ATRV" -> "12.6V"
            "0100" -> "SEARCHING...\r41 00 08 18 00 00"
            "0105" -> "41 05 7D"
            "010C" -> "41 0C 1A F8"
            "010D" -> "41 0D 3C"
            "03" -> "43 00"
            "07" -> "47 00"
            "0902" -> "NO DATA"
            else -> if (line.startsWith("AT")) "OK" else "NO DATA"
        }
    }
    override fun close() {}
}

@OptIn(ExperimentalCoroutinesApi::class)
class EcuSessionTest {
    @Test fun discoversPidsAndPublishesLiveValues() = runTest {
        val reg = SensorRegistry { 0L }
        val fake = FakeElm()
        val s = Elm327Session(fake, reg) { 0L }
        val job = launch { s.run() }
        try {
        advanceTimeBy(5_000)
        assertEquals(EcuPhase.POLLING, s.status.value.phase)
        assertEquals(setOf(0x05, 0x0C, 0x0D), s.status.value.supportedPids)
        assertEquals(1726.0, reg.states.value["ecu.rpm"]!!.reading!!.value!!, 0.01)
        assertEquals(60.0, reg.states.value["ecu.speed"]!!.reading!!.value!!, 0.01)
        assertEquals(85.0, reg.states.value["ecu.coolant"]!!.reading!!.value!!, 0.01)
        assertEquals(Quality.LIVE, reg.states.value["ecu.rpm"]!!.reading!!.quality)
        assertTrue("every command must be read-only", fake.sent.all { CommandGuard.isAllowed(it) })
        assertFalse(fake.sent.contains("04"))
        } finally { job.cancel() }
    }

    @Test fun recoversFromConnectionFailures() = runTest {
        val reg = SensorRegistry { 0L }
        val fake = FakeElm(failOpens = 2)
        val s = Elm327Session(fake, reg) { 0L }
        val job = launch { s.run() }
        try {
        advanceTimeBy(20_000)
        assertEquals(3, fake.opens)
        assertEquals(2, s.status.value.reconnects)
        assertEquals(EcuPhase.POLLING, s.status.value.phase)
        } finally { job.cancel() }
    }

    @Test fun recoversFromLinkDropDuringPolling() = runTest {
        val reg = SensorRegistry { 0L }
        val fake = FakeElm(dropAfter = 30)
        val s = Elm327Session(fake, reg) { 0L }
        val job = launch { s.run() }
        try {
        advanceTimeBy(30_000)
        assertTrue(fake.opens >= 2)
        assertEquals(EcuPhase.POLLING, s.status.value.phase)
        } finally { job.cancel() }
    }
}

class GpxTest {
    @Test fun roundTrip() {
        val track = listOf(TrackPoint(1_700_000_000_000, 24.1, 55.7, 120.0, 40.0), TrackPoint(1_700_000_001_000, 24.1005, 55.7005, 121.0, 41.0))
        val wps = listOf(Waypoint(1, "Camp & fuel", "camp", 24.2, 55.8, 0))
        val xml = Gpx.write("Desert <loop>", track, wps)
        val r = Gpx.parse(xml.byteInputStream(), "x")
        assertEquals("Desert <loop>", r.name)
        assertEquals(2, r.track.size); assertEquals(24.1005, r.track[1].lat, 1e-9); assertEquals(121.0, r.track[1].ele!!, 0.01)
        assertEquals("Camp & fuel", r.waypoints.single().name)
    }
    @Test fun routePointsWhenNoTrack() {
        val xml = """<gpx><rte><name>R</name><rtept lat="1.0" lon="2.0"/><rtept lat="1.1" lon="2.1"/></rte></gpx>"""
        val r = Gpx.parse(xml.byteInputStream(), "x")
        assertEquals("R", r.name); assertEquals(2, r.track.size)
    }
}

class BtLogicTest {
    private fun d(name: String?, profiles: List<String>) = Discovered("AA", name, true, false, null, false, "x", profiles, 0)
    @Test fun capabilities() {
        assertTrue(Capability.OBD_ELM327 in BtLogic.guessCapabilities(d("OBDII", listOf("Serial Port (SPP)"))))
        val helmet = BtLogic.guessCapabilities(d("PACKTALK", listOf("Audio Sink (A2DP)", "Hands-Free (HFP)", "AV Remote (AVRCP)")))
        assertEquals(setOf(Capability.AUDIO_MEDIA, Capability.AUDIO_CALLS, Capability.MEDIA_REMOTE), helmet)
        assertTrue(BtLogic.guessCapabilities(d(null, emptyList())).isEmpty())
    }
    @Test fun autoConnectOrder() {
        val slots = listOf(DeviceSlot("a", "A", DeviceCategory.OTHER, "1", priority = 5), DeviceSlot("b", "B", DeviceCategory.OBD, "2", priority = 1),
            DeviceSlot("c", "C", DeviceCategory.OTHER, null, priority = 0), DeviceSlot("d", "D", DeviceCategory.OTHER, "3", autoConnect = false))
        assertEquals(listOf("b", "a"), BtLogic.autoConnectOrder(slots).map { it.id })
    }
}
