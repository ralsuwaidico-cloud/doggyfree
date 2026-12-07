package com.ralsuwaidico.doggyfree.ecu

import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/** Byte link to an ELM327 adapter (Bluetooth Classic SPP or BLE UART). */
interface ElmTransport {
    val name: String
    suspend fun open()
    /** Send one line and return everything up to the '>' prompt, or throw on timeout. */
    suspend fun exchange(line: String, timeoutMs: Long): String
    fun close()
}

enum class EcuPhase { IDLE, CONNECTING, INITIALISING, DISCOVERING, POLLING, RECONNECTING, FAILED, STOPPED }

data class EcuStatus(
    val phase: EcuPhase = EcuPhase.IDLE,
    val adapter: String = "",
    val adapterId: String = "",
    val protocol: String = "",
    val supportedPids: Set<Int> = emptySet(),
    val unsupportedAfterTry: Set<Int> = emptySet(),
    /** PIDs that have returned valid, decoded data at least once in this session. */
    val respondingPids: Set<Int> = emptySet(),
    val requests: Long = 0,
    val errors: Long = 0,
    val timeouts: Long = 0,
    val avgLatencyMs: Double = 0.0,
    val lastError: String = "",
    val dtcs: List<String> = emptyList(),
    val pendingDtcs: List<String> = emptyList(),
    val vin: String = "",
    val connectedSinceMs: Long = 0,
    val reconnects: Int = 0,
    val log: List<String> = emptyList(),
)

/**
 * Read-only ELM327 session: initialise, detect protocol, discover supported PIDs, then poll by priority.
 * All commands go through [CommandGuard].
 */
