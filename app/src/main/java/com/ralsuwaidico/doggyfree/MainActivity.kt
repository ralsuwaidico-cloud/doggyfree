package com.ralsuwaidico.doggyfree

import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terrain
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ralsuwaidico.doggyfree.core.Appearance
import com.ralsuwaidico.doggyfree.sensors.Permissions
import com.ralsuwaidico.doggyfree.ui.*
import com.ralsuwaidico.doggyfree.ui.ride.*
import com.ralsuwaidico.doggyfree.ui.screens.*
import kotlinx.coroutines.launch

/** The five riding destinations in the bottom strip. */
enum class Tab(val title: String, val icon: ImageVector) {
    RIDE("Ride", Icons.Outlined.Speed), OFFROAD("Off-road", Icons.Outlined.Terrain), RALLY("Rally", Icons.Outlined.Flag),
    GRAPHS("Graphs", Icons.Outlined.ShowChart), HISTORY("History", Icons.Outlined.History),
}

/** Pages opened on top of the riding shell (mostly from Settings). */
enum class Page(val title: String) {
    SETTINGS("Settings"), CUSTOMIZE("Dashboard customization"), PROFILES("Dashboard profiles"), PROFILE_EDITOR("Profile editor"),
    SENSORS("Sensors"), BLUETOOTH("Bluetooth & devices"), NAVPREFS("Navigation"), GRAPHPREFS("Graph preferences"), WARNINGS("Warning & critical limits"),
    MEDIA("Audio & music"), COMMS("Helmet & phone"), GARAGE("Motorcycle garage"), DIAGNOSTICS("Diagnostics"), MAINTENANCE("Maintenance"),
    LAB("Device diagnostics"), ENGINE_LAB("Engine & sensor lab"), DEVICE_DIAG("Device"), RIDE_DETAIL("Ride"), SETUP("Setup"),
}

