package com.ralsuwaidico.doggyfree.ecu

/**
 * Read-only safety gate. EVERY byte sent to the motorcycle passes through here.
 * Allowed: ELM327 adapter configuration (AT…) from a fixed list, and the read-only
 * OBD services 01 (current data), 03 (stored codes), 07 (pending codes), 09 (vehicle info), 0A (permanent codes).
 * Rejected: 04 (clear codes), 08 (actuator tests), all UDS services (10, 11, 14, 27, 2E, 2F, 31, 34…) and anything unknown.
 * Manufacturer-specific reads are only possible through [verifiedReads], an exact-match list that ships empty
 * until a documented read-only command for the Tuareg 660 has been verified.
 */
object CommandGuard {
    private val atAllowed = setOf(
        "ATZ", "ATWS", "ATE0", "ATE1", "ATL0", "ATL1", "ATS0", "ATS1", "ATH0", "ATH1",
        "ATSP0", "ATSP6", "ATSP7", "ATSP8", "ATSP9", "ATDP", "ATDPN", "ATRV", "ATI", "AT@1",
        "ATAT0", "ATAT1", "ATAT2", "ATCAF1", "ATPC",
    )
    private val stPattern = Regex("^ATST[0-9A-F]{2}$")
    private val readOnly = Regex("^(01[0-9A-F]{2}|09[0-9A-F]{2}|03|07|0A)$")

    /** Exact manufacturer-specific read commands verified as read-only. Ships empty on purpose. */
    val verifiedReads: MutableSet<String> = mutableSetOf()

    fun normalize(cmd: String) = cmd.uppercase().replace(" ", "").trim()

    fun isAllowed(cmd: String): Boolean {
        val c = normalize(cmd)
        return c in atAllowed || stPattern.matches(c) || readOnly.matches(c) || c in verifiedReads
    }

    fun check(cmd: String) {
        if (!isAllowed(cmd)) throw SecurityException("Blocked non read-only command: $cmd")
    }
}

/** One decoded value from a standard SAE J1979 PID. */
data class Decoded(val sensorId: String, val value: Double)

data class PidDef(val pid: Int, val name: String, val bytes: Int, val decode: (IntArray) -> List<Decoded>)

object Pids {
    private fun a(d: IntArray) = d[0].toDouble()
    private fun ab(d: IntArray) = (d[0] * 256 + d[1]).toDouble()

    val defs: Map<Int, PidDef> = listOf(
        PidDef(0x01, "Monitor status / MIL", 4) { d -> listOf(Decoded("ecu.mil", if (d[0] and 0x80 != 0) 1.0 else 0.0), Decoded("ecu.dtc_count", (d[0] and 0x7F).toDouble())) },
        PidDef(0x04, "Calculated engine load", 1) { listOf(Decoded("ecu.load", a(it) * 100 / 255)) },
        PidDef(0x05, "Coolant temperature", 1) { listOf(Decoded("ecu.coolant", a(it) - 40)) },
        PidDef(0x06, "Short term fuel trim B1", 1) { listOf(Decoded("ecu.stft", (a(it) - 128) * 100 / 128)) },
        PidDef(0x07, "Long term fuel trim B1", 1) { listOf(Decoded("ecu.ltft", (a(it) - 128) * 100 / 128)) },
        PidDef(0x0A, "Fuel pressure", 1) { listOf(Decoded("ecu.fuel_press", a(it) * 3)) },
        PidDef(0x0B, "Intake manifold pressure", 1) { listOf(Decoded("ecu.map", a(it))) },
        PidDef(0x0C, "Engine RPM", 2) { listOf(Decoded("ecu.rpm", ab(it) / 4)) },
        PidDef(0x0D, "Vehicle speed", 1) { listOf(Decoded("ecu.speed", a(it))) },
        PidDef(0x0E, "Timing advance", 1) { listOf(Decoded("ecu.ign_timing", a(it) / 2 - 64)) },
        PidDef(0x0F, "Intake air temperature", 1) { listOf(Decoded("ecu.iat", a(it) - 40)) },
        PidDef(0x10, "MAF air flow", 2) { listOf(Decoded("ecu.maf", ab(it) / 100)) },
        PidDef(0x11, "Throttle position", 1) { listOf(Decoded("ecu.tps", a(it) * 100 / 255)) },
        PidDef(0x14, "O2 sensor B1S1", 2) { listOf(Decoded("ecu.o2_v", a(it) / 200)) },
        PidDef(0x1F, "Run time since start", 2) { listOf(Decoded("ecu.runtime", ab(it))) },
        PidDef(0x21, "Distance with MIL on", 2) { listOf(Decoded("ecu.dist_mil", ab(it))) },
        PidDef(0x2F, "Fuel tank level", 1) { listOf(Decoded("ecu.fuel_level", a(it) * 100 / 255)) },
        PidDef(0x31, "Distance since codes cleared", 2) { listOf(Decoded("ecu.dist_clear", ab(it))) },
        PidDef(0x33, "Barometric pressure", 1) { listOf(Decoded("ecu.baro", a(it))) },
        PidDef(0x24, "O2 S1 wide-band λ", 4) { d -> val l = ab(d) * 2 / 65536; listOf(Decoded("ecu.lambda", l), Decoded("ecu.afr", l * 14.7)) },
        PidDef(0x34, "O2 S1 wide-band λ (current)", 4) { d -> val l = ab(d) * 2 / 65536; listOf(Decoded("ecu.lambda", l), Decoded("ecu.afr", l * 14.7)) },
        PidDef(0x42, "Control module voltage", 2) { listOf(Decoded("ecu.battery_v", ab(it) / 1000)) },
        PidDef(0x45, "Relative throttle position", 1) { listOf(Decoded("ecu.tps", a(it) * 100 / 255)) },
        PidDef(0x49, "Accelerator pedal position D", 1) { listOf(Decoded("ecu.app", a(it) * 100 / 255)) },
        PidDef(0x5A, "Relative accelerator position", 1) { listOf(Decoded("ecu.app", a(it) * 100 / 255)) },
        PidDef(0x5C, "Engine oil temperature", 1) { listOf(Decoded("ecu.oil_temp", a(it) - 40)) },
        PidDef(0x5D, "Fuel injection timing", 2) { listOf(Decoded("ecu.inj_timing", ab(it) / 128 - 210)) },
        PidDef(0x5E, "Engine fuel rate", 2) { listOf(Decoded("calc.fuel_rate", ab(it) / 20)) },
    ).associateBy { it.pid }

