package com.fetch.core.call

import android.content.Context
import com.fetch.core.model.CallQuality
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.WireJson
import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCBundlePolicy
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCContinualGatheringPolicy
import dev.onvoid.webrtc.RTCDataChannel
import dev.onvoid.webrtc.RTCDataChannelBuffer
import dev.onvoid.webrtc.RTCDataChannelInit
import dev.onvoid.webrtc.RTCDataChannelObserver
import dev.onvoid.webrtc.RTCDataChannelState
import dev.onvoid.webrtc.RTCDegradationPreference
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCIceServer
import dev.onvoid.webrtc.RTCIceTransportPolicy
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.RTCPeerConnectionState
import dev.onvoid.webrtc.RTCRtcpMuxPolicy
import dev.onvoid.webrtc.RTCRtpSender
import dev.onvoid.webrtc.RTCRtpTransceiver
import dev.onvoid.webrtc.RTCRtpTransceiverDirection
import dev.onvoid.webrtc.RTCRtpTransceiverInit
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.RTCStatsReport
import dev.onvoid.webrtc.RTCStatsType
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.MediaType
import dev.onvoid.webrtc.media.audio.AudioOptions
import dev.onvoid.webrtc.media.audio.AudioTrack
import dev.onvoid.webrtc.media.audio.AudioTrackSource
import dev.onvoid.webrtc.media.audio.CustomAudioSource
import dev.onvoid.webrtc.media.video.VideoDesktopSource
import dev.onvoid.webrtc.media.video.VideoDeviceSource
import dev.onvoid.webrtc.media.video.VideoTrack
import kotlinx.coroutines.CompletableDeferred
import com.fetch.windows.Win
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.EglBase
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.PI
import kotlin.math.sin

/** How phones find a way to each other. */
data class IceSetup(
    val stun: List<String> = emptyList(),
    val turnUrl: String = "",
    val turnUser: String = "",
    val turnPassword: String = "",
    /** Only through the TURN server: the other side sees its address instead of ours. */
    val relayOnly: Boolean = false,
) {
    internal fun config() = RTCConfiguration().also { c ->
        c.iceServers = stun.filter { it.isNotBlank() && !relayOnly }.map { url -> RTCIceServer().apply { urls = listOf(url) } } +
            listOfNotNull(turnUrl.takeIf { it.isNotBlank() }?.let { url -> RTCIceServer().apply { urls = listOf(url); username = turnUser; password = turnPassword } })
        c.bundlePolicy = RTCBundlePolicy.MAX_BUNDLE
        c.rtcpMuxPolicy = RTCRtcpMuxPolicy.REQUIRE
        c.continualGatheringPolicy = RTCContinualGatheringPolicy.GATHER_CONTINUALLY
        c.iceTransportPolicy = if (relayOnly) RTCIceTransportPolicy.RELAY else RTCIceTransportPolicy.ALL
    }
}

/** What to show the others: a whole screen or one window, as numbered by Windows. */
data class ScreenGrant(val id: Long, val window: Boolean)

data class PeerVideo(val camera: VideoTrack, val screen: VideoTrack)

/** One measurement of a connection. */
data class Measured(
    val level: Double, val myLevel: Double, val direct: Boolean?, val kbps: Int?,
    val framesIn: Long, val framesOut: Long, val heightIn: Int, val audioPackets: Long,
)

/**
 * The media half of a call: microphone, camera, screen and one WebRTC connection per person. Every offer has the same
 * three places as a phone's, for sound, camera and screen, so the two understand each other.
 */
class RtcEngine(private val context: Context, private val scope: CoroutineScope, val egl: EglBase = EglBase()) : LinkFactory {
    @Volatile var ice = IceSetup()
    @Volatile var quality = CallQuality.AUTO

    private val audioDevice = Media.audio()
    private val factory: PeerConnectionFactory = Media.factory(audioDevice)
    private val hum = if (Media.fake) Hum() else null
    private val audioSource: AudioTrackSource = hum?.source ?: factory.createAudioSource(
        AudioOptions().apply { echoCancellation = true; autoGainControl = true; noiseSuppression = true; highpassFilter = true },
    )
    private val mic: AudioTrack = factory.createAudioTrack("mic", audioSource)

    private val connections = java.util.concurrent.ConcurrentHashMap<String, RtcLink>()

