package com.ralsuwaidico.doggyfree.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.warnings.Limits

data class Series(val label: String, val unit: String, val color: Color, val points: List<Pair<Long, Double>>, val min: Double? = null, val max: Double? = null)

/**
 * Time-series chart with per-series scales (left axis = first series, right axis = second),
 * optional normalised mode, threshold lines + shaded zones for the first series, event markers and a cursor.
 */
@Composable
fun LineChart(
    series: List<Series>,
    startMs: Long,
    endMs: Long,
    modifier: Modifier = Modifier,
    normalized: Boolean = false,
    limits: Limits? = null,
    markers: List<Long> = emptyList(),
    cursorMs: Long? = null,
    onTap: ((Long) -> Unit)? = null,
    onZoomPan: ((zoom: Float, panFraction: Float) -> Unit)? = null,
    compact: Boolean = false,
) {
    val p = LocalPalette.current
    val labelPaint = android.graphics.Paint().apply { color = p.dim.toArgb(); isAntiAlias = true }
    Canvas(
        modifier.fillMaxWidth()
            .pointerInput(startMs, endMs) {
                if (onTap != null) detectTapGestures { o -> onTap(startMs + ((o.x / size.width) * (endMs - startMs)).toLong()) }
            }
            .pointerInput(onZoomPan) {
                if (onZoomPan != null) detectTransformGestures { _, pan, zoom, _ -> onZoomPan(zoom, -pan.x / size.width) }
            },
    ) {
        val w = size.width; val h = size.height
        labelPaint.textSize = (if (compact) 8.sp else 11.sp).toPx()
        val side = (if (compact) 22.dp else 34.dp).toPx()
        val left = side; val right = w - side; val top = 4.dp.toPx(); val bottom = h - (if (compact) 4.dp else 14.dp).toPx()
        val span = (endMs - startMs).coerceAtLeast(1)
        fun x(t: Long) = left + (t - startMs).toFloat() / span * (right - left)

        // ranges
        val ranges = series.map { s ->
            val vals = s.points.map { it.second }
            var lo = s.min ?: vals.minOrNull() ?: 0.0; var hi = s.max ?: vals.maxOrNull() ?: 1.0
            if (vals.isNotEmpty()) { lo = minOf(lo, vals.min()); hi = maxOf(hi, vals.max()) }
            if (hi - lo < 1e-6) { hi += 1; lo -= 1 }
            lo to hi
        }
        fun y(i: Int, v: Double): Float { val (lo, hi) = ranges[i]; return bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top) }

        // threshold zones for first series
        if (limits != null && series.isNotEmpty()) {
            val (lo, hi) = ranges[0]
            fun band(a: Double, b: Double, c: Color) {
                val y1 = y(0, b.coerceIn(lo, hi)); val y2 = y(0, a.coerceIn(lo, hi))
                if (y2 > y1) drawRect(c.copy(alpha = 0.12f), Offset(left, y1), Size(right - left, y2 - y1))
            }
            limits.upperCrit?.let { band(it, hi, p.critical) }
            limits.upperWarn?.let { band(it, limits.upperCrit ?: hi, p.caution) }
            limits.lowerCrit?.let { band(lo, it, p.critical) }
            limits.lowerWarn?.let { band(limits.lowerCrit ?: lo, it, p.caution) }
            listOfNotNull(limits.upperWarn to p.caution, limits.upperCrit to p.critical, limits.lowerWarn to p.caution, limits.lowerCrit to p.critical)
                .forEach { (v, c) -> if (v != null && v in lo..hi) drawLine(c, Offset(left, y(0, v)), Offset(right, y(0, v)), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))) }
        }

        // grid
        for (i in 0..4) { val yy = top + (bottom - top) * i / 4; drawLine(p.line, Offset(left, yy), Offset(right, yy), 1f) }

        // series
        series.forEachIndexed { i, s ->
            if (s.points.size < 2) return@forEachIndexed
            val path = Path()
            var started = false; var prevT = 0L
            s.points.forEach { (t, v) ->
                if (t < startMs - 2000 || t > endMs + 2000) return@forEach
                val yy = if (normalized) { val (lo, hi) = ranges[i]; bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top) } else y(i, v)
                if (!started || t - prevT > 10_000) { path.moveTo(x(t), yy); started = true } else path.lineTo(x(t), yy)
                prevT = t
            }
            drawPath(path, s.color, style = Stroke(width = 4f))
        }

        // axes labels
        drawContext.canvas.nativeCanvas.apply {
            if (normalized) { drawText("100%", 2f, top + 24f, labelPaint); drawText("0%", 2f, bottom, labelPaint) }
            else {
                ranges.getOrNull(0)?.let { (lo, hi) -> labelPaint.color = series[0].color.toArgb(); drawText(fmt(hi), 2f, top + labelPaint.textSize, labelPaint); drawText(fmt(lo), 2f, bottom, labelPaint) }
                if (!compact) ranges.getOrNull(1)?.let { (lo, hi) -> labelPaint.color = series[1].color.toArgb(); drawText(fmt(hi), right + 4f, top + labelPaint.textSize, labelPaint); drawText(fmt(lo), right + 4f, bottom, labelPaint) }
            }
            labelPaint.color = p.dim.toArgb()
            if (!compact) drawText(Fmt.time(startMs), left, h - 2f, labelPaint)
            val endLabel = Fmt.time(endMs)
            if (!compact) drawText(endLabel, right - labelPaint.measureText(endLabel), h - 2f, labelPaint)
        }

        markers.forEach { t -> if (t in startMs..endMs) drawLine(p.critical, Offset(x(t), top), Offset(x(t), bottom), 3f) }
        cursorMs?.let { if (it in startMs..endMs) drawLine(p.text, Offset(x(it), top), Offset(x(it), bottom), 2f) }
    }
}

