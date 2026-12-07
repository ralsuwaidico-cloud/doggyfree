package com.ralsuwaidico.doggyfree.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.core.Quality
import com.ralsuwaidico.doggyfree.core.SensorDef
import com.ralsuwaidico.doggyfree.core.SensorState
import com.ralsuwaidico.doggyfree.core.DataType

@Composable
fun Card(modifier: Modifier = Modifier, highlight: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(p.card)
            .then(if (highlight != null) Modifier.border(3.dp, highlight, RoundedCornerShape(14.dp)) else Modifier).padding(12.dp),
        content = content,
    )
}

/** Large glove-friendly button (min 64 dp tall). */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, color: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(14.dp)).background(if (enabled) (color ?: p.cardHi) else p.card)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) p.text else p.dim, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
}

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, color: Color? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(color ?: p.cardHi).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) { Text(text, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(vertical = 6.dp), color = LocalPalette.current.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color? = null, size: Int = 14, bold: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    Text(text, modifier, color = color ?: LocalPalette.current.dim, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, bold: Boolean = false) {
    Text(text, modifier, color = LocalPalette.current.text, fontSize = 16.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

@Composable
fun QualityBadge(q: Quality, compact: Boolean = false) {
    val p = LocalPalette.current
    if (q == Quality.LIVE) return
    val text = if (!compact) q.label else when (q) { Quality.SIMULATED -> "SIM"; Quality.ESTIMATED -> "EST"; Quality.CALCULATED -> "CALC"; Quality.STALE -> "STALE"; else -> "N/A" }
    Text(text, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.quality(q).copy(alpha = 0.2f)).padding(horizontal = 6.dp, vertical = 2.dp),
        color = p.quality(q), fontSize = 11.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun ToggleRow(title: String, checked: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Body(title); sub?.let { Label(it) } }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Label(k, Modifier.weight(1f)); Body(v) }
}

object Fmt {
    fun value(def: SensorDef, v: Double?, decimals: Int? = null, text: String? = null): String {
        if (text != null) return text
        if (v == null) return "—"
        if (def.type == DataType.BOOLEAN) return if (v >= 0.5) "ON" else "OFF"
        val d = decimals ?: def.decimals
        return "%.${d}f".format(v)
    }
    fun state(s: SensorState?, now: Long, decimals: Int? = null): String {
        if (s == null) return "—"
        val q = s.effectiveQuality(now)
        if (q == Quality.UNAVAILABLE) return "—"
        return value(s.def, s.reading?.value, decimals, s.reading?.text)
    }
    fun duration(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    fun date(ms: Long): String = java.text.SimpleDateFormat("EEE d MMM yyyy, HH:mm", java.util.Locale.UK).format(java.util.Date(ms))
    fun time(ms: Long): String = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.UK).format(java.util.Date(ms))
}
