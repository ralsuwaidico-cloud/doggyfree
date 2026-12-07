package com.ralsuwaidico.doggyfree

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ralsuwaidico.doggyfree.core.Appearance
import com.ralsuwaidico.doggyfree.sensors.Permissions
import com.ralsuwaidico.doggyfree.ui.*
import com.ralsuwaidico.doggyfree.ui.screens.*

/** Sections of the app. Every one is reachable from Home. */
enum class Section(val title: String) {
    HOME("Home"), DASH("Dashboard"), ROAD("Road"), OFFROAD("Off-road"), RALLY("Rally"), PERFORMANCE("Performance"),
    COMMS("Phone & helmet"), MEDIA("Music"), RIDES("Ride history"), GARAGE("Garage & diagnostics"), MAINTENANCE("Maintenance"),
    BLUETOOTH("Bluetooth devices"), SENSORS("Sensor library"), EDITOR("Dashboard editor"), SETTINGS("Settings & automation"),
    WARNINGS("Warning limits"), LAB("Device Lab"), SETUP("Setup wizard"), RIDE_DETAIL("Ride"),
}

class MainActivity : ComponentActivity() {
    private lateinit var engine: Engine
    /** Hardware/handlebar keys handled by the visible screen (e.g. rally trip correction). */
    var keyHandler: ((Int) -> Boolean)? = null
    private var startSection: Section? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Engine.get(this)
        engine.start()
        engine.ensureService()
        // Test hooks for the automated emulator check (debug builds only; never in the installable release).
        if (BuildConfig.DEBUG) {
            intent.getStringExtra("section")?.let { n -> Section.entries.firstOrNull { it.name == n }?.let { startSection = it; engine.updateSettings { s -> s.copy(setupDone = true) } } }
            if (intent.getBooleanExtra("sim", false)) { engine.setSimulation(true); if (intent.getBooleanExtra("rec", false)) engine.startRecording() }
        }
        setContent { App(engine) }
    }

    override fun onResume() {
        super.onResume()
        if (engine.settings.value.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine.media.refresh()
        engine.bt.refreshAudio()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        if (keyHandler?.invoke(keyCode) == true) true else super.onKeyDown(keyCode, event)

    @Composable
    private fun App(e: Engine) {
        val settings by e.settings.collectAsState()
        val stack = remember { mutableStateListOf(startSection ?: if (settings.setupDone) Section.HOME else Section.SETUP) }
        var rideId by remember { mutableLongStateOf(0L) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { e.onPermissionsGranted() }
        LaunchedEffect(Unit) { val m = Permissions.missing(this@MainActivity); if (m.isNotEmpty()) launcher.launch(m.toTypedArray()) }

        val lux = e.reg.value("phone.light")
        val tick = rememberTick(5000)
        val palette = remember(settings.appearance, tick) {
            when (settings.appearance) {
                Appearance.DAY -> DayPalette; Appearance.NIGHT -> NightPalette; Appearance.RED -> RedPalette
                Appearance.AUTO -> if ((lux ?: 0.0) > 2500) DayPalette else NightPalette
            }
        }
        val go: (Section) -> Unit = { s -> if (s == Section.HOME) { stack.clear(); stack.add(Section.HOME) } else stack.add(s) }
        BackHandler(stack.size > 1) { stack.removeAt(stack.lastIndex) }
        keyHandler = null

        DoggyTheme(palette) {
            val p = LocalPalette.current
            Box(Modifier.fillMaxSize().background(p.bg).systemBarsPadding()) {
                val back = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
                when (stack.last()) {
                    Section.HOME -> HomeScreen(e, go)
                    Section.DASH -> DashboardScreen(e, null, back, go)
                    Section.ROAD -> RoadScreen(e, back, go)
                    Section.OFFROAD -> OffroadScreen(e, back)
                    Section.RALLY -> RallyScreen(e, back) { keyHandler = it }
                    Section.PERFORMANCE -> PerformanceScreen(e, back)
                    Section.COMMS -> CommsScreen(e, back, go)
                    Section.MEDIA -> MediaScreen(e, back)
                    Section.RIDES -> RidesScreen(e, back) { rideId = it; go(Section.RIDE_DETAIL) }
                    Section.RIDE_DETAIL -> RideDetailScreen(e, rideId, back)
                    Section.GARAGE -> GarageScreen(e, back, go)
                    Section.MAINTENANCE -> MaintenanceScreen(e, back)
                    Section.BLUETOOTH -> BluetoothScreen(e, back)
                    Section.SENSORS -> SensorLibraryScreen(e, back, go)
                    Section.EDITOR -> EditorScreen(e, back)
                    Section.SETTINGS -> SettingsScreen(e, back, go)
                    Section.WARNINGS -> WarningLimitsScreen(e, back)
                    Section.LAB -> DeviceLabScreen(e, back, go)
                    Section.SETUP -> SetupScreen(e, this@MainActivity) { e.updateSettings { it.copy(setupDone = true) }; stack.clear(); stack.add(Section.HOME) }
                }
            }
        }
    }
}
