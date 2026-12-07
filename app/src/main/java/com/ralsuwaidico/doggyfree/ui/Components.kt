package com.ralsuwaidico.doggyfree.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
        modifier.clip(RoundedCornerShape(8.dp)).background(p.card)
            .then(if (highlight != null) Modifier.border(2.dp, highlight, RoundedCornerShape(8.dp)) else Modifier).padding(10.dp),
        content = content,
    )
}

/** Large glove-friendly button (min 64 dp tall). */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, color: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).background(if (enabled) (color ?: p.cardHi) else p.card)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) p.text else p.dim, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
}

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, color: Color? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(6.dp)).background(color ?: p.cardHi).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) { Text(text, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier.padding(top = 4.dp, bottom = 2.dp), color = LocalPalette.current.dim, style = Type.label.copy(fontSize = 11.sp))
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color? = null, size: Int = 14, bold: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    Text(text, modifier, color = color ?: LocalPalette.current.dim, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, bold: Boolean = false) {
    Text(text, modifier, color = LocalPalette.current.text, fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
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
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Body(title); sub?.let { Label(it, size = 12) } }
        Switch(checked = checked, onCheckedChange = onChange, colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = p.normal, uncheckedThumbColor = Color.White, uncheckedTrackColor = p.cardHi, uncheckedBorderColor = p.cardHi))
    }
}

@Composable
fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(k, Modifier.weight(1f).padding(end = 12.dp))
        Text(v, color = LocalPalette.current.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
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

/** iOS-style segmented control: compact, one selection. */
@Composable
fun Segmented(options: List<String>, selected: String?, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(9.dp)).background(p.cardHi).padding(2.dp)) {
        options.forEach { o ->
            val sel = o == selected
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(7.dp)).background(if (sel) p.card else Color.Transparent).clickable { onSelect(o) },
                contentAlignment = Alignment.Center) {
                Text(o, color = if (sel) p.text else p.dim, fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

/** Compact dropdown selector. */
@Composable
fun Dropdown(current: String, options: List<String>, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    val p = LocalPalette.current
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(9.dp)).background(p.cardHi).clickable { open = true }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(current, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
            Text("▾", color = p.dim, fontSize = 13.sp)
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            options.forEach { o -> androidx.compose.material3.DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onSelect(o) }) }
        }
    }
}

/** Small square icon button (40 dp) for secondary actions. */
@Composable
fun IconChip(symbol: String, active: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.size(40.dp, 36.dp).clip(RoundedCornerShape(9.dp)).background(if (active) p.accent.copy(alpha = 0.25f) else p.cardHi).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) { Text(symbol, color = if (active) p.accent else p.text, fontSize = 15.sp) }
}

/** Status chip used for diagnostic results (text + colour, never colour alone). */
@Composable
fun StatusChip(text: String, color: Color) {
    Text(text, Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp),
        color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}
