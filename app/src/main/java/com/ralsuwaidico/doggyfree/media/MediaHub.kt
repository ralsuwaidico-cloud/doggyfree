package com.ralsuwaidico.doggyfree.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Notification listener: gives permission to see/control media sessions and read call/message notifications. */
class MediaListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString() ?: return
        val text = extras.getCharSequence("android.text")?.toString() ?: ""
        val cat = sbn.notification.category
        if (cat == android.app.Notification.CATEGORY_CALL || cat == android.app.Notification.CATEGORY_MESSAGE || sbn.packageName == "com.whatsapp") {
            MediaHub.notifications.value = (listOf(PhoneNotification(sbn.postTime, appName(sbn.packageName), title, text, cat == android.app.Notification.CATEGORY_CALL)) + MediaHub.notifications.value).take(30)
        }
    }
    private fun appName(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
}

data class PhoneNotification(val timeMs: Long, val app: String, val title: String, val text: String, val isCall: Boolean)

data class NowPlaying(
    val app: String = "",
    val pkg: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val art: Bitmap? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

data class AudioRoute(val name: String, val type: String, val isBluetooth: Boolean)

/**
 * Media sessions (Spotify, Apple Music, YouTube Music, …) via the official MediaSessionManager,
 * plus spoken warnings routed as navigation-guidance audio (ducks music, no SCO call link, so the
 * iPhone ↔ helmet phone connection is not taken over).
 */
class MediaHub(private val ctx: Context) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now.asStateFlow()
    private val _sessions = MutableStateFlow<List<MediaController>>(emptyList())
    val sessions: StateFlow<List<MediaController>> = _sessions.asStateFlow()
    private var selected: MediaController? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    var warningVolume = 1.0f

    fun hasAccess(): Boolean = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")?.contains(ctx.packageName) == true

    fun openAccessSettings() = ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    fun start() {
        tts = TextToSpeech(ctx) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.UK
                tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            }
        }
        refresh()
    }

    fun stop() { tts?.shutdown(); tts = null }

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(state: PlaybackState?) = update()
    }

    fun refresh() {
        if (!hasAccess()) return
        val list = runCatching { msm.getActiveSessions(ComponentName(ctx, MediaListenerService::class.java)) }.getOrDefault(emptyList())
        _sessions.value = list
        val pick = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: selected?.let { s -> list.firstOrNull { it.packageName == s.packageName } } ?: list.firstOrNull()
        select(pick)
    }

    fun select(c: MediaController?) {
        selected?.unregisterCallback(cb)
        selected = c
        c?.registerCallback(cb)
        update()
    }

    private fun update() {
        val c = selected ?: run { _now.value = NowPlaying(); return }
        val m = c.metadata; val s = c.playbackState
        val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(c.packageName, 0)).toString() }.getOrDefault(c.packageName)
        _now.value = NowPlaying(
            app = label, pkg = c.packageName,
            title = m?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            album = m?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART),
            playing = s?.state == PlaybackState.STATE_PLAYING,
            positionMs = s?.position ?: 0, durationMs = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0,
        )
    }

    fun playPause() { val c = selected ?: return; if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play() }
    fun next() = selected?.transportControls?.skipToNext()
    fun previous() = selected?.transportControls?.skipToPrevious()
    fun volume(up: Boolean) = am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
    fun volumeLevel(): Pair<Int, Int> = am.getStreamVolume(AudioManager.STREAM_MUSIC) to am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    /** Where audio is going right now (helmet if a Bluetooth A2DP sink is connected). */
    fun outputs(): List<AudioRoute> = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map {
        val bt = it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        AudioRoute(it.productName.toString(), typeName(it.type), bt)
    }

    private fun typeName(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth media (A2DP)"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth call (SCO)"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE audio"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio"
        else -> "Other ($t)"
    }

    val helmetConnected: Boolean get() = outputs().any { it.type.startsWith("Bluetooth media") || it.type.startsWith("Bluetooth LE") }

    /** Speak a short message; music is ducked, not stopped. Skipped during a phone call. */
    fun speak(text: String) {
        if (!ttsReady) return
        if (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).build()).build()
        am.requestAudioFocus(req)
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, warningVolume) }
        tts?.speak(text, TextToSpeech.QUEUE_ADD, params, "w${System.nanoTime()}")
        android.os.Handler(ctx.mainLooper).postDelayed({ am.abandonAudioFocusRequest(req) }, 6000)
    }

    companion object {
        val notifications = MutableStateFlow<List<PhoneNotification>>(emptyList())
    }
}
