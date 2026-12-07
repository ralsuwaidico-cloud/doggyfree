package com.ralsuwaidico.doggyfree.rides

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Ride(
    val id: Long,
    val startMs: Long,
    val endMs: Long?,
    val name: String,
    val notes: String,
    val offroad: Boolean,
    val simulated: Boolean,
    val distanceM: Double,
    val movingMs: Long,
    val stoppedMs: Long,
    val maxSpeed: Double,
    val avgSpeed: Double,
    val elevGain: Double,
    val elevLoss: Double,
    val warnings: Int,
    val interruptions: Int,
)

data class TrackPoint(val t: Long, val lat: Double, val lon: Double, val alt: Double?, val speed: Double?)
data class RideEvent(val t: Long, val type: String, val sensor: String?, val zone: String?, val value: Double?, val peak: Double?, val endT: Long?, val lat: Double?, val lon: Double?, val detail: String)
data class Waypoint(val id: Long, val name: String, val type: String, val lat: Double, val lon: Double, val createdMs: Long)
data class SensorSummary(val sensor: String, val min: Double, val max: Double, val avg: Double, val n: Int)

class RideDb(ctx: Context) : SQLiteOpenHelper(ctx, "doggyfree.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE rides(id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER, name TEXT NOT NULL,
            notes TEXT NOT NULL DEFAULT '', offroad INTEGER NOT NULL DEFAULT 0, simulated INTEGER NOT NULL DEFAULT 0,
            distance_m REAL NOT NULL DEFAULT 0, moving_ms INTEGER NOT NULL DEFAULT 0, stopped_ms INTEGER NOT NULL DEFAULT 0,
            max_speed REAL NOT NULL DEFAULT 0, avg_speed REAL NOT NULL DEFAULT 0, elev_gain REAL NOT NULL DEFAULT 0, elev_loss REAL NOT NULL DEFAULT 0,
            warnings INTEGER NOT NULL DEFAULT 0, interruptions INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE TABLE samples(ride_id INTEGER NOT NULL, t INTEGER NOT NULL, sensor TEXT NOT NULL, value REAL NOT NULL, quality TEXT NOT NULL)")
        db.execSQL("CREATE INDEX samples_idx ON samples(ride_id, sensor, t)")
        db.execSQL("CREATE TABLE track(ride_id INTEGER NOT NULL, t INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, alt REAL, speed REAL)")
        db.execSQL("CREATE INDEX track_idx ON track(ride_id, t)")
        db.execSQL("""CREATE TABLE events(ride_id INTEGER, t INTEGER NOT NULL, type TEXT NOT NULL, sensor TEXT, zone TEXT, value REAL, peak REAL,
            end_t INTEGER, lat REAL, lon REAL, detail TEXT NOT NULL DEFAULT '')""")
        db.execSQL("CREATE TABLE waypoints(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, type TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, created_ms INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun startRide(startMs: Long, simulated: Boolean): Long = writableDatabase.insert("rides", null, ContentValues().apply {
        put("start_ms", startMs); put("simulated", if (simulated) 1 else 0)
        put("name", "Ride " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK).format(java.util.Date(startMs)))
    })

    fun updateRide(id: Long, cv: ContentValues) { writableDatabase.update("rides", cv, "id=?", arrayOf(id.toString())) }

    fun insertSamples(rideId: Long, t: Long, values: List<Triple<String, Double, String>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val st = db.compileStatement("INSERT INTO samples(ride_id,t,sensor,value,quality) VALUES(?,?,?,?,?)")
            for ((s, v, q) in values) { st.clearBindings(); st.bindLong(1, rideId); st.bindLong(2, t); st.bindString(3, s); st.bindDouble(4, v); st.bindString(5, q); st.executeInsert() }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun insertTrack(rideId: Long, p: TrackPoint) {
        writableDatabase.insert("track", null, ContentValues().apply {
            put("ride_id", rideId); put("t", p.t); put("lat", p.lat); put("lon", p.lon); p.alt?.let { put("alt", it) }; p.speed?.let { put("speed", it) }
        })
    }

    fun insertEvent(rideId: Long?, e: RideEvent) {
        writableDatabase.insert("events", null, ContentValues().apply {
            rideId?.let { put("ride_id", it) }; put("t", e.t); put("type", e.type); e.sensor?.let { put("sensor", it) }; e.zone?.let { put("zone", it) }
            e.value?.let { put("value", it) }; e.peak?.let { put("peak", it) }; e.endT?.let { put("end_t", it) }
            e.lat?.let { put("lat", it) }; e.lon?.let { put("lon", it) }; put("detail", e.detail)
        })
    }

    private fun rideFrom(c: android.database.Cursor) = Ride(
        c.getLong(0), c.getLong(1), if (c.isNull(2)) null else c.getLong(2), c.getString(3), c.getString(4), c.getInt(5) == 1, c.getInt(6) == 1,
        c.getDouble(7), c.getLong(8), c.getLong(9), c.getDouble(10), c.getDouble(11), c.getDouble(12), c.getDouble(13), c.getInt(14), c.getInt(15),
    )
    private val rideCols = "id,start_ms,end_ms,name,notes,offroad,simulated,distance_m,moving_ms,stopped_ms,max_speed,avg_speed,elev_gain,elev_loss,warnings,interruptions"

    fun rides(includeSimulated: Boolean, query: String = ""): List<Ride> {
        val where = buildString {
            append("1=1"); if (!includeSimulated) append(" AND simulated=0")
            if (query.isNotBlank()) append(" AND (name LIKE ? OR notes LIKE ?)")
        }
        val args = if (query.isNotBlank()) arrayOf("%$query%", "%$query%") else null
        return readableDatabase.rawQuery("SELECT $rideCols FROM rides WHERE $where ORDER BY start_ms DESC", args).use { c ->
            buildList { while (c.moveToNext()) add(rideFrom(c)) }
        }
    }

    fun ride(id: Long): Ride? = readableDatabase.rawQuery("SELECT $rideCols FROM rides WHERE id=?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) rideFrom(c) else null }

    fun unfinishedRides(): List<Ride> = readableDatabase.rawQuery("SELECT $rideCols FROM rides WHERE end_ms IS NULL", null).use { c -> buildList { while (c.moveToNext()) add(rideFrom(c)) } }

    fun track(id: Long): List<TrackPoint> = readableDatabase.rawQuery("SELECT t,lat,lon,alt,speed FROM track WHERE ride_id=? ORDER BY t", arrayOf(id.toString())).use { c ->
        buildList { while (c.moveToNext()) add(TrackPoint(c.getLong(0), c.getDouble(1), c.getDouble(2), if (c.isNull(3)) null else c.getDouble(3), if (c.isNull(4)) null else c.getDouble(4))) }
    }

    fun lastTrackPoint(id: Long): TrackPoint? = readableDatabase.rawQuery("SELECT t,lat,lon,alt,speed FROM track WHERE ride_id=? ORDER BY t DESC LIMIT 1", arrayOf(id.toString())).use { c ->
        if (c.moveToFirst()) TrackPoint(c.getLong(0), c.getDouble(1), c.getDouble(2), null, null) else null
    }

    fun series(id: Long, sensor: String): List<Pair<Long, Double>> = readableDatabase.rawQuery("SELECT t,value FROM samples WHERE ride_id=? AND sensor=? ORDER BY t", arrayOf(id.toString(), sensor)).use { c ->
        buildList { while (c.moveToNext()) add(c.getLong(0) to c.getDouble(1)) }
    }

    fun maxOf(id: Long, sensor: String): Double? = readableDatabase.rawQuery("SELECT MAX(value) FROM samples WHERE ride_id=? AND sensor=?", arrayOf(id.toString(), sensor)).use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else null
    }

    /** Down-sampled track for list thumbnails. */
    fun trackPreview(id: Long, maxPoints: Int = 80): List<TrackPoint> { val t = track(id); val step = (t.size / maxPoints).coerceAtLeast(1); return t.filterIndexed { i, _ -> i % step == 0 } }

    fun sensorsInRide(id: Long): List<SensorSummary> = readableDatabase.rawQuery("SELECT sensor,MIN(value),MAX(value),AVG(value),COUNT(*) FROM samples WHERE ride_id=? GROUP BY sensor", arrayOf(id.toString())).use { c ->
        buildList { while (c.moveToNext()) add(SensorSummary(c.getString(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getInt(4))) }
    }

    fun valuesAt(id: Long, t: Long): List<Pair<String, Double>> = readableDatabase.rawQuery(
        "SELECT s.sensor, s.value FROM samples s JOIN (SELECT sensor, MAX(t) mt FROM samples WHERE ride_id=? AND t<=? GROUP BY sensor) m ON s.sensor=m.sensor AND s.t=m.mt WHERE s.ride_id=?",
        arrayOf(id.toString(), t.toString(), id.toString())).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getDouble(1)) } }

    fun events(id: Long?): List<RideEvent> {
        val (sql, args) = if (id == null) "SELECT t,type,sensor,zone,value,peak,end_t,lat,lon,detail FROM events ORDER BY t DESC LIMIT 500" to null
        else "SELECT t,type,sensor,zone,value,peak,end_t,lat,lon,detail FROM events WHERE ride_id=? ORDER BY t" to arrayOf(id.toString())
        return readableDatabase.rawQuery(sql, args).use { c ->
            fun d(i: Int) = if (c.isNull(i)) null else c.getDouble(i)
            buildList { while (c.moveToNext()) add(RideEvent(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), d(4), d(5), if (c.isNull(6)) null else c.getLong(6), d(7), d(8), c.getString(9))) }
        }
    }

    fun deleteRide(id: Long) {
        val db = writableDatabase; val a = arrayOf(id.toString())
        db.delete("samples", "ride_id=?", a); db.delete("track", "ride_id=?", a); db.delete("events", "ride_id=?", a); db.delete("rides", "id=?", a)
    }

    fun addWaypoint(name: String, type: String, lat: Double, lon: Double): Long = writableDatabase.insert("waypoints", null, ContentValues().apply {
        put("name", name); put("type", type); put("lat", lat); put("lon", lon); put("created_ms", System.currentTimeMillis())
    })
    fun deleteWaypoint(id: Long) { writableDatabase.delete("waypoints", "id=?", arrayOf(id.toString())) }
    fun waypoints(): List<Waypoint> = readableDatabase.rawQuery("SELECT id,name,type,lat,lon,created_ms FROM waypoints ORDER BY created_ms DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(Waypoint(c.getLong(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4), c.getLong(5))) }
    }

    /** Integrity check used by Device Lab and tests. */
    fun integrityOk(): Boolean = readableDatabase.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" }
}