    /** Polling priority: 0 = every cycle, 1 = every 5th, 2 = every 25th, 3 = every 150th. */
    fun priority(pid: Int): Int = when (pid) {
        0x0C, 0x0D, 0x11, 0x04, 0x45, 0x49, 0x5A -> 0
        0x05, 0x0F, 0x0B, 0x0E, 0x10, 0x5E, 0x06, 0x24, 0x34, 0x14 -> 1
        0x5C, 0x42, 0x2F, 0x33, 0x1F, 0x07, 0x0A, 0x5D -> 2
        else -> 3
    }
}

object ObdParser {
    private val noise = listOf("SEARCHING...", "BUSINIT:...", "BUSINIT...", "OK")

    /** Clean an ELM327 reply: remove prompt, echoes, status words; return hex-only lines. */
    fun cleanLines(raw: String): List<String> = raw.replace(">", "")
        .split('\r', '\n')
        .map { it.trim().uppercase().replace(" ", "") }
        .filter { it.isNotEmpty() && it !in noise && !it.startsWith("SEARCHING") }

    fun isError(raw: String): Boolean {
        val u = raw.uppercase()
        return listOf("NODATA", "NO DATA", "?", "UNABLETOCONNECT", "UNABLE TO CONNECT", "CANERROR", "CAN ERROR",
            "BUSERROR", "BUS ERROR", "STOPPED", "ERROR", "BUFFERFULL", "BUFFER FULL", "FBERROR").any { u.contains(it) }
    }

    /** Extract data bytes following "41 PP" for a mode 01 request. Handles CAN multi-frame prefixes loosely. */
    fun mode01Bytes(raw: String, pid: Int): IntArray? {
        val key = "41" + "%02X".format(pid)
        for (line in cleanLines(raw)) {
            val l = line.substringAfter(':', line) // strip "0:" frame indexes
            val idx = l.indexOf(key)
            if (idx >= 0) {
                val hex = l.substring(idx + 4)
                if (hex.length < 2 || hex.any { it !in "0123456789ABCDEF" }) continue
                return IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }
            }
        }
        return null
    }

    fun decode(raw: String, pid: Int): List<Decoded>? {
        val def = Pids.defs[pid] ?: return null
        val b = mode01Bytes(raw, pid) ?: return null
        if (b.size < def.bytes.coerceAtMost(2)) return null
        val padded = if (b.size < def.bytes) b + IntArray(def.bytes - b.size) else b
        return def.decode(padded)
    }

    /** Parse supported-PID bitmask reply to 01 00 / 01 20 / 01 40 / 01 60. Returns supported PIDs. */
    fun supported(raw: String, base: Int): Set<Int> {
        val b = mode01Bytes(raw, base) ?: return emptySet()
        if (b.size < 4) return emptySet()
        val out = mutableSetOf<Int>()
        for (i in 0 until 32) {
            val byte = b[i / 8]
            if (byte and (0x80 shr (i % 8)) != 0) out += base + i + 1
        }
        return out
    }

    /** Decode mode 03/07/0A replies ("43 01 33 00 00 …") into codes like P0133. */
    fun dtcs(raw: String, responseMode: String = "43"): List<String> {
        val out = mutableListOf<String>()
        for (line in cleanLines(raw)) {
            var l = line.substringAfter(':', line)
            val idx = l.indexOf(responseMode)
            if (idx < 0) continue
            l = l.substring(idx + 2)
            // CAN replies include a count byte first when the length is odd number of pairs
            if ((l.length / 2) % 2 == 1) l = l.substring(2)
            var i = 0
            while (i + 4 <= l.length) {
                val a = l.substring(i, i + 2).toIntOrNull(16); val b = l.substring(i + 2, i + 4).toIntOrNull(16)
                i += 4
                if (a == null || b == null || (a == 0 && b == 0)) continue
                val letter = "PCBU"[(a shr 6) and 3]
                out += "%c%d%X%02X".format(letter, (a shr 4) and 3, a and 0x0F, b)
            }
        }
        return out.distinct()
    }

    /** Parse "ATRV" reply e.g. "12.6V". */
    fun voltage(raw: String): Double? = Regex("(\\d{1,2}\\.\\d)V?").find(raw.uppercase())?.groupValues?.get(1)?.toDoubleOrNull()
}