    private val _videos = MutableStateFlow<Map<String, PeerVideo>>(emptyMap())
    /** Person -> the pictures they may send. Which of them are on is told by their [MediaFlags]. */
    val videos: StateFlow<Map<String, PeerVideo>> = _videos.asStateFlow()

    private class Capture(val track: VideoTrack, val height: Int, val fps: Int, val halt: () -> Unit) {
        fun stop() { runCatching(halt); runCatching { track.dispose() } }
    }

    @Volatile private var camera: Capture? = null
    @Volatile private var screen: Capture? = null

    private val _localCamera = MutableStateFlow<VideoTrack?>(null)
    val localCamera: StateFlow<VideoTrack?> = _localCamera.asStateFlow()
    /** A camera on a computer always looks at whoever sits there. */
    val frontCamera: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()

    init {
        scope.launch { var before = Media.picked.value; Media.picked.collect { now -> val was = before; before = now; if (was != now) withContext(Dispatchers.IO) { devicesChanged(was, now) } } }
    }

    // ───────────────────────── our own media ─────────────────────────

    fun setMic(on: Boolean) { mic.isEnabled = on }

    val hasCamera: Boolean get() = Media.fake || Media.cameras().isNotEmpty()

    /** Another microphone or speaker, also in the middle of a call. */
    private fun devicesChanged(before: Media.Picked, now: Media.Picked) {
        if (before.camera != now.camera && camera != null) { stopCamera(); startCamera() }
        if (before.copy(camera = null) != now.copy(camera = null)) runCatching {
            audioDevice.stopRecording(); audioDevice.stopPlayout()
            Media.point(audioDevice)
            if (connections.isNotEmpty()) { audioDevice.initPlayout(); audioDevice.startPlayout(); audioDevice.initRecording(); audioDevice.startRecording() }
        }
    }

    @Synchronized
    fun startCamera(): Boolean {
        if (camera != null) return true
        val tier = if (quality == CallQuality.AUTO) Tier.P720 else QualityLadder.ceiling(quality, connections.size)
        val made = runCatching {
            if (Media.fake) drawn("camera", 1280, 720, tier.fps) else {
                val device = Media.pickedCamera() ?: return false
                val can = Media.size(device, tier.height, tier.fps)
                val source = VideoDeviceSource()
                source.setVideoCaptureDevice(device)
                source.setVideoCaptureCapability(can)
                val track = factory.createVideoTrack("camera", source)
                source.start()
                Capture(track, can.height, can.frameRate) { source.stop(); source.dispose() }
            }
        }.getOrNull() ?: return false
        camera = made
        _localCamera.value = made.track
        connections.values.forEach { it.show() }
        return true
    }

    @Synchronized
    fun stopCamera() {
        val c = camera ?: return
        camera = null
        _localCamera.value = null
        connections.values.forEach { it.show() }
        c.stop()
    }

    fun flipCamera() = Unit

    @Synchronized
    fun startScreen(permission: ScreenGrant, onStopped: () -> Unit): Boolean {
        if (screen != null) return true
        val short = QualityLadder.ceiling(quality, connections.size).height
        screen = runCatching {
            if (Media.fake) drawn("screen", 1920, 1080, SCREEN_FPS) else {
                val source = VideoDesktopSource()
                source.setSourceId(permission.id, permission.window)
                source.setFrameRate(SCREEN_FPS)
                source.setMaxFrameSize(maxOf(1280, short * 16 / 9), maxOf(720, short))
                val track = factory.createVideoTrack("screen", source)
                source.start()
                // Nobody says so when a shared window is closed.
                val watch = if (permission.window) scope.launch { while (Win.exists(permission.id)) delay(1_000); onStopped() } else null
                Capture(track, 0, SCREEN_FPS) { watch?.cancel(); source.stop(); source.dispose() }
            }
        }.getOrNull() ?: return false
        connections.values.forEach { it.show() }
        return true
    }

    @Synchronized
    fun stopScreen() {
        val s = screen ?: return
        screen = null
        connections.values.forEach { it.show() }
        s.stop()
    }

    private fun drawn(name: String, w: Int, h: Int, fps: Int): Capture {
        val bars = Media.Bars(w, h, fps)
        return Capture(factory.createVideoTrack(name, bars.source), h, fps, bars::stop)
    }

