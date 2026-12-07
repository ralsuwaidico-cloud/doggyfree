package com.ralsuwaidico.doggyfree.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.bluetooth.Capability
import com.ralsuwaidico.doggyfree.bluetooth.DeviceCategory
import com.ralsuwaidico.doggyfree.bluetooth.DeviceSlot
import com.ralsuwaidico.doggyfree.bluetooth.GattReport
import com.ralsuwaidico.doggyfree.core.ServiceItem
import com.ralsuwaidico.doggyfree.core.ServiceRecord
import com.ralsuwaidico.doggyfree.ecu.Pids
import com.ralsuwaidico.doggyfree.ui.*
import kotlinx.coroutines.launch

@Composable
fun GarageScreen(e: Engine, back: () -> Unit, diagnostics: Boolean, openMaintenance: () -> Unit) {
    val g by e.garage.collectAsState()
    val ecu by e.ecu.collectAsState()
    val v = g.active
    Screen(if (diagnostics) "Diagnostics" else "Motorcycle garage", back) {
        if (!diagnostics) Card(Modifier.fillMaxWidth()) {
            Title("${v.make} ${v.model}")
            MovingLock(e, "Editing") {
                Column {
                    NumberField("Model year", v.year?.toDouble(), { y -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(year = y?.toInt()) else it }) } }, Modifier.fillMaxWidth())
                    NumberField("Odometer (km)", v.odometerKm, { o -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(odometerKm = o, odometerSetMs = System.currentTimeMillis()) else it }) } }, Modifier.fillMaxWidth())
                    NumberField("Engine hours", v.engineHours, { h -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(engineHours = h ?: 0.0) else it }) } }, Modifier.fillMaxWidth())
                    NumberField("Fuel tank (L)", v.tankLitres, { t -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(tankLitres = t) else it }) } }, Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NumberField("Peak torque Nm", v.peakTorqueNm, { x -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(peakTorqueNm = x) else it }) } }, Modifier.weight(1f))
                        NumberField("@ rpm", v.peakTorqueRpm, { x -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(peakTorqueRpm = x) else it }) } }, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NumberField("Peak power hp", v.peakPowerHp, { x -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(peakPowerHp = x) else it }) } }, Modifier.weight(1f))
                        NumberField("@ rpm", v.peakPowerRpm, { x -> e.updateGarage { gg -> gg.copy(vehicles = gg.vehicles.map { if (it.id == v.id) it.copy(peakPowerRpm = x) else it }) } }, Modifier.weight(1f))
                    }
                }
            }
            Label("Specs: ${v.specSource}. They only feed the estimated torque/power model.", size = 12)
            Label(v.ecuNotes, size = 12)
            if (ecu?.vin?.isNotBlank() == true) KV("VIN read from ECU", ecu!!.vin)
        }
        if (diagnostics) Card(Modifier.fillMaxWidth()) {
            Title("Fault codes (read-only)")
            val s = ecu
            if (s == null) Label("OBD adapter not connected.") else {
                KV("Stored codes", s.dtcs.ifEmpty { listOf("none") }.joinToString())
                KV("Pending codes", s.pendingDtcs.ifEmpty { listOf("none") }.joinToString())
                SmallButton("Read codes again") { e.refreshEcuCodes() }
            }
            Label("Doggyfree never clears fault codes and never changes motorcycle settings. Your original instruments remain authoritative.", size = 12)
        }
        if (diagnostics) Card(Modifier.fillMaxWidth()) {
            Title("Fault & warning history")
            val ev = remember { e.db.events(null).filter { it.type == "warning" || it.type == "interruption" }.take(30) }
            if (ev.isEmpty()) Label("Nothing recorded yet")
            ev.forEach { Label("${Fmt.date(it.t)} — ${it.detail.substringBefore(" | ")}", maxLines = 2) }
        }
        if (diagnostics) Card(Modifier.fillMaxWidth()) {
            Title("Health trends")
            val rides = remember { e.db.rides(false).take(10) }
            if (rides.isEmpty()) Label("Appears after a few recorded rides.")
            rides.forEach { r ->
                val s = remember(r.id) { e.db.sensorsInRide(r.id).associateBy { it.sensor } }
                Label("${Fmt.date(r.startMs)} · coolant max ${s["ecu.coolant"]?.max?.let { "%.0f°C".format(it) } ?: "—"} · battery min ${s["ecu.battery_v"]?.min?.let { "%.1f V".format(it) } ?: "—"}")
            }
        }
        if (!diagnostics) SmallButton("Maintenance schedule", Modifier.fillMaxWidth()) { openMaintenance() }
    }
}

