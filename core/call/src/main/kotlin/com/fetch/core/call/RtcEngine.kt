package com.fetch.core.call

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import com.fetch.core.model.CallQuality
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** How phones find a way to each other. */
data class IceSetup(
    val stun: List<String> = emptyList(),
    val turnUrl: String = "",
    val turnUser: String = "",
    val turnPassword: String = "",
    /** Only through the TURN server: the other side sees its address instead of ours. */
    val relayOnly: Boolean = false,
) {
    internal fun config(): PeerConnection.RTCConfiguration {
        val servers = stun.filter { it.isNotBlank() && !relayOnly }.mapNotNull { url ->
            runCatching { PeerConnection.IceServer.builder(url).createIceServer() }.getOrNull()
        } + listOfNotNull(
            turnUrl.takeIf { it.isNotBlank() }?.let { url ->
                runCatching { PeerConnection.IceServer.builder(url).setUsername(turnUser).setPassword(turnPassword).createIceServer() }.getOrNull()
            },
        )
        return PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = if (relayOnly) PeerConnection.IceTransportsType.RELAY else PeerConnection.IceTransportsType.ALL
            keyType = PeerConnection.KeyType.ECDSA
        }
    }
}

/** Android's answer to its own "share your screen?" question. */
typealias ScreenGrant = Intent

data class PeerVideo(val camera: VideoTrack, val screen: VideoTrack)

/** One measurement of a connection. */
data class Measured(
    val level: Double, val myLevel: Double, val direct: Boolean?, val kbps: Int?,
    val framesIn: Long, val framesOut: Long, val heightIn: Int, val audioPackets: Long,
)

/**
 * The media half of a call: microphone, camera, screen and one WebRTC connection per person.
 *
 * Every connection is set up once with room for sound, camera and screen. Turning the camera on later only
 * puts a picture into a place that's already there, so nothing has to be negotiated again and it is instant.
 */
class RtcEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    val egl: EglBase = EglBase.create(),
) : LinkFactory {
    @Volatile var ice = IceSetup()
    @Volatile var quality = CallQuality.AUTO

    private val audioDevice = JavaAudioDeviceModule.builder(context)
        .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        .setUseHardwareAcousticEchoCanceler(JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported())
        .setUseHardwareNoiseSuppressor(JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported())
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        .createAudioDeviceModule()

    private val factory: PeerConnectionFactory

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDevice)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private val audioSource: AudioSource = factory.createAudioSource(
        MediaConstraints().apply {
            listOf("googEchoCancellation", "googAutoGainControl", "googNoiseSuppression", "googHighpassFilter")
                .forEach { mandatory.add(MediaConstraints.KeyValuePair(it, "true")) }
        },
    )
    private val mic: AudioTrack = factory.createAudioTrack("mic", audioSource)

    private val connections = java.util.concurrent.ConcurrentHashMap<String, RtcLink>()

    private val _videos = MutableStateFlow<Map<String, PeerVideo>>(emptyMap())
    /** Person -> the pictures they may send. Which of them are on is told by their [MediaFlags]. */
    val videos: StateFlow<Map<String, PeerVideo>> = _videos.asStateFlow()

    private class Capture(val capturer: VideoCapturer, val source: VideoSource, val track: VideoTrack, val helper: SurfaceTextureHelper) {
        fun stop() {
            runCatching { capturer.stopCapture() }
            capturer.dispose()
            track.dispose()
            source.dispose()
            helper.dispose()
        }
    }

    @Volatile private var camera: Capture? = null
    @Volatile private var screen: Capture? = null
    private var cameraTier = Tier.P720

    private val _localCamera = MutableStateFlow<VideoTrack?>(null)
    val localCamera: StateFlow<VideoTrack?> = _localCamera.asStateFlow()
    private val _front = MutableStateFlow(true)
    val frontCamera: StateFlow<Boolean> = _front.asStateFlow()

    // ───────────────────────── our own media ─────────────────────────

    fun setMic(on: Boolean) { mic.setEnabled(on) }

    val hasCamera: Boolean get() = runCatching { Camera2Enumerator(context).deviceNames.isNotEmpty() }.getOrDefault(false)

    @Synchronized
    fun startCamera(): Boolean {
        if (camera != null) return true
        val cameras = Camera2Enumerator(context)
        val names = runCatching { cameras.deviceNames.toList() }.getOrDefault(emptyList())
        val name = names.firstOrNull { cameras.isFrontFacing(it) == _front.value } ?: names.firstOrNull() ?: return false
        _front.value = cameras.isFrontFacing(name)
        cameraTier = if (quality == CallQuality.AUTO) Tier.P720 else QualityLadder.ceiling(quality, connections.size)
        val made = capture("camera", cameras.createCapturer(name, null), cameraTier, false)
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

    fun flipCamera() {
        val c = camera?.capturer as? CameraVideoCapturer ?: return
        c.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(front: Boolean) { _front.value = front }
            override fun onCameraSwitchError(error: String?) = Unit
        })
    }

    /** [permission] is the answer to Android's own "share your screen?" question. */
    @Synchronized
    fun startScreen(permission: ScreenGrant, onStopped: () -> Unit): Boolean {
        if (screen != null) return true
        val capturer = ScreenCapturerAndroid(permission, object : MediaProjection.Callback() {
            override fun onStop() = onStopped()
        })
        val made = runCatching { capture("screen", capturer, QualityLadder.ceiling(quality, connections.size), true) }.getOrNull() ?: return false
        screen = made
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

    /** Cameras only offer some sizes and give the nearest one. This brings it to the size we asked for. */
    private fun VideoSource.fit(tier: Tier) = adaptOutputFormat(tier.height * 16 / 9, tier.height, tier.fps)

    private fun capture(name: String, capturer: VideoCapturer, tier: Tier, isScreen: Boolean): Capture {
        val helper = SurfaceTextureHelper.create("fetch-$name", egl.eglBaseContext)
        val source = factory.createVideoSource(isScreen)
        capturer.initialize(helper, context, source.capturerObserver)
        if (isScreen) {
            val (w, h) = screenSize(tier.height)
            capturer.startCapture(w, h, SCREEN_FPS)
        } else {
            source.fit(tier)
            capturer.startCapture(tier.height * 16 / 9, tier.height, tier.fps)
        }
        return Capture(capturer, source, factory.createVideoTrack(name, source), helper)
    }

    /** The screen's own shape, with its short side at most [short]. Encoders want even numbers. */
    private fun screenSize(short: Int): Pair<Int, Int> {
        val wm = context.getSystemService(WindowManager::class.java)
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
        val scale = minOf(1f, short.toFloat() / minOf(w, h))
        return ((w * scale).toInt() / 16 * 16) to ((h * scale).toInt() / 16 * 16)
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
    suspend fun measure(adapt: Boolean = true): Map<String, Measured> {
        val tiers = mutableListOf<Tier>()
        val out = connections.toMap().mapNotNull { (id, link) ->
            val m = withTimeoutOrNull(1_500) { link.measure() } ?: return@mapNotNull null
            if (adapt) tiers += link.adapt(m.kbps, connections.size)
            id to m
        }.toMap()
        // There is no point in capturing more than the best connection takes.
        val best = tiers.maxOrNull()
        val cam = camera
        if (best != null && cam != null) {
            val wanted = maxOf(best, Tier.P360)
            if (wanted != cameraTier) {
                cameraTier = wanted
                cam.source.fit(wanted)
                runCatching { cam.capturer.changeCaptureFormat(wanted.height * 16 / 9, wanted.height, wanted.fps) }
                connections.values.forEach { it.show() }
            }
        }
        return out
    }

    /** Ends all media. The engine can be used again for the next call. */
    fun reset() {
        connections.values.toList().forEach { it.close() }
        stopScreen()
        stopCamera()
        _front.value = true
        mic.setEnabled(true)
    }

    fun dispose() {
        reset()
        mic.dispose()
        audioSource.dispose()
        factory.dispose()
        audioDevice.release()
        egl.release()
    }

    private inner class RtcLink(val peer: String, offerer: Boolean, private val events: LinkEvents) : Link, PeerConnection.Observer {
        private val pc: PeerConnection
        private val channel: DataChannel
        private val board: DataChannel
        private var gathered = CompletableDeferred<Unit>()
        /** Candidates found while the description is still being written travel inside it. */
        private var holding = true
        private val held = mutableListOf<IceCandidate>()
        @Volatile private var closed = false
        @Volatile private var silenced = false
        private var flags: MediaFlags? = null
        private val ladder = QualityLadder()
        private var tier = ladder.tier
        private var senders = emptyMap<Slot, RtpSender>()
        /** Asked for once only: WebRTC retires the objects it gave out before whenever it's asked again. */
        private var places = emptyList<RtpTransceiver>()

        init {
            pc = factory.createPeerConnection(ice.config(), this) ?: throw CallException("Couldn't open a connection")
            channel = pc.createDataChannel("state", DataChannel.Init().apply { negotiated = true; id = 1 })
            board = pc.createDataChannel("sounds", DataChannel.Init().apply { negotiated = true; id = 2 })
            board.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) = Unit
                override fun onStateChange() = Unit
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (closed || buffer.data.remaining() > SoundTalk.PIECE) return
                    onSound(peer, ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }, buffer.binary)
                }
            })
            channel.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) = Unit
                override fun onStateChange() { if (!closed && channel.state() == DataChannel.State.OPEN) flags?.let(::tell) }
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (buffer.data.remaining() > 1_000) return
                    val text = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }.decodeToString()
                    runCatching { WireJson.decodeFromString(MediaFlags.serializer(), text) }.getOrNull()?.let(events::flags)
                }
            })
            if (offerer) {
                val both = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, listOf("fetch"))
                pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, both)
                pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, both)
                pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, both)
                fill()
            }
        }

        /** Puts our microphone, camera and screen into the three places the offer made. */
        private fun fill() {
            places = pc.transceivers
            // Start near what a call needs. The usual first guess of 300 kbit/s is a smear for the first seconds.
            pc.setBitrate(null, START_BPS, null)
            if (places.size < 3) throw CallException("Not a Fetch call")
            places.take(3).forEach { it.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV }
            senders = Slot.entries.associateWith { places[it.ordinal].sender }
            senders.getValue(Slot.SOUND).setTrack(mic, false)
            show()
            val pictures = PeerVideo(places[1].receiver.track() as VideoTrack, places[2].receiver.track() as VideoTrack)
            _videos.update { it + (peer to pictures) }
            silence(silenced)
        }

        /** Sends whatever is on right now, in the size this connection can take. */
        @Synchronized
        fun show() {
            if (closed || senders.isEmpty()) return
            senders.getValue(Slot.CAMERA).run { setTrack(camera?.track, false); limit(this, tier, cameraTier.height, false) }
            senders.getValue(Slot.SCREEN).run { setTrack(screen?.track, false); limit(this, tier, 0, true) }
        }

        private fun limit(sender: RtpSender, tier: Tier, captured: Int, isScreen: Boolean) {
            val p = sender.parameters
            if (p.encodings.isEmpty()) return
            // The size is [QualityLadder]'s job. Left to itself WebRTC halves it on the first slow second and,
            // with few frames coming from a dark camera, takes half a minute to give it back.
            p.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            p.encodings.forEach {
                // Small text has to stay sharp, so a shared screen gives up frames before it gives up size.
                it.maxBitrateBps = (if (isScreen) maxOf(tier.maxKbps, 1_000) else tier.maxKbps) * 1_000
                it.maxFramerate = if (isScreen) SCREEN_FPS else tier.fps
                it.scaleResolutionDownBy = if (isScreen) 1.0 else maxOf(1.0, captured.toDouble() / tier.height)
            }
            sender.parameters = p
        }

        fun adapt(kbps: Int?, receivers: Int): Tier {
            val next = ladder.next(quality, kbps.takeIf { camera != null || screen != null }, receivers)
            if (next != tier) { tier = next; show() }
            return next
        }

        override suspend fun offer(restart: Boolean): String {
            if (restart) pc.restartIce()
            hold()
            val offer = describe { pc.createOffer(it, MediaConstraints()) }
            set { pc.setLocalDescription(it, offer) }
            return written()
        }

        override suspend fun answer(offer: String): String {
            // An offer of ours that was never answered gives way.
            hold()
            set { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
            if (senders.isEmpty()) fill()
            val answer = describe { pc.createAnswer(it, MediaConstraints()) }
            set { pc.setLocalDescription(it, answer) }
            return written()
        }

        override suspend fun accept(answer: String) = set { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }

        private fun hold() {
            gathered = CompletableDeferred()
            synchronized(held) { holding = true; held.clear() }
        }

        /** The description, after giving the first candidates a moment to get into it. */
        private suspend fun written(): String {
            withTimeoutOrNull(GATHER) { gathered.await() }
            val text = pc.localDescription?.description ?: throw CallException("The connection closed")
            // Anything that came too late to be in the text goes the usual way.
            val late = synchronized(held) { holding = false; held.filter { it.sdp !in text }.also { held.clear() } }
            late.forEach { events.candidate(IceW(it.sdpMid, it.sdpMLineIndex, it.sdp)) }
            return text
        }

        override fun candidates(list: List<IceW>) {
            if (!closed) list.forEach { pc.addIceCandidate(IceCandidate(it.mid, it.line, it.sdp)) }
        }

        override fun tell(flags: MediaFlags) {
            this.flags = flags
            if (closed || channel.state() != DataChannel.State.OPEN) return
            channel.send(DataChannel.Buffer(ByteBuffer.wrap(WireJson.encodeToString(MediaFlags.serializer(), flags.copy(sounds = true)).toByteArray()), false))
        }

        fun sound(data: ByteArray, binary: Boolean) {
            if (!closed && board.state() == DataChannel.State.OPEN) board.send(DataChannel.Buffer(ByteBuffer.wrap(data), binary))
        }

        override fun silence(on: Boolean) {
            silenced = on
            if (!closed) places.firstOrNull()?.receiver?.track()?.setEnabled(!on)
        }

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
            }
            connections.remove(peer, this)
            _videos.update { it - peer }
            channel.unregisterObserver()
            channel.close()
            board.unregisterObserver()
            board.close()
            pc.dispose()
        }

        suspend fun measure(): Measured? {
            if (closed) return null
            val report = suspendCancellableCoroutine<RTCStatsReport> { c -> pc.getStats { r -> if (c.isActive) c.resume(r) } }
            return read(report)
        }

        private fun read(r: RTCStatsReport): Measured {
            val all = r.statsMap.values
            fun number(o: Any?) = (o as? Number)?.toDouble() ?: 0.0
            val incoming = all.filter { it.type == "inbound-rtp" }
            val sound = incoming.firstOrNull { it.members["kind"] == "audio" }
            val picture = incoming.filter { it.members["kind"] == "video" }
            val source = all.firstOrNull { it.type == "media-source" && it.members["kind"] == "audio" }
            val pairId = all.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId") as? String
            val pair = pairId?.let { r.statsMap[it] }
            val ends = listOfNotNull(pair?.members?.get("localCandidateId"), pair?.members?.get("remoteCandidateId"))
                .mapNotNull { r.statsMap[it as String]?.members?.get("candidateType") as? String }
            return Measured(
                level = number(sound?.members?.get("audioLevel")),
                myLevel = number(source?.members?.get("audioLevel")),
                direct = if (ends.isEmpty()) null else "relay" !in ends,
                kbps = pair?.members?.get("availableOutgoingBitrate")?.let { (number(it) / 1000).toInt() },
                framesIn = picture.sumOf { number(it.members["framesDecoded"]).toLong() },
                framesOut = all.filter { it.type == "outbound-rtp" && it.members["kind"] == "video" }.sumOf { number(it.members["framesSent"]).toLong() },
                heightIn = picture.maxOfOrNull { minOf(number(it.members["frameHeight"]), number(it.members["frameWidth"])).toInt() } ?: 0,
                audioPackets = number(sound?.members?.get("packetsReceived")).toLong(),
            )
        }

        private suspend fun describe(block: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { c ->
            block(object : SdpObserver {
                override fun onCreateSuccess(d: SessionDescription) { if (c.isActive) c.resume(d) }
                override fun onCreateFailure(e: String?) { if (c.isActive) c.resumeWithException(CallException(e ?: "No description")) }
                override fun onSetSuccess() = Unit
                override fun onSetFailure(e: String?) = Unit
            })
        }

        private suspend fun set(block: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { c ->
            block(object : SdpObserver {
                override fun onSetSuccess() { if (c.isActive) c.resume(Unit) }
                override fun onSetFailure(e: String?) { if (c.isActive) c.resumeWithException(CallException(e ?: "Refused description")) }
                override fun onCreateSuccess(d: SessionDescription?) = Unit
                override fun onCreateFailure(e: String?) = Unit
            })
        }

        override fun onIceCandidate(c: IceCandidate) {
            if (closed) return
            // A public address is what the other phone needs most; once there is one, the description can go.
            if (" typ host" !in c.sdp) gathered.complete(Unit)
            if (synchronized(held) { if (holding) held += c; holding }) return
            events.candidate(IceW(c.sdpMid, c.sdpMLineIndex, c.sdp))
        }
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
        override fun onConnectionChange(s: PeerConnection.PeerConnectionState?) {
            if (closed) return
            when (s) {
                PeerConnection.PeerConnectionState.CONNECTED -> events.health(Health.UP)
                PeerConnection.PeerConnectionState.DISCONNECTED -> events.health(Health.SHAKY)
                PeerConnection.PeerConnectionState.FAILED -> events.health(Health.DOWN)
                else -> Unit
            }
        }
        override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) = Unit
        override fun onAddStream(s: MediaStream?) = Unit
        override fun onRemoveStream(s: MediaStream?) = Unit
        override fun onDataChannel(c: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    /** Order of the places in every offer. */
    private enum class Slot { SOUND, CAMERA, SCREEN }

    companion object {
        private const val SCREEN_FPS = 15
        const val START_BPS = 800_000
        private const val GATHER = 700L
    }
}
