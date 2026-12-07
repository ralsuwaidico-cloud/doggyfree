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