class Elm327Session(
    private val transport: ElmTransport,
    private val reg: SensorRegistry,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _status = MutableStateFlow(EcuStatus())
    val status: StateFlow<EcuStatus> = _status.asStateFlow()

    /** Lower polling rate when the phone is hot. */
    @Volatile var thermalSlowdown = false
    private val failCount = HashMap<Int, Int>()

    private fun log(msg: String) = _status.update { it.copy(log = (it.log + msg).takeLast(200)) }

    private suspend fun cmd(c: String, timeout: Long = 1500): String {
        CommandGuard.check(c)
        val t0 = clock()
        return try {
            val r = transport.exchange(c, timeout)
            val dt = (clock() - t0).toDouble()
            _status.update { s -> s.copy(requests = s.requests + 1, avgLatencyMs = if (s.avgLatencyMs == 0.0) dt else s.avgLatencyMs * 0.9 + dt * 0.1) }
            r
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _status.update { it.copy(requests = it.requests + 1, timeouts = it.timeouts + 1, lastError = "$c: ${e.message}") }
            throw e
        }
    }

    /** Connects and runs until cancelled. Reconnects automatically with back-off. */
    suspend fun run() {
        var backoff = 2000L
        while (coroutineContext.isActive) {
            try {
                _status.update { it.copy(phase = if (it.reconnects == 0) EcuPhase.CONNECTING else EcuPhase.RECONNECTING) }
                transport.open()
                log("Link open: ${transport.name}")
                initialise()
                discover()
                backoff = 2000L
                _status.update { it.copy(phase = EcuPhase.POLLING, connectedSinceMs = clock()) }
                poll()
            } catch (e: CancellationException) {
                break
            } catch (e: Exception) {
                log("Link error: ${e.message}")
                _status.update { it.copy(lastError = e.message ?: "error", errors = it.errors + 1, reconnects = it.reconnects + 1, phase = EcuPhase.RECONNECTING) }
                runCatching { transport.close() }
                markEcuStale()
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }
        runCatching { transport.close() }
        _status.update { it.copy(phase = EcuPhase.STOPPED) }
    }

    private fun markEcuStale() { /* readings age out automatically via staleAfterMs */ }

    private suspend fun initialise() {
        _status.update { it.copy(phase = EcuPhase.INITIALISING) }
        cmd("ATZ", 3000); delay(800)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) cmd(c)
        val id = cmd("ATI").let(ObdParser::cleanLines).joinToString(" ")
        val dev = runCatching { cmd("AT@1").let(ObdParser::cleanLines).joinToString(" ") }.getOrDefault("")
        _status.update { it.copy(adapter = id, adapterId = dev) }
        log("Adapter: $id ${if (dev.isNotBlank()) "($dev)" else ""}")
        if (id.contains("v1.5", true)) log("Note: many 'v1.5' adapters are clones; behaviour is verified by testing, not by label.")
    }

    private suspend fun discover() {
        _status.update { it.copy(phase = EcuPhase.DISCOVERING) }
        // First request triggers automatic protocol search; allow it plenty of time.
        val first = cmd("0100", 12_000)
        if (ObdParser.isError(first) && ObdParser.mode01Bytes(first, 0) == null) throw IllegalStateException("ECU not responding (${ObdParser.cleanLines(first).joinToString(" ")}). Is the ignition on?")
        val supported = ObdParser.supported(first, 0x00).toMutableSet()
        var base = 0x20
        // The bit for PID 0x20/0x40/… says whether the next supported-PID block exists.
        while (base in supported && base <= 0xE0) {
            val r = runCatching { cmd("01%02X".format(base), 3000) }.getOrNull() ?: break
            val more = ObdParser.supported(r, base)
            if (more.isEmpty()) break
            supported += more
            base += 0x20
        }
        val proto = runCatching { cmd("ATDP").let(ObdParser::cleanLines).joinToString(" ") }.getOrDefault("?")
        _status.update { it.copy(supportedPids = supported, protocol = proto) }
        log("Protocol: $proto · supported PIDs: ${supported.sorted().joinToString { "%02X".format(it) }}")
        readOnce()
    }

    /** Slow, one-off reads: VIN, stored and pending codes. Never clears codes. */
    suspend fun readOnce() {
        runCatching {
            val d = ObdParser.dtcs(cmd("03", 4000), "43")
            _status.update { it.copy(dtcs = d) }
            reg.publish("ecu.dtc_count", d.size.toDouble(), Quality.LIVE, transport.name)
        }
        runCatching { val pending = ObdParser.dtcs(cmd("07", 4000), "47"); _status.update { it.copy(pendingDtcs = pending) } }
        runCatching {
            val raw = ObdParser.cleanLines(cmd("0902", 4000)).joinToString("")
            val hex = raw.substringAfter("4902", "").replace(Regex("^0[1-9]"), "")
            val vin = hex.chunked(2).mapNotNull { it.toIntOrNull(16) }.filter { it in 0x30..0x5A }.map { it.toChar() }.joinToString("")
            if (vin.length >= 11) _status.update { it.copy(vin = vin.takeLast(17)) }
        }
    }

    private suspend fun poll() {
        var cycle = 0L
        var consecutiveErrors = 0
        val src = transport.name
        while (coroutineContext.isActive) {
            val supported = _status.value.supportedPids
            val pids = supported.filter { it in Pids.defs && it !in _status.value.unsupportedAfterTry }
            val tierEvery = intArrayOf(1, 5, 25, 150)
            for (pid in pids.sortedBy { Pids.priority(it) }) {
                if (cycle % tierEvery[Pids.priority(pid)] != 0L) continue
                val raw = try { cmd("01%02X".format(pid)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (++consecutiveErrors >= 6) throw IllegalStateException("Too many consecutive timeouts")
                    continue
                }
                val decoded = ObdParser.decode(raw, pid)
                if (decoded == null) {
                    val n = (failCount[pid] ?: 0) + 1; failCount[pid] = n
                    if (ObdParser.isError(raw)) _status.update { it.copy(errors = it.errors + 1) }
                    if (n >= 3) { _status.update { it.copy(unsupportedAfterTry = it.unsupportedAfterTry + pid) }; log("PID %02X gives no data; dropped from polling".format(pid)) }
                    continue
                }
                consecutiveErrors = 0; failCount[pid] = 0
                if (pid !in _status.value.respondingPids) _status.update { it.copy(respondingPids = it.respondingPids + pid) }
                decoded.forEach { reg.publish(it.sensorId, it.value, Quality.LIVE, src) }
            }
            if (cycle % 25 == 0L) {
                runCatching { ObdParser.voltage(cmd("ATRV"))?.let { v ->
                    reg.publish("ecu.battery_v", v, Quality.LIVE, src)
                    val rpm = reg.value("ecu.rpm")
                    if (rpm != null && rpm > 500) reg.publish("ecu.charge_v", v, Quality.LIVE, src)
                } }
            }
            if (cycle > 0 && cycle % 3000 == 0L) readOnce()
            cycle++
            delay(if (thermalSlowdown) 250 else 20)
        }
    }
}
