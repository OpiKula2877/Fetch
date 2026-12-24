package com.fetch.core.call

import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.media.MediaDevices
import dev.onvoid.webrtc.media.audio.AudioDevice
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioDeviceModuleBase
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.CustomVideoSource
import dev.onvoid.webrtc.media.video.NativeI420Buffer
import dev.onvoid.webrtc.media.video.VideoCaptureCapability
import dev.onvoid.webrtc.media.video.VideoDevice
import dev.onvoid.webrtc.media.video.VideoFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/** The devices calls use: those somebody picked, or what Windows prefers. */
object Media {
    /** For trials: a call without touching a real microphone, camera or speaker. */
    val fake: Boolean = System.getProperty("fetch.fakeMedia") == "true"

    /** Where the choice is kept. It belongs to the computer, not to an account. */
    @Volatile var file: File? = null
        set(value) {
            field = value
            val p = Properties().apply { runCatching { value?.takeIf { it.exists() }?.reader()?.use(::load) } }
            _picked.value = Picked(p.getProperty("microphone"), p.getProperty("speaker"), p.getProperty("camera"))
        }

    /** Devices by name; null is whatever Windows prefers. */
    data class Picked(val microphone: String? = null, val speaker: String? = null, val camera: String? = null)

    private val _picked = MutableStateFlow(Picked())
    val picked: StateFlow<Picked> = _picked.asStateFlow()

    fun pick(p: Picked) {
        _picked.value = p
        val out = Properties()
        p.microphone?.let { out["microphone"] = it }; p.speaker?.let { out["speaker"] = it }; p.camera?.let { out["camera"] = it }
        runCatching { file?.writer()?.use { out.store(it, null) } }
    }

    fun microphones(): List<AudioDevice> = if (fake) emptyList() else runCatching { MediaDevices.getAudioCaptureDevices().orEmpty() }.getOrDefault(emptyList())
    fun speakers(): List<AudioDevice> = if (fake) emptyList() else runCatching { MediaDevices.getAudioRenderDevices().orEmpty() }.getOrDefault(emptyList())
    fun cameras(): List<VideoDevice> = if (fake) emptyList() else runCatching { MediaDevices.getVideoCaptureDevices().orEmpty() }.getOrDefault(emptyList())
    fun pickedCamera(): VideoDevice? = cameras().let { all -> all.firstOrNull { it.name == picked.value.camera } ?: all.firstOrNull() }

    /** The smallest size that is large enough, as close to 16:9 and [fps] pictures a second as the camera has. */
    fun size(device: VideoDevice, height: Int, fps: Int): VideoCaptureCapability {
        val all = runCatching { MediaDevices.getVideoCaptureCapabilities(device).orEmpty() }.getOrDefault(emptyList())
        val wide = all.filter { it.width * 9 == it.height * 16 }.ifEmpty { all }
        val fast = wide.filter { it.frameRate >= minOf(fps, 24) }.ifEmpty { wide }
        return fast.filter { it.height >= height }.minByOrNull { it.height * 100 + abs(it.frameRate - fps) }
            ?: fast.maxByOrNull { it.height } ?: VideoCaptureCapability(1280, 720, 30)
    }

    /** Moving bars, for trials without a camera. */
    class Bars(w: Int, h: Int, fps: Int) {
        val source = CustomVideoSource()
        private val on = AtomicBoolean(true)
        private val worker = thread(name = "fetch-fake-picture", isDaemon = true) {
            var n = 0
            while (on.get()) {
                val b = NativeI420Buffer.allocate(w, h)
                val row = ByteArray(b.strideY) { x -> (((x + n * 6) / 80 % 2) * 150 + 50).toByte() }
                for (r in 0 until h) b.dataY.put(r * b.strideY, row)
                val grey = ByteArray(b.dataU.capacity()) { 128.toByte() }
                b.dataU.put(0, grey); b.dataV.put(0, grey)
                val f = VideoFrame(b, 0, System.nanoTime())
                source.pushFrame(f); f.release()
                n++
                Thread.sleep(1000L / fps)
            }
        }
        fun stop() { on.set(false); worker.join(500); source.dispose() }
    }

    fun audio(): AudioDeviceModuleBase = if (fake) HeadlessAudioDeviceModule() else AudioDeviceModule().also(::point)

    /** Sends sound to the devices picked. */
    fun point(m: AudioDeviceModuleBase) {
        if (fake) return
        (microphones().firstOrNull { it.name == picked.value.microphone } ?: runCatching { MediaDevices.getDefaultAudioCaptureDevice() }.getOrNull())?.let { runCatching { m.setRecordingDevice(it) } }
        (speakers().firstOrNull { it.name == picked.value.speaker } ?: runCatching { MediaDevices.getDefaultAudioRenderDevice() }.getOrNull())?.let { runCatching { m.setPlayoutDevice(it) } }
    }

    fun factory(audio: AudioDeviceModuleBase) = PeerConnectionFactory(audio)
}