@Composable
fun MaintenanceScreen(e: Engine, back: () -> Unit) {
    val g by e.garage.collectAsState()
    val v = g.active
    val items = g.items[v.id].orEmpty()
    val p = LocalPalette.current
    var editing by remember { mutableStateOf<String?>(null) }
    fun save(list: List<ServiceItem>) = e.updateGarage { it.copy(items = it.items + (v.id to list)) }
    Screen("Maintenance", back) {
        Label("Intervals are empty until you enter them from your owner's manual — Doggyfree does not invent service schedules.")
        Label("Odometer: ${v.odometerKm?.let { "%.0f km".format(it) } ?: "not set (Garage)"}")
        items.forEach { it0 ->
            val due = dueText(it0, v.odometerKm, v.engineHours)
            Card(Modifier.fillMaxWidth().clickable { editing = if (editing == it0.id) null else it0.id }, highlight = if (due.second) p.caution else null) {
                Body(it0.name, bold = true); Label(due.first)
                if (editing == it0.id) {
                    NumberField("Every km", it0.everyKm, { x -> save(items.map { if (it.id == it0.id) it.copy(everyKm = x, intervalSource = "Entered by you") else it }) }, Modifier.fillMaxWidth())
                    NumberField("Every months", it0.everyMonths?.toDouble(), { x -> save(items.map { if (it.id == it0.id) it.copy(everyMonths = x?.toInt(), intervalSource = "Entered by you") else it }) }, Modifier.fillMaxWidth())
                    NumberField("Every engine hours", it0.everyEngineHours, { x -> save(items.map { if (it.id == it0.id) it.copy(everyEngineHours = x, intervalSource = "Entered by you") else it }) }, Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallButton("Done today", Modifier.weight(1f)) {
                            save(items.map { if (it.id == it0.id) it.copy(lastDoneKm = v.odometerKm, lastDoneMs = System.currentTimeMillis(), lastDoneHours = v.engineHours) else it })
                            e.updateGarage { gg -> gg.copy(records = gg.records + ServiceRecord("r" + System.currentTimeMillis(), v.id, System.currentTimeMillis(), v.odometerKm, it0.name, "")) }
                        }
                        SmallButton("Remove item", Modifier.weight(1f)) { save(items.filterNot { it.id == it0.id }) }
                    }
                    Label(it0.intervalSource, size = 12)
                }
            }
        }
        var newName by remember { mutableStateOf("") }
        TextField("New service item", newName) { newName = it }
        SmallButton("Add item", Modifier.fillMaxWidth()) { if (newName.isNotBlank()) { save(items + ServiceItem("s" + System.currentTimeMillis(), newName)); newName = "" } }
        Title("Service records")
        g.records.filter { it.vehicleId == v.id }.sortedByDescending { it.timeMs }.forEach { Label("${Fmt.date(it.timeMs)} · ${it.item}${it.odometerKm?.let { o -> " · %.0f km".format(o) } ?: ""}") }
        Spacer(Modifier.height(40.dp))
    }
}