    /** A quiet hum in place of a microphone, for trials. */
    private class Hum {
        val source = CustomAudioSource()
        @Volatile private var on = true
        init {
            thread(name = "fetch-fake-mic", isDaemon = true) {
                var n = 0
                var next = System.nanoTime()
                while (on) {
                    val b = ByteArray(960)
                    for (i in 0 until 480) { val v = (sin(2 * PI * 300 * n++ / 48_000) * 9_000).toInt(); b[i * 2] = v.toByte(); b[i * 2 + 1] = (v shr 8).toByte() }
                    runCatching { source.pushAudio(b, 16, 48_000, 1, 480) }
                    next += 10_000_000
                    ((next - System.nanoTime()) / 1_000_000).takeIf { it > 0 }?.let { Thread.sleep(it) }
                }
            }
        }
        fun stop() { on = false; Thread.sleep(30) }
    }

    // ───────────────────────── connections ─────────────────────────

    override fun open(peer: String, offerer: Boolean, events: LinkEvents): Link {
        connections.remove(peer)?.close()
        return RtcLink(peer, offerer, events).also { connections[peer] = it }
    }

    /** What people's sound boards say, on a thread of WebRTC's. */
    @Volatile var onSound: (peer: String, data: ByteArray, binary: Boolean) -> Unit = { _, _, _ -> }

    fun sound(peer: String, data: ByteArray, binary: Boolean) { connections[peer]?.sound(data, binary) }

    /** Asks every connection how it is doing, and lets it adapt its picture. */
    suspend fun measure(adapt: Boolean = true): Map<String, Measured> =
        connections.toMap().mapNotNull { (id, link) ->
            val m = withTimeoutOrNull(1_500) { link.measure() } ?: return@mapNotNull null
            if (adapt) link.adapt(m.kbps, connections.size)
            id to m
        }.toMap()

    /** Ends all media. The engine can be used again for the next call. */
    fun reset() {
        connections.values.toList().forEach { it.close() }
        stopScreen()
        stopCamera()
        mic.isEnabled = true
    }

    fun dispose() {
        reset()
        hum?.stop()
        mic.dispose()
        audioSource.dispose()
        factory.dispose()
        audioDevice.dispose()
    }

