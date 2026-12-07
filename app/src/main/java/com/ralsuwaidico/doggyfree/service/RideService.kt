package com.ralsuwaidico.doggyfree.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.provider.Settings
import com.ralsuwaidico.doggyfree.Engine
import com.ralsuwaidico.doggyfree.MainActivity
import com.ralsuwaidico.doggyfree.sensors.Permissions

/**
 * Keeps sensors, OBD and recording alive with the screen off, and watches charging power
 * (ignition-switched USB) to start and stop the system.
 */
class RideService : Service() {
    private lateinit var engine: Engine

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> { engine.onPowerConnected(); bringToFront(c) }
                Intent.ACTION_POWER_DISCONNECTED -> engine.onPowerDisconnected()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        engine = Engine.get(this)
        engine.start()
        goForeground()
        registerReceiver(power, IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) })
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Riding", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH).setContentTitle("Doggyfree is running")
            .setContentText("Sensors, Bluetooth and ride recording active").setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(open).setOngoing(true).build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (Permissions.hasLocation(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        try { startForeground(1, n, type) } catch (e: Exception) {
            try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) } catch (e2: Exception) { stopSelf() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        runCatching { unregisterReceiver(power) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CH = "ride"
        /** Opening the dashboard from the background needs Samsung's "Appear on top" permission (set in the setup wizard). */
        fun bringToFront(c: Context) {
            if (Settings.canDrawOverlays(c)) runCatching {
                c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        }
    }
}

/** Boot: start the standby service so ignition power can wake the dashboard. */
class IgnitionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val e = Engine.get(c)
        if (!e.settings.value.autoStartOnPower) return
        when (i.action) {
            Intent.ACTION_BOOT_COMPLETED -> e.ensureService()
            Intent.ACTION_POWER_CONNECTED -> { e.ensureService(); e.onPowerConnected() }
            Intent.ACTION_POWER_DISCONNECTED -> e.onPowerDisconnected()
        }
    }
}
