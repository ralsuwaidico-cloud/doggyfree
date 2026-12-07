package com.ralsuwaidico.doggyfree.diag

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Kinds of events the passive logger records during normal operation. */
enum class DiagKind {
    CONNECTED, DISCONNECTED, UNEXPECTED_DISCONNECT, CONNECT_FAIL, TIMEOUT, RECONNECT_ATTEMPT, RECONNECT_OK, RECONNECT_FAIL,
    BOND_FAIL, DISCOVERY_FAIL, PERMISSION, PROFILE_MISSING, NO_DATA, STALE, INVALID_RESPONSE, NOTIFY_FAIL, AUDIO_ROUTE,
    KEY_EVENT, TEST_RESULT, INFO,
    /** A single ECU request that got no answer in time. Data reliability, not a connection failure. */
    REQUEST_TIMEOUT;

    companion object {
        /** Link-level events. Never throttled, so report counters equal the recorded events exactly. */
        val CONNECTION = setOf(CONNECTED, DISCONNECTED, UNEXPECTED_DISCONNECT, CONNECT_FAIL, TIMEOUT, RECONNECT_ATTEMPT, RECONNECT_OK, RECONNECT_FAIL, BOND_FAIL)
        /** Failed attempts to establish a link (TIMEOUT = connection/discovery timeout). */
        val CONNECT_FAILURES = setOf(CONNECT_FAIL, RECONNECT_FAIL, TIMEOUT)
        val SUCCESSFUL_CONNECTIONS = setOf(CONNECTED, RECONNECT_OK)
        /** Data-quality events (link up, but readings missing, late or invalid). */
        val DATA_ISSUES = setOf(NO_DATA, STALE, INVALID_RESPONSE, NOTIFY_FAIL, REQUEST_TIMEOUT)
    }
}

@Serializable
data class DiagEvent(
    val t: Long,
    /** Device slot id ("obd", "helmet1", …) or "system". */
    val device: String,
    val kind: String,
    val message: String,
    /** Android Bluetooth / GATT status code where one exists. */
    val code: Int? = null,
    val simulated: Boolean = false,
) {
    val isFailure: Boolean get() = kind in FAILURES
    companion object {
        val FAILURES = setOf("UNEXPECTED_DISCONNECT", "CONNECT_FAIL", "TIMEOUT", "RECONNECT_FAIL", "BOND_FAIL", "DISCOVERY_FAIL", "PERMISSION",
            "PROFILE_MISSING", "NO_DATA", "STALE", "INVALID_RESPONSE", "NOTIFY_FAIL", "REQUEST_TIMEOUT")
    }
}

/**
 * Bounded on-device diagnostic log (JSON lines). Appends are cheap; the file is rewritten only when it
 * grows past the limit or holds events older than the retention period. Pure JVM, unit-tested.
 */
class DiagLog(private val file: File, private val maxEvents: Int = 3000, var retentionDays: Int = 30, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val events = ArrayList<DiagEvent>()
    private var appendsSinceCompact = 0
    /** Throttle identical repeated data/info events (same device+kind+message) to one per this many ms. Connection events are never throttled. */
    var repeatWindowMs = 30_000L
    private val lastSeen = HashMap<String, Long>()
    var onEvent: ((DiagEvent) -> Unit)? = null

    init { load() }

    private fun load() {
        if (!file.exists()) return
        file.forEachLine { line -> runCatching { json.decodeFromString(DiagEvent.serializer(), line) }.getOrNull()?.let { events += it } }
        prune(); if (events.isNotEmpty()) rewrite()
    }

    @Synchronized
    fun add(device: String, kind: DiagKind, message: String, code: Int? = null, simulated: Boolean = false): DiagEvent? {
        val now = clock()
        val key = "$device|$kind|$message"
        val last = lastSeen[key]
        if (last != null && now - last < repeatWindowMs && kind !in DiagKind.CONNECTION && kind != DiagKind.KEY_EVENT && kind != DiagKind.TEST_RESULT) return null
        lastSeen[key] = now
        val e = DiagEvent(now, device, kind.name, message.take(500), code, simulated)
        events += e
        runCatching { file.parentFile?.mkdirs(); file.appendText(json.encodeToString(DiagEvent.serializer(), e) + "\n") }
        if (++appendsSinceCompact > maxEvents / 5 || events.size > maxEvents * 1.2) { prune(); rewrite(); appendsSinceCompact = 0 }
        onEvent?.invoke(e)
        return e
    }

    @Synchronized
    fun prune() {
        val cutoff = clock() - retentionDays * 86_400_000L
        events.removeAll { it.t < cutoff }
        while (events.size > maxEvents) events.removeAt(0)
    }

    private fun rewrite() {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(events.joinToString("") { json.encodeToString(DiagEvent.serializer(), it) + "\n" })
            tmp.renameTo(file)
        }
    }

    @Synchronized fun all(): List<DiagEvent> = events.toList()
    @Synchronized fun forDevice(id: String, limit: Int = 50): List<DiagEvent> = events.filter { it.device == id }.takeLast(limit)
    @Synchronized fun failures(id: String? = null, limit: Int = 50): List<DiagEvent> = events.filter { it.isFailure && (id == null || it.device == id) }.takeLast(limit)
    @Synchronized fun clear() { events.clear(); runCatching { file.delete() } }
    val size: Int @Synchronized get() = events.size
}