private fun fmt(v: Double) = if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)

/** One sensor in a stacked chart: its own scale, its own limits, its current reading. */
data class Lane(val series: Series, val limits: Limits?, val current: String, val alert: com.ralsuwaidico.doggyfree.warnings.Zone = com.ralsuwaidico.doggyfree.warnings.Zone.NORMAL)

/** Pure scale helper (unit-tested): the y-range used for a lane. Fixed sensor scale widened to include data and limits. */
object ChartScale {
    fun range(points: List<Double>, fixedMin: Double?, fixedMax: Double?, limits: Limits?): Pair<Double, Double> {
        var lo = fixedMin ?: points.minOrNull() ?: 0.0
        var hi = fixedMax ?: points.maxOrNull() ?: 1.0
        points.minOrNull()?.let { lo = minOf(lo, it) }; points.maxOrNull()?.let { hi = maxOf(hi, it) }
        if (fixedMin == null && fixedMax == null) { val pad = (hi - lo) * 0.1; lo -= pad; hi += pad }
        limits?.let { l -> listOfNotNull(l.upperWarn, l.upperCrit, l.lowerWarn, l.lowerCrit).forEach { lo = minOf(lo, it); hi = maxOf(hi, it) } }
        if (hi - lo < 1e-6) { hi += 1; lo -= 1 }
        return lo to hi
    }
}

/**
 * Apple Health-style stacked chart: every sensor gets its own lane and scale, so sensors with different
 * units never share an axis, and warning/critical bands are drawn only in the lane of the sensor they belong to.
 */
