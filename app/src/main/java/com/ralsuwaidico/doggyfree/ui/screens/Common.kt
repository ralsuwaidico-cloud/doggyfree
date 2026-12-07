package com.ralsuwaidico.doggyfree.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.ui.*
import androidx.compose.material.icons.automirrored.outlined.ArrowBack

fun isMoving(e: Engine): Boolean = (e.reg.value("speed") ?: e.reg.value("gps.speed") ?: 0.0) > e.settings.value.motionLockKmh

@Composable
fun Screen(title: String, back: () -> Unit, scroll: Boolean = true, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val sim by Engine.get(androidx.compose.ui.platform.LocalContext.current).simulation.collectAsState()
    Column(Modifier.fillMaxSize()) {
        if (sim) SimBanner()
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.IconButton(onClick = back) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = p.text)
            }
            Text(title, Modifier.weight(1f), color = p.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            actions()
        }
        val m = Modifier.fillMaxSize().padding(horizontal = 10.dp)
        Column(if (scroll) m.verticalScroll(rememberScrollState()) else m, verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun SimBanner() {
    Text("SIMULATION — not real motorcycle data", Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFFFF4FD8)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
}

@Composable
fun MovingLock(e: Engine, what: String = "This screen", content: @Composable () -> Unit) {
    val tick = rememberTick(1000)
    val moving = remember(tick) { isMoving(e) }
    if (moving) Card(Modifier.fillMaxWidth()) {
        Title("Locked while riding")
        Body("$what is disabled while the motorcycle is moving. Stop to use it.")
    } else content()
}

@Composable
fun NumberField(label: String, value: Double?, onChange: (Double?) -> Unit, modifier: Modifier = Modifier) {
    var text by remember(value) { mutableStateOf(value?.let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() } ?: "") }
    OutlinedTextField(text, { text = it; if (it.isBlank()) onChange(null) else it.toDoubleOrNull()?.let(onChange) }, modifier, label = { Text(label) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

@Composable
fun TextField(label: String, value: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(text, { text = it; onChange(it) }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
}

@Composable
fun ChipRow(options: List<String>, selected: Set<String>, onClick: (String) -> Unit) {
    val p = LocalPalette.current
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(options.size) { i -> val o = options[i]; SmallButton(o, color = if (o in selected) p.accent.copy(alpha = 0.45f) else null) { onClick(o) } }
    }
}
