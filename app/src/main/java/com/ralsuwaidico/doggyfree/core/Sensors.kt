package com.ralsuwaidico.doggyfree.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/** How trustworthy a value is. Shown on every widget so nothing estimated looks measured. */
enum class Quality(val label: String) {
    LIVE("Live"),
    ESTIMATED("Estimated"),
    CALCULATED("Calculated"),
    UNAVAILABLE("Unavailable"),
    STALE("Stale"),
    SIMULATED("SIMULATION"),
}

enum class SensorGroup(val title: String) {
    ENGINE("Engine"),
    FUEL_ELECTRICAL("Fuel & electrical"),
    ELECTRONICS("Motorcycle electronics"),
    PHONE("Samsung sensors"),
    EXTERNAL("External sensors"),
    RIDE("Ride metrics"),
}

enum class SourceKind(val title: String) { ECU("Motorcycle ECU"), PHONE("Samsung S24"), EXTERNAL("External device"), CALC("Calculated"), SIM("Simulation") }

enum class DataType { NUMBER, BOOLEAN, TEXT }

/** Definition of one sensor. Everything in the app (widgets, graphs, warnings, recording, export) works from these. */
@Serializable
data class SensorDef(
    val id: String,
    val name: String,
    val unit: String,
    val group: SensorGroup,
    val source: SourceKind,
    val type: DataType = DataType.NUMBER,
    val decimals: Int = 0,
    val scaleMin: Double = 0.0,
    val scaleMax: Double = 100.0,
    /** Max age before a value is marked stale. */
    val staleAfterMs: Long = 3_000,
    /** true when the value can only ever be an estimate (e.g. lean angle, horsepower). */
    val estimated: Boolean = false,
    val note: String = "",
)

data class Reading(
    val value: Double?,
    val text: String? = null,
    val timeMs: Long,
    val quality: Quality,
    val sourceDevice: String,
)

/** Rolling statistics kept for every sensor. */
data class SensorStats(
    val min: Double = Double.NaN,
    val max: Double = Double.NaN,
    val sum: Double = 0.0,
    val count: Long = 0,
    val lastUpdateMs: Long = 0,
    /** Measured refresh rate in Hz (exponentially smoothed). */
    val rateHz: Double = 0.0,
) {
    val avg: Double get() = if (count == 0L) Double.NaN else sum / count
}

data class SensorState(
    val def: SensorDef,
    val reading: Reading?,
    val stats: SensorStats,
    val available: Boolean,
) {
    fun effectiveQuality(now: Long): Quality {
        val r = reading ?: return Quality.UNAVAILABLE
        if (r.quality == Quality.SIMULATED) return Quality.SIMULATED
        if (now - r.timeMs > def.staleAfterMs) return Quality.STALE
        return r.quality
    }
}

/** Short history buffer per sensor used by live graphs (historical graphs read the ride database). */
class RingBuffer(private val capacity: Int) {
    private val t = LongArray(capacity)
    private val v = DoubleArray(capacity)
    private var start = 0
    var size = 0; private set

    @Synchronized
    fun add(time: Long, value: Double) {
        val idx = (start + size) % capacity
        t[idx] = time; v[idx] = value
        if (size < capacity) size++ else start = (start + 1) % capacity
    }

    @Synchronized
    fun snapshot(sinceMs: Long): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>(size)
        for (i in 0 until size) {
            val idx = (start + i) % capacity
            if (t[idx] >= sinceMs) out.add(t[idx] to v[idx])
        }
        return out
    }
}

/**
 * Universal sensor registry. Sources publish readings; UI, graphs, warnings and the recorder observe.
 * Sensors only become "available" once a real source has published at least one value for them,
 * so the dashboard editor and graphs automatically pick up anything newly validated in the Device Lab.
 */
class SensorRegistry(private val clock: () -> Long = System::currentTimeMillis) {
    private val defs = LinkedHashMap<String, SensorDef>()
    private val _states = MutableStateFlow<Map<String, SensorState>>(emptyMap())
    val states: StateFlow<Map<String, SensorState>> = _states.asStateFlow()
    private val history = HashMap<String, RingBuffer>()

    /** When true, only SIMULATED readings are accepted, and vice-versa. Keeps simulation out of riding mode. */
    @Volatile var simulationMode: Boolean = false
        private set

    init { SensorCatalog.all.forEach { register(it) } }

    fun register(def: SensorDef) {
        defs[def.id] = def
        _states.update { it + (def.id to (it[def.id]?.copy(def = def) ?: SensorState(def, null, SensorStats(), false))) }
    }

    fun def(id: String): SensorDef? = defs[id]
    fun allDefs(): List<SensorDef> = defs.values.toList()

    fun setSimulationMode(on: Boolean) {
        simulationMode = on
        resetAll()
    }

    fun resetAll() {
        history.clear()
        _states.update { m -> m.mapValues { SensorState(it.value.def, null, SensorStats(), false) } }
    }

    fun markUnavailable(id: String) {
        _states.update { m -> val s = m[id] ?: return@update m; m + (id to s.copy(available = false, reading = null)) }
    }

    /** Publish a value. Returns false when rejected (e.g. simulated value outside simulation mode). */
    fun publish(id: String, value: Double?, quality: Quality, sourceDevice: String, text: String? = null, time: Long = clock()): Boolean {
        val isSim = quality == Quality.SIMULATED
        if (isSim != simulationMode) return false
        val def = defs[id] ?: return false
        if (value != null && (value.isNaN() || value.isInfinite())) return false
        val q = if (def.estimated && quality == Quality.LIVE) Quality.ESTIMATED else quality
        _states.update { m ->
            val old = m[id] ?: SensorState(def, null, SensorStats(), false)
            val st = old.stats
            val dt = if (st.lastUpdateMs > 0) (time - st.lastUpdateMs).coerceAtLeast(1) else 0
            val inst = if (dt > 0) 1000.0 / dt else 0.0
            val rate = if (st.rateHz == 0.0) inst else st.rateHz * 0.8 + inst * 0.2
            val ns = if (value == null) st.copy(lastUpdateMs = time, rateHz = rate) else SensorStats(
                min = if (st.min.isNaN()) value else minOf(st.min, value),
                max = if (st.max.isNaN()) value else maxOf(st.max, value),
                sum = st.sum + value, count = st.count + 1, lastUpdateMs = time, rateHz = rate,
            )
            m + (id to SensorState(def, Reading(value, text, time, q, sourceDevice), ns, true))
        }
        if (value != null) history.getOrPut(id) { RingBuffer(7200) }.add(time, value)
        return true
    }

    fun value(id: String): Double? {
        val s = _states.value[id] ?: return null
        val q = s.effectiveQuality(clock())
        return if (q == Quality.STALE || q == Quality.UNAVAILABLE) null else s.reading?.value
    }

    fun history(id: String, sinceMs: Long): List<Pair<Long, Double>> = history[id]?.snapshot(sinceMs) ?: emptyList()

    fun availableIds(): List<String> = _states.value.filterValues { it.available }.keys.toList()
}
