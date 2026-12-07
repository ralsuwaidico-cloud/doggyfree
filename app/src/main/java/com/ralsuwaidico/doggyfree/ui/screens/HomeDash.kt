package com.ralsuwaidico.doggyfree.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.core.Geo
import com.ralsuwaidico.doggyfree.dashboard.Widget
import com.ralsuwaidico.doggyfree.ecu.EcuPhase
import com.ralsuwaidico.doggyfree.ui.*

@Composable
fun StatusStrip(e: Engine) {
    val p = LocalPalette.current
    val ecu by e.ecu.collectAsState()
    val rec by e.recording.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val slots by e.bt.slots.collectAsState()
    val shutdown by e.shutdownAt.collectAsState()
    val tick = rememberTick(1000)
    val gpsOk = remember(tick) { e.reg.value("gps.lat") != null }
    val helmet = slots.firstOrNull { it.category.name == "HELMET_PRIMARY" }?.address?.let { it in audio } == true || e.media.helmetConnected
    val iphone = slots.firstOrNull { it.category.name == "IPHONE" }?.address?.let { it in audio } == true
    @Composable fun dot(label: String, on: Boolean, warn: Boolean = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(if (on) p.normal else if (warn) p.caution else p.dim))
            Label(" $label", size = 13)
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        dot("ECU", ecu?.phase == EcuPhase.POLLING, ecu?.phase == EcuPhase.RECONNECTING || ecu?.phase == EcuPhase.DISCOVERING)
        dot("GPS", gpsOk); dot("Helmet", helmet); dot("iPhone", iphone)
        dot(if (rec.rideId != null) "REC" else "Rec off", rec.rideId != null)
    }
    shutdown?.let { at ->
        Card(Modifier.fillMaxWidth(), highlight = p.caution) {
            Body("Ignition power lost — saving and shutting down in ${((at - tick) / 1000).coerceAtLeast(0)} s", bold = true)
            SmallButton("Keep running") { e.cancelShutdown() }
        }
    }
}

/** Manual SOS: opens an SMS to the emergency contact with the current position (you press Send). */
fun sos(e: Engine, ctx: android.content.Context) {
    val s = e.settings.value
    val f = e.currentFix()
    val pos = f?.let { "My position: ${Geo.formatLatLon(it.lat, it.lon)} https://maps.google.com/?q=${it.lat},${it.lon}" } ?: "Position unavailable (no GPS fix)."
    val body = "SOS from Doggyfree. I need help. $pos"
    val uri = Uri.parse("smsto:" + s.emergencyContactPhone)
    runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, uri).putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    if (f != null) e.markPosition("emergency", "SOS " + Fmt.time(System.currentTimeMillis()))
}

/** Packs widgets of width 1–4 into rows of 4 columns. */
fun pack(widgets: List<Widget>): List<List<Widget>> {
    val rows = mutableListOf<MutableList<Widget>>(); var cur = mutableListOf<Widget>(); var used = 0
    widgets.filter { it.visible }.forEach { w ->
        val ww = w.w.coerceIn(1, 4)
        if (used + ww > 4) { rows += cur; cur = mutableListOf(); used = 0 }
        cur += w; used += ww
    }
    if (cur.isNotEmpty()) rows += cur
    return rows
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DashboardScreen(e: Engine, forcedId: String?, back: () -> Unit, go: (String) -> Unit, extra: (@Composable ColumnScope.() -> Unit)? = null) {
    val p = LocalPalette.current
    val dashboards by e.dashboards.collectAsState()
    val settings by e.settings.collectAsState()
    val rec by e.recording.collectAsState()
    val id = forcedId ?: settings.lastDashboardId
    val dash = dashboards.firstOrNull { it.id == id } ?: dashboards.first()
    val now = rememberTick(200)
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val cellH = if (landscape) 90 else 110
    // burn-in mitigation: shift content by a few pixels every minute
    val shift = if (settings.burnInShift) ((now / 60_000) % 5).toInt() - 2 else 0
    Column(Modifier.fillMaxSize().offset { IntOffset(shift * 2, shift) }) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton("‹") { back() }
            if (forcedId == null) androidx.compose.foundation.lazy.LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(dashboards.size) { i -> val d = dashboards[i]
                    SmallButton(d.name, color = if (d.id == dash.id) p.accent.copy(alpha = 0.45f) else null) { e.updateSettings { it.copy(lastDashboardId = d.id) } } }
            } else Spacer(Modifier.weight(1f))
            SmallButton(if (rec.rideId != null) "■ Stop" else "● Rec", color = if (rec.rideId != null) p.critical.copy(alpha = 0.5f) else null) {
                if (rec.rideId != null) e.stopRecording() else e.startRecording()
            }
        }
        StatusStripCompact(e)
        val pager = rememberPagerState { dash.pages.size }
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pack(dash.pages[page].widgets).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { w -> Box(Modifier.weight(w.w.toFloat())) { WidgetView(e, w, now, cellH) { s -> go(s) } } }
                        val used = row.sumOf { it.w }; if (used < 4) Spacer(Modifier.weight((4 - used).toFloat()))
                    }
                }
                extra?.invoke(this)
            }
        }
        if (dash.pages.size > 1) Label("Page ${pager.currentPage + 1} of ${dash.pages.size} — swipe", Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun StatusStripCompact(e: Engine) {
    val sim by e.simulation.collectAsState()
    if (sim) Text("SIMULATION — not real data", Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFFFF4FD8)).padding(4.dp), color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.Bold)
    Box(Modifier.padding(horizontal = 10.dp)) { StatusStrip(e) }
}
