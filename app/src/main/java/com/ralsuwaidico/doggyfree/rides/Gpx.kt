package com.ralsuwaidico.doggyfree.rides

import android.content.Context
import android.content.Intent
import android.util.Xml
import androidx.core.content.FileProvider
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class GpxPoint(val lat: Double, val lon: Double, val ele: Double? = null, val name: String? = null)
data class GpxRoute(val name: String, val track: List<GpxPoint>, val waypoints: List<GpxPoint>)

object Gpx {
    private fun iso(t: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun write(name: String, track: List<TrackPoint>, wps: List<Waypoint> = emptyList()): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="Doggyfree" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        wps.forEach { append("""  <wpt lat="${it.lat}" lon="${it.lon}"><name>${esc(it.name)}</name><type>${esc(it.type)}</type></wpt>""").append('\n') }
        append("  <trk><name>${esc(name)}</name><trkseg>\n")
        track.forEach { p ->
            append("""    <trkpt lat="${p.lat}" lon="${p.lon}">""")
            p.alt?.let { append("<ele>%.1f</ele>".format(Locale.US, it)) }
            append("<time>${iso(p.t)}</time></trkpt>\n")
        }
        append("  </trkseg></trk>\n</gpx>\n")
    }

    fun parse(input: InputStream, fallbackName: String): GpxRoute {
        val p = Xml.newPullParser(); p.setInput(input, null)
        val track = mutableListOf<GpxPoint>(); val wps = mutableListOf<GpxPoint>()
        var name: String? = null
        var cur: GpxPoint? = null; var curTag = ""; var text = ""
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    when (p.name) {
                        "trkpt", "rtept", "wpt" -> { curTag = p.name; cur = GpxPoint(p.getAttributeValue(null, "lat").toDouble(), p.getAttributeValue(null, "lon").toDouble()) }
                    }
                    text = ""
                }
                XmlPullParser.TEXT -> text = p.text ?: ""
                XmlPullParser.END_TAG -> when (p.name) {
                    "ele" -> cur = cur?.copy(ele = text.trim().toDoubleOrNull())
                    "name" -> if (cur != null) cur = cur.copy(name = text.trim()) else if (name == null) name = text.trim()
                    "trkpt", "rtept" -> { cur?.let { track += it }; cur = null }
                    "wpt" -> { cur?.let { wps += it }; cur = null }
                }
            }
        }
        return GpxRoute(name ?: fallbackName, track, wps)
    }
}

object Exporter {
    private fun dir(ctx: Context) = File(ctx.filesDir, "exports").apply { mkdirs() }

    fun rideCsv(db: RideDb, id: Long): String {
        val sums = db.sensorsInRide(id).map { it.sensor }.sorted()
        val bySecond = sortedMapOf<Long, HashMap<String, Double>>()
        sums.forEach { s -> db.series(id, s).forEach { (t, v) -> bySecond.getOrPut(t / 1000) { HashMap() }[s] = v } }
        return buildString {
            append("time_utc_s,"); append(sums.joinToString(",")); append('\n')
            bySecond.forEach { (sec, m) -> append(sec); sums.forEach { append(','); m[it]?.let { v -> append(v) } }; append('\n') }
        }
    }

    fun rideJson(db: RideDb, id: Long): String {
        val r = db.ride(id) ?: return "{}"
        val sb = StringBuilder()
        sb.append("{\n  \"ride\": {\"id\": ${r.id}, \"name\": \"${r.name.replace("\"", "'")}\", \"start_ms\": ${r.startMs}, \"end_ms\": ${r.endMs}, \"simulated\": ${r.simulated}, \"offroad\": ${r.offroad}, \"distance_m\": ${r.distanceM}, \"moving_ms\": ${r.movingMs}, \"max_speed_kmh\": ${r.maxSpeed}},\n")
        sb.append("  \"sensors\": {")
        sb.append(db.sensorsInRide(id).joinToString(",") { s -> "\n    \"${s.sensor}\": [" + db.series(id, s.sensor).joinToString(",") { "[${it.first},${it.second}]" } + "]" })
        sb.append("\n  },\n  \"events\": [")
        sb.append(db.events(id).joinToString(",") { "\n    {\"t\": ${it.t}, \"type\": \"${it.type}\", \"sensor\": \"${it.sensor}\", \"zone\": \"${it.zone}\", \"value\": ${it.value}, \"peak\": ${it.peak}, \"end_t\": ${it.endT}, \"lat\": ${it.lat}, \"lon\": ${it.lon}}" })
        sb.append("\n  ]\n}\n")
        return sb.toString()
    }

    fun write(ctx: Context, fileName: String, content: String): File = File(dir(ctx), fileName).apply { writeText(content) }

    fun share(ctx: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