    private inner class RtcLink(val peer: String, offerer: Boolean, private val events: LinkEvents) : Link, PeerConnectionObserver {
        private val pc: RTCPeerConnection
        private val channel: RTCDataChannel
        private val board: RTCDataChannel
        private var gathered = CompletableDeferred<Unit>()
        /** Candidates found while the description is still being written travel inside it. */
        private var holding = true
        private val held = mutableListOf<RTCIceCandidate>()
        @Volatile private var closed = false
        @Volatile private var silenced = false
        private var flags: MediaFlags? = null
        private val ladder = QualityLadder()
        private var tier = ladder.tier
        private var senders = emptyMap<Slot, RTCRtpSender>()
        private var places = emptyList<RTCRtpTransceiver>()

        init {
            pc = factory.createPeerConnection(ice.config(), this) ?: throw CallException("Couldn't open a connection")
            channel = pc.createDataChannel("state", RTCDataChannelInit().apply { negotiated = true; id = 1 })
            board = pc.createDataChannel("sounds", RTCDataChannelInit().apply { negotiated = true; id = 2 })
            board.registerObserver(object : RTCDataChannelObserver {
                override fun onBufferedAmountChange(previous: Long) = Unit
                override fun onStateChange() = Unit
                override fun onMessage(buffer: RTCDataChannelBuffer) {
                    if (closed || buffer.data.remaining() > SoundTalk.PIECE) return
                    onSound(peer, ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }, buffer.binary)
                }
            })
            channel.registerObserver(object : RTCDataChannelObserver {
                override fun onBufferedAmountChange(previous: Long) = Unit
                override fun onStateChange() { if (!closed && channel.state == RTCDataChannelState.OPEN) flags?.let(::tell) }
                override fun onMessage(buffer: RTCDataChannelBuffer) {
                    if (buffer.data.remaining() > 1_000) return
                    val text = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }.decodeToString()
                    runCatching { WireJson.decodeFromString(MediaFlags.serializer(), text) }.getOrNull()?.let(events::flags)
                }
            })
            if (offerer) {
                fun both() = RTCRtpTransceiverInit().apply { direction = RTCRtpTransceiverDirection.SEND_RECV; streamIds = listOf("fetch") }
                pc.addTransceiver(MediaType.AUDIO, both())
                pc.addTransceiver(MediaType.VIDEO, both())
                pc.addTransceiver(MediaType.VIDEO, both())
                fill()
            }
        }

        /** Puts our microphone, camera and screen into the three places the offer made. */
        private fun fill() {
            places = pc.transceivers.toList()
            // Start near what a call needs. The usual first guess of 300 kbit/s is a smear for the first seconds.
            pc.setBitrate(null, START_BPS, null)
            if (places.size < 3) throw CallException("Not a Fetch call")
            places.take(3).forEach { it.direction = RTCRtpTransceiverDirection.SEND_RECV }
            senders = Slot.entries.associateWith { places[it.ordinal].sender }
            senders.getValue(Slot.SOUND).replaceTrack(mic)
            show()
            val pictures = PeerVideo(places[1].receiver.track as VideoTrack, places[2].receiver.track as VideoTrack)
            _videos.update { it + (peer to pictures) }
            silence(silenced)
        }

        /** Sends whatever is on right now, in the size this connection can take. */
        @Synchronized
        fun show() {
            if (closed || senders.isEmpty()) return
            senders.getValue(Slot.CAMERA).run { replaceTrack(camera?.track); limit(this, tier, camera?.height ?: 0, false) }
            senders.getValue(Slot.SCREEN).run { replaceTrack(screen?.track); limit(this, tier, 0, true) }
        }

        private fun limit(sender: RTCRtpSender, tier: Tier, captured: Int, isScreen: Boolean) {
            val p = sender.parameters
            if (p.encodings.isNullOrEmpty()) return
            // The size is [QualityLadder]'s job, see the phone's engine.
            p.degradationPreference = RTCDegradationPreference.MAINTAIN_RESOLUTION
            p.encodings.forEach {
                // Small text has to stay sharp, so a shared screen gives up frames before it gives up size.
                it.maxBitrate = (if (isScreen) maxOf(tier.maxKbps, 1_000) else tier.maxKbps) * 1_000
                it.maxFramerate = (if (isScreen) SCREEN_FPS else tier.fps).toDouble()
                it.scaleResolutionDownBy = if (isScreen) 1.0 else maxOf(1.0, captured.toDouble() / tier.height)
            }
            runCatching { sender.parameters = p }
        }

        fun adapt(kbps: Int?, receivers: Int): Tier {
            val next = ladder.next(quality, kbps.takeIf { camera != null || screen != null }, receivers)
            if (next != tier) { tier = next; show() }
            return next
        }

        override suspend fun offer(restart: Boolean): String {
            if (restart) pc.restartIce()
            hold()
            val offer = describe { pc.createOffer(RTCOfferOptions(), it) }
            set { pc.setLocalDescription(offer, it) }
            return written()
        }

        override suspend fun answer(offer: String): String {
            // An offer of ours that was never answered gives way.
            hold()
            set { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.OFFER, offer), it) }
            if (senders.isEmpty()) fill()
            val answer = describe { pc.createAnswer(RTCAnswerOptions(), it) }
            set { pc.setLocalDescription(answer, it) }
            return written()
        }

        override suspend fun accept(answer: String) = set { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.ANSWER, answer), it) }

        private fun hold() {
            gathered = CompletableDeferred()
            synchronized(held) { holding = true; held.clear() }
        }

        /** The description, after giving the first candidates a moment to get into it. */
        private suspend fun written(): String {
            withTimeoutOrNull(GATHER) { gathered.await() }
            val text = (if (closed) null else pc.localDescription?.sdp) ?: throw CallException("The connection closed")
            // Anything that came too late to be in the text goes the usual way.
            val late = synchronized(held) { holding = false; held.filter { it.sdp !in text }.also { held.clear() } }
            late.forEach { events.candidate(IceW(it.sdpMid, it.sdpMLineIndex, it.sdp)) }
            return text
        }

        override fun candidates(list: List<IceW>) {
            if (!closed) list.forEach { runCatching { pc.addIceCandidate(RTCIceCandidate(it.mid.orEmpty(), it.line, it.sdp)) } }
        }

        override fun tell(flags: MediaFlags) {
            this.flags = flags
            if (closed || channel.state != RTCDataChannelState.OPEN) return
            runCatching { channel.send(RTCDataChannelBuffer(ByteBuffer.wrap(WireJson.encodeToString(MediaFlags.serializer(), flags.copy(sounds = true)).toByteArray()), false)) }
        }

        fun sound(data: ByteArray, binary: Boolean) {
            if (!closed && board.state == RTCDataChannelState.OPEN) runCatching { board.send(RTCDataChannelBuffer(ByteBuffer.wrap(data), binary)) }
        }

        override fun silence(on: Boolean) {
            silenced = on
            if (!closed) places.firstOrNull()?.receiver?.track?.isEnabled = !on
        }

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
            }
            connections.remove(peer, this)
            _videos.update { it - peer }
            runCatching { channel.unregisterObserver(); channel.close() }
            runCatching { board.unregisterObserver(); board.close() }
            runCatching { pc.close() }
        }

        suspend fun measure(): Measured? {
            if (closed) return null
            val report = suspendCancellableCoroutine<RTCStatsReport> { c -> pc.getStats { r -> if (c.isActive) c.resume(r) } }
            return read(report)
        }

        private fun read(r: RTCStatsReport): Measured {
            val all = r.stats.values
            fun number(o: Any?) = (o as? Number)?.toDouble() ?: 0.0
            val incoming = all.filter { it.type == RTCStatsType.INBOUND_RTP }
            val sound = incoming.firstOrNull { it.attributes["kind"] == "audio" }
            val picture = incoming.filter { it.attributes["kind"] == "video" }
            val source = all.firstOrNull { it.type == RTCStatsType.MEDIA_SOURCE && it.attributes["kind"] == "audio" }
            val pair = (all.firstOrNull { it.type == RTCStatsType.TRANSPORT }?.attributes?.get("selectedCandidatePairId") as? String)?.let { r.stats[it] }
            val ends = listOfNotNull(pair?.attributes?.get("localCandidateId"), pair?.attributes?.get("remoteCandidateId"))
                .mapNotNull { r.stats[it as String]?.attributes?.get("candidateType") as? String }
            return Measured(
                level = number(sound?.attributes?.get("audioLevel")),
                myLevel = number(source?.attributes?.get("audioLevel")),
                direct = if (ends.isEmpty()) null else "relay" !in ends,
                kbps = pair?.attributes?.get("availableOutgoingBitrate")?.let { (number(it) / 1000).toInt() },
                framesIn = picture.sumOf { number(it.attributes["framesDecoded"]).toLong() },
                framesOut = all.filter { it.type == RTCStatsType.OUTBOUND_RTP && it.attributes["kind"] == "video" }.sumOf { number(it.attributes["framesSent"]).toLong() },
                heightIn = picture.maxOfOrNull { minOf(number(it.attributes["frameHeight"]), number(it.attributes["frameWidth"])).toInt() } ?: 0,
                audioPackets = number(sound?.attributes?.get("packetsReceived")).toLong(),
            )
        }

        override fun onIceCandidate(c: RTCIceCandidate) {
            if (closed) return
            // A public address is what the other side needs most; once there is one, the description can go.
            if (" typ host" !in c.sdp) gathered.complete(Unit)
            if (synchronized(held) { if (holding) held += c; holding }) return
            events.candidate(IceW(c.sdpMid, c.sdpMLineIndex, c.sdp))
        }

        override fun onConnectionChange(s: RTCPeerConnectionState?) {
            if (closed) return
            when (s) {
                RTCPeerConnectionState.CONNECTED -> events.health(Health.UP)
                RTCPeerConnectionState.DISCONNECTED -> events.health(Health.SHAKY)
                RTCPeerConnectionState.FAILED -> events.health(Health.DOWN)
                else -> Unit
            }
        }
    }

    /** Order of the places in every offer. */
    private enum class Slot { SOUND, CAMERA, SCREEN }

    companion object {
        private const val SCREEN_FPS = 15
        const val START_BPS = 800_000
        private const val GATHER = 700L
    }
}

internal suspend fun describe(block: (CreateSessionDescriptionObserver) -> Unit): RTCSessionDescription = suspendCancellableCoroutine { c ->
    block(object : CreateSessionDescriptionObserver {
        override fun onSuccess(d: RTCSessionDescription) { if (c.isActive) c.resume(d) }
        override fun onFailure(e: String?) { if (c.isActive) c.resumeWithException(CallException(e ?: "No description")) }
    })
}

internal suspend fun set(block: (SetSessionDescriptionObserver) -> Unit): Unit = suspendCancellableCoroutine { c ->
    block(object : SetSessionDescriptionObserver {
        override fun onSuccess() { if (c.isActive) c.resume(Unit) }
        override fun onFailure(e: String?) { if (c.isActive) c.resumeWithException(CallException(e ?: "Refused description")) }
    })
}