class MainActivity : ComponentActivity() {
    private lateinit var engine: Engine
    /** Hardware/handlebar keys handled by the visible screen (e.g. rally trip correction). */
    var keyHandler: ((Int) -> Boolean)? = null
    private var startTab: Tab? = null
    private var startPage: Page? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Engine.get(this)
        engine.start()
        engine.ensureService()
        // Test hooks for the automated emulator check (debug builds only; never in the installable release).
        if (BuildConfig.DEBUG) {
            intent.getStringExtra("section")?.let { n ->
                Tab.entries.firstOrNull { it.name == n }?.let { startTab = it }
                Page.entries.firstOrNull { it.name == n }?.let { startPage = it }
                engine.updateSettings { s -> s.copy(setupDone = true) }
            }
            if (intent.getBooleanExtra("sim", false)) {
                engine.setSimulation(true)
                val demo = intent.getIntExtra("demoRides", 0)
                if (demo > 0) engine.scope.launch { repeat(demo) { engine.startRecording(); kotlinx.coroutines.delay(15_000); engine.stopRecording() } }
                else if (intent.getBooleanExtra("rec", false)) engine.startRecording()
            }
            // Writes the full diagnostic report (text + JSON) to app storage so CI can attach a real example from this build.
            if (intent.getBooleanExtra("diagReport", false)) engine.scope.launch {
                kotlinx.coroutines.delay(4_000)
                runCatching {
                    val d = engine.diagCenter.diagnoseAll()
                    java.io.File(filesDir, "diag-report.txt").writeText(engine.diagCenter.reportContent(d, include = false, json = false, fullApp = false))
                    java.io.File(filesDir, "diag-report.json").writeText(engine.diagCenter.reportContent(d, include = false, json = true, fullApp = false))
                }
            }
        }
        setContent { App(engine) }
    }

    override fun onResume() {
        super.onResume()
        if (engine.settings.value.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine.media.refresh()
        engine.bt.refreshAudio()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Buttons from external devices (handlebar remotes) are logged for the remote's diagnostics, with handling latency.
        if (event.device?.isExternal == true) engine.diagCenter.logKey(keyCode, android.os.SystemClock.uptimeMillis() - event.eventTime)
        return if (keyHandler?.invoke(keyCode) == true) true else super.onKeyDown(keyCode, event)
    }

    @Composable
    private fun App(e: Engine) {
        val settings by e.settings.collectAsState()
        var tab by remember { mutableStateOf(startTab ?: Tab.RIDE) }
        val pages = remember { mutableStateListOf<Page>().apply { if (!settings.setupDone) add(Page.SETUP) else startPage?.let { add(it) } } }
        var rideId by remember { mutableLongStateOf(0L) }
        var diagSlot by remember { mutableStateOf(intent.getStringExtra("diagSlot") ?: "obd") }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { e.onPermissionsGranted() }
        LaunchedEffect(Unit) { val m = Permissions.missing(this@MainActivity); if (m.isNotEmpty()) launcher.launch(m.toTypedArray()) }

        val tick = rememberTick(5000)
        val lux = e.reg.value("phone.light")
        val palette = remember(settings.appearance, tick) {
            when (settings.appearance) {
                Appearance.DAY -> DayPalette; Appearance.NIGHT -> NightPalette; Appearance.RED -> RedPalette
                Appearance.AUTO -> if ((lux ?: 0.0) > 2500) DayPalette else NightPalette
            }
        }
        val open: (Page) -> Unit = { pages.add(it) }
        val back: () -> Unit = { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) else if (tab != Tab.RIDE) tab = Tab.RIDE }
        BackHandler(pages.isNotEmpty() || tab != Tab.RIDE) { back() }
        keyHandler = null
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        // Landscape is the mounted riding position: give the dashboard the full height (status bar hidden, swipe to show).
        LaunchedEffect(landscape) {
            val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            if (landscape) {
                c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            } else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }

        DoggyTheme(palette) {
            val p = LocalPalette.current
            Box(Modifier.fillMaxSize().background(p.bg).systemBarsPadding()) {
                val page = pages.lastOrNull()
                if (page != null) {
                    when (page) {
                        Page.SETTINGS -> SettingsHub(e, back, open)
                        Page.CUSTOMIZE -> CustomizeScreen(e, back, open)
                        Page.PROFILES -> DashboardScreen(e, null, back, { })
                        Page.PROFILE_EDITOR -> EditorScreen(e, back)
                        Page.SENSORS -> SensorLibraryScreen(e, back) { open(Page.WARNINGS) }
                        Page.BLUETOOTH -> BluetoothScreen(e, back) { if (it.isBlank()) open(Page.LAB) else { diagSlot = it; open(Page.DEVICE_DIAG) } }
                        Page.NAVPREFS -> NavPrefsScreen(e, back)
                        Page.GRAPHPREFS -> GraphPrefsScreen(e, back)
                        Page.WARNINGS -> WarningLimitsScreen(e, back)
                        Page.MEDIA -> MediaScreen(e, back)
                        Page.COMMS -> CommsScreen(e, back) { open(Page.BLUETOOTH) }
                        Page.GARAGE -> GarageScreen(e, back, diagnostics = false) { open(Page.MAINTENANCE) }
                        Page.DIAGNOSTICS -> GarageScreen(e, back, diagnostics = true) { open(Page.MAINTENANCE) }
                        Page.MAINTENANCE -> MaintenanceScreen(e, back)
                        Page.LAB -> DiagCentreScreen(e, back, { diagSlot = it; open(Page.DEVICE_DIAG) }) { open(Page.ENGINE_LAB) }
                        Page.ENGINE_LAB -> DeviceLabScreen(e, back) { open(Page.BLUETOOTH) }
                        Page.DEVICE_DIAG -> DeviceDiagScreen(e, diagSlot, back)
                        Page.RIDE_DETAIL -> RideDetailScreen(e, rideId, back)
                        Page.SETUP -> SetupScreen(e, this@MainActivity) { e.updateSettings { it.copy(setupDone = true) }; pages.clear(); tab = Tab.RIDE }
                    }
                } else Column(Modifier.fillMaxSize()) {
                    val sim by e.simulation.collectAsState()
                    if (sim) SimBanner()
                    RideHeader(e, compact = landscape, onDiagnostics = { open(Page.LAB) }) { open(Page.SETTINGS) }
                    Spacer(Modifier.height(if (landscape) 2.dp else 6.dp))
                    Box(Modifier.weight(1f)) {
                        when (tab) {
                            Tab.RIDE -> RideDashboard(e, landscape)
                            Tab.OFFROAD -> OffroadTab(e, landscape)
                            Tab.RALLY -> RallyTab(e, landscape) { keyHandler = it }
                            Tab.GRAPHS -> GraphsTab(e)
                            Tab.HISTORY -> HistoryTab(e) { rideId = it; open(Page.RIDE_DETAIL) }
                        }
                    }
                    BottomStrip(tab, landscape) { tab = it }
                }
            }
        }
    }
}

@Composable
fun BottomStrip(current: Tab, compact: Boolean, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    HorizontalDivider(color = p.line, thickness = 1.dp, modifier = Modifier.padding(top = if (compact) 4.dp else 6.dp))
    Row(Modifier.fillMaxWidth().height(if (compact) 38.dp else 56.dp)) {
        Tab.entries.forEach { t ->
            val sel = t == current
            val c = if (sel) p.accent else p.dim
            Column(Modifier.weight(1f).fillMaxHeight().clickable { onSelect(t) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (compact) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(t.icon, null, tint = c, modifier = Modifier.size(18.dp))
                    Text(" " + t.title, color = c, fontSize = 11.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium)
                } else {
                    Icon(t.icon, null, tint = c, modifier = Modifier.size(22.dp))
                    Text(t.title, color = c, fontSize = 10.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}
