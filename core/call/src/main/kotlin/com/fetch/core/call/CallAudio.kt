package com.fetch.core.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioRoute { EARPIECE, SPEAKER, WIRED, BLUETOOTH }

data class AudioRoutes(val current: AudioRoute = AudioRoute.EARPIECE, val available: List<AudioRoute> = emptyList())

/** Where a call is heard: takes the audio over for its length and gives it back afterwards. */
class CallAudio(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private val _routes = MutableStateFlow(AudioRoutes())
    val routes: StateFlow<AudioRoutes> = _routes.asStateFlow()

    private var active = false
    private var loud = false
    /** What the user picked by hand; null follows headsets coming and going. */
    private var chosen: AudioRoute? = null
    private var tone: ToneGenerator? = null

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener { }
        .build()

    @Suppress("DEPRECATION")
    private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fetch:call").apply { setReferenceCounted(false) }
    private val near = if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
        power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "fetch:near").apply { setReferenceCounted(false) }
    } else null

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = changed()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = changed()
        private fun changed() {
            if (chosen != null && chosen !in available()) chosen = null
            apply()
        }
    }

    /** [speaker] is where sound goes without a headset: calls to the ear, video and voice rooms out loud. */
    @Synchronized
    fun start(speaker: Boolean) {
        loud = speaker
        if (active) { apply(); return }
        active = true
        chosen = null
        audio.requestAudioFocus(focus)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.registerAudioDeviceCallback(devices, main)
        awake.acquire(12 * 3_600_000L)
        apply()
    }

    @Synchronized
    fun stop() {
        if (!active) return
        active = false
        ringback(false)
        audio.unregisterAudioDeviceCallback(devices)
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else legacy(AudioRoute.EARPIECE)
        audio.mode = AudioManager.MODE_NORMAL
        audio.abandonAudioFocusRequest(focus)
        if (near?.isHeld == true) near.release()
        if (awake.isHeld) awake.release()
        _routes.value = AudioRoutes()
    }

    fun choose(route: AudioRoute) {
        chosen = route
        apply()
    }

    /** Turning the camera on moves the sound to the speaker, unless the user chose otherwise. */
    fun prefer(speaker: Boolean) {
        if (loud == speaker) return
        loud = speaker
        if (active) apply()
    }

    private fun typeOf(d: AudioDeviceInfo): AudioRoute? = when (d.type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioRoute.EARPIECE
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRoute.SPEAKER
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRoute.WIRED
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> AudioRoute.BLUETOOTH
        else -> null
    }

    private fun available(): List<AudioRoute> {
        val list = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        return list.mapNotNull(::typeOf).distinct().sorted().ifEmpty { listOf(AudioRoute.SPEAKER) }
    }

    @Synchronized
    private fun apply() {
        if (!active) return
        val all = available()
        val route = chosen?.takeIf { it in all }
            ?: AudioRoute.BLUETOOTH.takeIf { it in all }
            ?: AudioRoute.WIRED.takeIf { it in all }
            ?: AudioRoute.EARPIECE.takeIf { !loud && it in all }
            ?: AudioRoute.SPEAKER
        if (Build.VERSION.SDK_INT >= 31) {
            audio.availableCommunicationDevices.firstOrNull { typeOf(it) == route }?.let { runCatching { audio.setCommunicationDevice(it) } }
        } else {
            legacy(route)
        }
        _routes.value = AudioRoutes(route, all)
        // Held to the ear, the screen goes dark so a cheek can't press anything.
        if (route == AudioRoute.EARPIECE) near?.takeIf { !it.isHeld }?.acquire(12 * 3_600_000L) else if (near?.isHeld == true) near.release()
    }

    @Suppress("DEPRECATION")
    private fun legacy(route: AudioRoute) {
        if (route == AudioRoute.BLUETOOTH) { audio.startBluetoothSco(); audio.isBluetoothScoOn = true }
        else if (audio.isBluetoothScoOn) { audio.stopBluetoothSco(); audio.isBluetoothScoOn = false }
        audio.isSpeakerphoneOn = route == AudioRoute.SPEAKER
    }

    /** The tone you hear while the other phone rings. */
    @Synchronized
    fun ringback(on: Boolean) {
        if (on == (tone != null)) return
        if (on) {
            tone = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 55) }.getOrNull()?.also { it.startTone(ToneGenerator.TONE_SUP_RINGTONE) }
        } else {
            tone?.let { it.stopTone(); it.release() }
            tone = null
        }
    }
}