@Composable
fun StackedChart(lanes: List<Lane>, startMs: Long, endMs: Long, modifier: Modifier = Modifier, cursorMs: Long? = null, markers: List<Long> = emptyList(),
                 onTap: ((Long) -> Unit)? = null, onZoomPan: ((Float, Float) -> Unit)? = null, showTime: Boolean = true) {
    val p = LocalPalette.current
    val paint = android.graphics.Paint().apply { isAntiAlias = true }
    Canvas(modifier.fillMaxWidth()
        .pointerInput(startMs, endMs) { if (onTap != null) detectTapGestures { o -> onTap(startMs + ((o.x / size.width) * (endMs - startMs)).toLong()) } }
        .pointerInput(onZoomPan) { if (onZoomPan != null) detectTransformGestures { _, pan, zoom, _ -> onZoomPan(zoom, -pan.x / size.width) } }) {
        if (lanes.isEmpty()) return@Canvas
        val axisW = 30.dp.toPx(); val timeH = if (showTime) 12.dp.toPx() else 0f; val gap = 6.dp.toPx(); val head = 12.dp.toPx()
        val left = 0f; val right = size.width - axisW
        val laneH = (size.height - timeH - gap * (lanes.size - 1)) / lanes.size
        val span = (endMs - startMs).coerceAtLeast(1)
        fun x(t: Long) = left + (t - startMs).toFloat() / span * (right - left)
        paint.textSize = 9.sp.toPx()
        lanes.forEachIndexed { i, lane ->
            val top = i * (laneH + gap); val chartTop = top + head; val bottom = top + laneH
            val s = lane.series
            val visible = s.points.filter { it.first in (startMs - 2000)..(endMs + 2000) }
            val (lo, hi) = ChartScale.range(visible.map { it.second }, s.min, s.max, lane.limits)
            fun y(v: Double) = bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - chartTop)
            // lane header: colour dot, name, current value (+unit) on the right
            drawCircle(s.color, 3.dp.toPx(), Offset(4.dp.toPx(), top + head / 2))
            drawContext.canvas.nativeCanvas.apply {
                paint.color = p.dim.toArgb(); paint.isFakeBoldText = true
                drawText(s.label, 10.dp.toPx(), top + head * 0.8f, paint)
                paint.color = (if (lane.alert == com.ralsuwaidico.doggyfree.warnings.Zone.NORMAL) s.color else p.zone(lane.alert)).toArgb()
                val cur = lane.current + if (s.unit.isNotBlank()) " ${s.unit}" else ""
                drawText(cur, right - paint.measureText(cur), top + head * 0.8f, paint)
                paint.isFakeBoldText = false
            }
            // bands for this sensor only
            lane.limits?.let { l ->
                fun band(a: Double, b: Double, c: Color) { val y1 = y(b.coerceIn(lo, hi)); val y2 = y(a.coerceIn(lo, hi)); if (y2 > y1) drawRect(c.copy(alpha = 0.13f), Offset(left, y1), Size(right - left, y2 - y1)) }
                l.upperCrit?.let { band(it, hi, p.critical) }; l.upperWarn?.let { band(it, l.upperCrit ?: hi, p.caution) }
                l.lowerCrit?.let { band(lo, it, p.critical) }; l.lowerWarn?.let { band(l.lowerCrit ?: lo, it, p.caution) }
                listOf(l.upperWarn to p.caution, l.upperCrit to p.critical, l.lowerWarn to p.caution, l.lowerCrit to p.critical).forEach { (v, c) ->
                    if (v != null) drawLine(c, Offset(left, y(v)), Offset(right, y(v)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                }
            }
            drawLine(p.line, Offset(left, bottom), Offset(right, bottom), 1f)
            drawLine(p.line.copy(alpha = 0.5f), Offset(left, chartTop), Offset(right, chartTop), 1f)
            if (visible.size >= 2) {
                val path = Path(); var started = false; var prevT = 0L
                visible.forEach { (t, v) -> val yy = y(v); if (!started || t - prevT > 10_000) { path.moveTo(x(t), yy); started = true } else path.lineTo(x(t), yy); prevT = t }
                drawPath(path, s.color, style = Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            drawContext.canvas.nativeCanvas.apply {
                paint.color = p.dim.toArgb(); paint.textSize = 8.sp.toPx()
                drawText(fmt(hi), right + 3.dp.toPx(), chartTop + paint.textSize, paint)
                drawText(fmt(lo), right + 3.dp.toPx(), bottom, paint)
                paint.textSize = 9.sp.toPx()
            }
        }
        markers.forEach { t -> if (t in startMs..endMs) drawLine(p.critical, Offset(x(t), 0f), Offset(x(t), size.height - timeH), 1.5.dp.toPx()) }
        cursorMs?.let { if (it in startMs..endMs) drawLine(p.text, Offset(x(it), 0f), Offset(x(it), size.height - timeH), 1.dp.toPx()) }
        if (showTime) drawContext.canvas.nativeCanvas.apply {
            paint.color = p.dim.toArgb(); paint.textSize = 8.sp.toPx()
            val a = Fmt.time(startMs); val b = if (endMs >= System.currentTimeMillis() - 2000) "Now" else Fmt.time(endMs)
            drawText(a, left, size.height - 1f, paint); drawText(b, right - paint.measureText(b), size.height - 1f, paint)
        }
    }
}