private fun dueText(i: ServiceItem, odo: Double?, hours: Double): Pair<String, Boolean> {
    if (i.everyKm == null && i.everyMonths == null && i.everyEngineHours == null) return "No interval set" to false
    val parts = mutableListOf<String>(); var due = false
    if (i.everyKm != null && odo != null) { val left = (i.lastDoneKm ?: 0.0) + i.everyKm - odo; parts += if (left <= 0) "due by km" else "%.0f km left".format(left); if (left < i.everyKm * 0.1) due = true }
    if (i.everyMonths != null) { val last = i.lastDoneMs ?: 0L; val dueAt = last + i.everyMonths * 30L * 86_400_000; val days = (dueAt - System.currentTimeMillis()) / 86_400_000
        parts += if (i.lastDoneMs == null) "date of last service unknown" else if (days <= 0) "due by date" else "$days days left"; if (i.lastDoneMs != null && days < 30) due = true }
    if (i.everyEngineHours != null) { val left = (i.lastDoneHours ?: 0.0) + i.everyEngineHours - hours; parts += "%.0f h left".format(left); if (left < 5) due = true }
    return parts.joinToString(" · ") to due
}

@Composable
fun BluetoothScreen(e: Engine, back: () -> Unit, openDiag: (String) -> Unit) {
    val ctx = LocalContext.current
    val slots by e.bt.slots.collectAsState()
    val found by e.bt.found.collectAsState()
    val scanning by e.bt.scanning.collectAsState()
    val audio by e.bt.audioConnected.collectAsState()
    val ecu by e.ecu.collectAsState()
    val history by e.bt.history.collectAsState()
    var assigning by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<GattReport?>(null) }
    var inspecting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val p = LocalPalette.current
    val tick = rememberTick(1000)
    Screen("Bluetooth & devices", back, actions = { androidx.compose.material3.TextButton({ openDiag("") }) { androidx.compose.material3.Text("Diagnostics") } }) {
        if (!e.bt.isEnabled) Card(Modifier.fillMaxWidth(), highlight = p.caution) { Body("Bluetooth is off or permission is missing.") }
        slots.sortedBy { it.priority }.forEach { s ->
            val connected = s.address != null && (s.address in audio || (s.category == DeviceCategory.OBD && ecu?.phase?.name == "POLLING"))
            Card(Modifier.fillMaxWidth().clickable { expanded = if (expanded == s.id) null else s.id }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (connected) p.normal else if (s.address != null) p.caution else p.dim))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        androidx.compose.material3.Text(s.label, color = p.text, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                        androidx.compose.material3.Text("${s.category.title} · ${s.deviceName ?: s.address ?: "no device"}", color = p.dim, fontSize = 11.sp, maxLines = 1)
                    }
                    androidx.compose.material3.Text(if (connected) "Connected" else if (s.address != null) "Not connected" else "Empty",
                        color = if (connected) p.normal else p.dim, fontSize = 11.sp)
                }
                if (expanded == s.id) {
                    SlotDetails(e, s, connected, tick, { assigning = s.id }, { inspecting = true; scope.launch { report = e.bt.inspectGatt(it); inspecting = false } })
                    SmallButton("Diagnose device", Modifier.fillMaxWidth().padding(top = 6.dp), color = p.accent.copy(alpha = 0.25f)) { openDiag(s.id) }
                }
            }
        }
        SmallButton("+ Add device slot", Modifier.fillMaxWidth()) { e.bt.addSlot("Device ${slots.size + 1}") }
        assigning?.let { sid ->
            Card(Modifier.fillMaxWidth(), highlight = p.accent) { Body("Choose a device for ${slots.firstOrNull { it.id == sid }?.label}", bold = true); SmallButton("Cancel") { assigning = null } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BigButton(if (scanning) "Scanning…" else "Scan nearby", Modifier.weight(1f), enabled = !scanning) { e.bt.scan() }
            BigButton("Android Bluetooth settings", Modifier.weight(1f)) { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        found.values.sortedByDescending { it.rssi ?: -200 }.forEach { d ->
            Card(Modifier.fillMaxWidth()) {
                Body(d.name ?: "(no name)", bold = true)
                Label("${d.address} · ${listOfNotNull("Classic".takeIf { d.classic }, "BLE".takeIf { d.ble }).joinToString("+")} · ${d.majorClass} · ${d.rssi?.let { "$it dBm" } ?: "signal n/a"} · ${if (d.bonded) "paired" else "not paired"}")
                if (d.profiles.isNotEmpty()) Label("Profiles: " + d.profiles.joinToString(), size = 12)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    assigning?.let { sid -> SmallButton("Assign here", Modifier.weight(1f), color = p.accent.copy(alpha = 0.4f)) { e.bt.assign(sid, d); assigning = null } }
                    if (!d.bonded) SmallButton("Pair", Modifier.weight(1f)) { e.bt.pair(d.address) }
                    SmallButton("Profiles", Modifier.weight(1f)) { e.bt.fetchProfiles(d.address) }
                    if (d.ble) SmallButton("Inspect BLE", Modifier.weight(1f)) { inspecting = true; scope.launch { report = e.bt.inspectGatt(d.address); inspecting = false } }
                }
            }
        }
        if (inspecting) Label("Inspecting…", bold = true)
        report?.let { r ->
            Card(Modifier.fillMaxWidth()) {
                Title("BLE inspection")
                if (!r.ok) Label(r.error ?: "failed")
                r.manufacturer?.let { KV("Manufacturer", it) }; r.model?.let { KV("Model", it) }; r.battery?.let { KV("Battery", "$it %") }
                KV("Usable capabilities", r.capabilities.joinToString { it.title })
                r.services.forEach { (svc, chars) -> Body(svc, bold = true); chars.forEach { Label("  $it", size = 12) } }
                if (Capability.NONE in r.capabilities) Label("No supported data found. This device's functions are not usable by Doggyfree yet.", color = p.caution)
            }
        }
        Title("Connection history")
        history.takeLast(25).reversed().forEach { h -> Label("${Fmt.date(h.timeMs)} · ${slots.firstOrNull { it.id == h.slotId }?.label ?: h.slotId} · ${h.event}") }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun SlotDetails(e: Engine, s: DeviceSlot, connected: Boolean, now: Long, assign: () -> Unit, inspect: (String) -> Unit) {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextField("Name", s.label) { n -> e.bt.updateSlot(s.id) { it.copy(label = n) } }
        Label("Category", bold = true)
        ChipRow(DeviceCategory.entries.map { it.title }, setOf(s.category.title)) { t -> e.bt.updateSlot(s.id) { it.copy(category = DeviceCategory.entries.first { c -> c.title == t }) } }
        Label("Capabilities", bold = true)
        ChipRow(Capability.entries.map { it.title }, s.capabilities.map { it.title }.toSet()) { t ->
            val c = Capability.entries.first { it.title == t }; e.bt.updateSlot(s.id) { it.copy(capabilities = if (c in it.capabilities) it.capabilities - c else it.capabilities + c) }
        }
        ToggleRow("Connect automatically", s.autoConnect) { a -> e.bt.updateSlot(s.id) { it.copy(autoConnect = a) } }
        ToggleRow("Use BLE (not Classic)", s.useBle) { a -> e.bt.updateSlot(s.id) { it.copy(useBle = a) } }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("Priority ${s.priority}", Modifier.weight(1f))
            SmallButton("Higher") { e.bt.updateSlot(s.id) { it.copy(priority = (it.priority - 1).coerceAtLeast(1)) } }
            SmallButton("Lower") { e.bt.updateSlot(s.id) { it.copy(priority = (it.priority + 1).coerceAtMost(9)) } }
        }
        KV("Last connected", if (s.lastConnectedMs > 0) Fmt.date(s.lastConnectedMs) else "never")
        KV("Connections", s.connections.toString())
        s.address?.let { e.bt.connectedSinceMs(it) }?.let { KV("Connected for", Fmt.duration(System.currentTimeMillis() - it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("Assign device", Modifier.weight(1f)) { assign() }
            if (s.address != null && s.category == DeviceCategory.OBD) {
                if (connected) SmallButton("Disconnect", Modifier.weight(1f)) { e.disconnectEcu() }
                else SmallButton("Connect", Modifier.weight(1f)) { e.connectEcu(s.address, s.useBle) }
            }
            if (s.address != null && s.category != DeviceCategory.OBD) SmallButton("Inspect", Modifier.weight(1f)) { inspect(s.address) }
        }
        if (s.address != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton("Forget", Modifier.weight(1f)) { e.bt.unassign(s.id); e.bt.logEvent(s.id, s.address, "forgotten") }
            SmallButton("Unpair in Android", Modifier.weight(1f)) { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        if (s.id.startsWith("dev") && s.id.length > 4) SmallButton("Delete slot", Modifier.fillMaxWidth()) { e.bt.removeSlot(s.id) }
        Label("Helmets and the iPhone connect through Android's own Bluetooth (media/call profiles); Doggyfree shows and uses those links. Unpairing is done in Android settings.", size = 12)
    }
}

@Composable
fun SensorLibraryScreen(e: Engine, back: () -> Unit, openWarnings: () -> Unit) {
    val now = rememberTick(500)
    val states = e.reg.states.value
    var onlyAvail by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<String?>(null) }
    val ecu by e.ecu.collectAsState()
    Screen("Sensors", back) {
        ToggleRow("Only sensors reporting now", onlyAvail) { onlyAvail = it }
        Label("${states.values.count { it.available }} of ${states.size} sensors have reported data. Quality: Live · Estimated · Calculated · Stale · Unavailable · Simulation.")
        com.ralsuwaidico.doggyfree.core.SensorGroup.entries.forEach { g ->
            val list = states.values.filter { it.def.group == g && (!onlyAvail || it.available) }
            if (list.isEmpty()) return@forEach
            Title(g.title)
            list.forEach { s ->
                val q = s.effectiveQuality(now)
                Card(Modifier.fillMaxWidth().clickable { open = if (open == s.def.id) null else s.def.id }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Body(s.def.name); Label("${s.reading?.sourceDevice ?: s.def.source.title}${if (s.stats.rateHz > 0 && q != com.ralsuwaidico.doggyfree.core.Quality.UNAVAILABLE) " · %.1f Hz".format(s.stats.rateHz) else ""}", size = 12) }
                        Body("${Fmt.state(s, now)} ${s.def.unit}", bold = true)
                        Spacer(Modifier.width(6.dp)); QualityBadge(q)
                    }
                    if (open == s.def.id) {
                        KV("ID", s.def.id); KV("Unit / type", "${s.def.unit.ifBlank { "—" }} / ${s.def.type}")
                        if (s.stats.count > 0) KV("Min / avg / max", "%.2f / %.2f / %.2f".format(s.stats.min, s.stats.avg, s.stats.max))
                        KV("Last update", if (s.stats.lastUpdateMs > 0) Fmt.time(s.stats.lastUpdateMs) else "never")
                        KV("Stale after", "${s.def.staleAfterMs / 1000.0} s")
                        KV("Warning limits", e.warnings.limits(s.def.id)?.let { "set (${it.origin.title})" } ?: "none")
                        KV("Recorded in rides", if (s.available) "yes, while reporting" else "when it starts reporting")
                        if (s.def.id.startsWith("ecu.")) {
                            val pid = Pids.defs.values.firstOrNull { pd -> pd.decode(IntArray(4) { 100 }).any { it.sensorId == s.def.id } }
                            KV("Standard OBD PID", pid?.let { "%02X ${if (ecu?.supportedPids?.contains(it.pid) == true) "(supported by this ECU)" else "(not reported supported)"}".format(it.pid) } ?: "none — manufacturer-specific")
                        }
                        if (s.def.note.isNotBlank()) Label(s.def.note)
                        SmallButton("Edit warning limits") { openWarnings() }
                    }
                }
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}
