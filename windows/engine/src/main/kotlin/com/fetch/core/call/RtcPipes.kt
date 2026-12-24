package com.fetch.core.call

import android.content.Context
import com.fetch.core.protocol.IceW
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCDataChannel
import dev.onvoid.webrtc.RTCDataChannelBuffer
import dev.onvoid.webrtc.RTCDataChannelInit
import dev.onvoid.webrtc.RTCDataChannelObserver
import dev.onvoid.webrtc.RTCDataChannelState
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.RTCPeerConnectionState
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer

/** Direct connections that carry nothing but files. Apart from calls: neither microphone nor camera is touched. */
class RtcPipes(context: Context) {
    @Volatile var ice = IceSetup()

    private val silent = HeadlessAudioDeviceModule()
    private val factory = Media.factory(silent)

    /** WebRTC crashes the whole program if a connection outlives what it was made with. */
    private val open = mutableSetOf<RtcPipe>()
    private var over = false

    fun open(offerer: Boolean, events: PipeEvents): Pipe = synchronized(open) {
        if (over) throw CallException("Closed already")
        RtcPipe(events).also { open += it }
    }

    fun dispose() = synchronized(open) {
        if (over) return
        over = true
        open.toList().forEach { it.close() }
        factory.dispose()
        silent.dispose()
    }

    private inner class RtcPipe(private val events: PipeEvents) : Pipe, PeerConnectionObserver {
        private val lock = Any()
        private val gathered = CompletableDeferred<Unit>()
        @Volatile private var closed = false
        /** Candidates that came before the description they belong to. WebRTC would drop them. */
        private val early = mutableListOf<IceW>()
        private var described = false
        private val pc: RTCPeerConnection = factory.createPeerConnection(ice.config(), this) ?: throw CallException("Couldn't open a connection")
        private val channel: RTCDataChannel = pc.createDataChannel("file", RTCDataChannelInit().apply { negotiated = true; id = 1 })

        init {
            channel.registerObserver(object : RTCDataChannelObserver {
                override fun onBufferedAmountChange(previous: Long) = Unit
                override fun onStateChange() {
                    if (closed) return
                    when (channel.state) {
                        RTCDataChannelState.OPEN -> events.open()
                        RTCDataChannelState.CLOSED -> events.closed()
                        else -> Unit
                    }
                }
                override fun onMessage(buffer: RTCDataChannelBuffer) = events.message(ByteArray(buffer.data.remaining()).also { buffer.data.get(it) })
            })
        }

        override suspend fun offer(): String {
            val d = describe { pc.createOffer(RTCOfferOptions(), it) }
            set { pc.setLocalDescription(d, it) }
            return written()
        }

        override suspend fun answer(offer: String): String {
            set { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.OFFER, offer), it) }
            settle()
            val d = describe { pc.createAnswer(RTCAnswerOptions(), it) }
            set { pc.setLocalDescription(d, it) }
            return written()
        }

        override suspend fun accept(answer: String) {
            set { pc.setRemoteDescription(RTCSessionDescription(RTCSdpType.ANSWER, answer), it) }
            settle()
        }

        private fun settle() = synchronized(lock) {
            described = true
            if (!closed) early.forEach(::add)
            early.clear()
        }

        private fun add(c: IceW) { runCatching { pc.addIceCandidate(RTCIceCandidate(c.mid.orEmpty(), c.line, c.sdp)) } }

        override fun candidates(list: List<IceW>) = synchronized(lock) {
            if (closed) return
            if (described) list.forEach(::add) else early += list
        }

        /** The description once the first way out to the internet is known; later ones follow on their own. */
        private suspend fun written(): String {
            withTimeoutOrNull(GATHER) { gathered.await() }
            return (if (closed) null else pc.localDescription?.sdp) ?: throw CallException("The connection closed")
        }

        override suspend fun send(data: ByteArray): Boolean {
            // Filling WebRTC's own queue without end would eat the memory, and past 16 MB it hangs up.
            while (true) {
                synchronized(lock) {
                    if (closed || channel.state != RTCDataChannelState.OPEN) return false
                    if (channel.bufferedAmount < FULL) return runCatching { channel.send(RTCDataChannelBuffer(ByteBuffer.wrap(data), true)) }.isSuccess
                }
                delay(5)
            }
        }

        override fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
            }
            synchronized(open) {
                if (!open.remove(this)) return
                runCatching { channel.unregisterObserver(); channel.close() }
                runCatching { pc.close() }
            }
        }

        override fun onIceCandidate(c: RTCIceCandidate) {
            if (closed) return
            if (" typ host" !in c.sdp) gathered.complete(Unit)
            events.candidate(IceW(c.sdpMid, c.sdpMLineIndex, c.sdp))
        }

        override fun onConnectionChange(s: RTCPeerConnectionState?) {
            if (!closed && s == RTCPeerConnectionState.FAILED) events.closed()
        }
    }

    private companion object {
        const val FULL = 1_000_000L
        const val GATHER = 700L
    }
}
