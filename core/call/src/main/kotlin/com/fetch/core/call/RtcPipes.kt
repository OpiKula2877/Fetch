package com.fetch.core.call

import android.content.Context
import com.fetch.core.protocol.IceW
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Direct connections that carry nothing but files. Apart from calls: neither microphone nor camera is touched. */
class RtcPipes(context: Context) {
    @Volatile var ice = IceSetup()

    private val factory: PeerConnectionFactory

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    fun open(offerer: Boolean, events: PipeEvents): Pipe = RtcPipe(events)

    fun dispose() = factory.dispose()

    private inner class RtcPipe(private val events: PipeEvents) : Pipe, PeerConnection.Observer {
        private val lock = Any()
        private val gathered = CompletableDeferred<Unit>()
        @Volatile private var closed = false
        /** Candidates that came before the description they belong to. WebRTC would drop them. */
        private val early = mutableListOf<IceW>()
        private var described = false
        private val pc = factory.createPeerConnection(ice.config(), this) ?: throw CallException("Couldn't open a connection")
        private val channel = pc.createDataChannel("file", DataChannel.Init().apply { negotiated = true; id = 1 })

        init {
            channel.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previous: Long) = Unit
                override fun onStateChange() {
                    if (closed) return
                    when (channel.state()) {
                        DataChannel.State.OPEN -> events.open()
                        DataChannel.State.CLOSED -> events.closed()
                        else -> Unit
                    }
                }
                override fun onMessage(buffer: DataChannel.Buffer) = events.message(ByteArray(buffer.data.remaining()).also { buffer.data.get(it) })
            })
        }

        override suspend fun offer(): String {
            val d = describe { pc.createOffer(it, MediaConstraints()) }
            set { pc.setLocalDescription(it, d) }
            return written()
        }

        override suspend fun answer(offer: String): String {
            set { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
            settle()
            val d = describe { pc.createAnswer(it, MediaConstraints()) }
            set { pc.setLocalDescription(it, d) }
            return written()
        }

        override suspend fun accept(answer: String) {
            set { pc.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
            settle()
        }

        private fun settle() = synchronized(lock) {
            described = true
            if (!closed) early.forEach(::add)
            early.clear()
        }

        private fun add(c: IceW) { pc.addIceCandidate(IceCandidate(c.mid, c.line, c.sdp)) }

        override fun candidates(list: List<IceW>) = synchronized(lock) {
            if (closed) return
            if (described) list.forEach(::add) else early += list
        }

        /** The description once the first way out to the internet is known; later ones follow on their own. */
        private suspend fun written(): String {
            withTimeoutOrNull(GATHER) { gathered.await() }
            return pc.localDescription?.description ?: throw CallException("The connection closed")
        }

        override suspend fun send(data: ByteArray): Boolean {
            // Filling WebRTC's own queue without end would eat the memory, and past 16 MB it hangs up.
            while (true) {
                synchronized(lock) {
                    if (closed || channel.state() != DataChannel.State.OPEN) return false
                    if (channel.bufferedAmount() < FULL) return channel.send(DataChannel.Buffer(ByteBuffer.wrap(data), true))
                }
                delay(5)
            }
        }

        override fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
            }
            channel.unregisterObserver()
            channel.close()
            pc.dispose()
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
            if (" typ host" !in c.sdp) gathered.complete(Unit)
            events.candidate(IceW(c.sdpMid, c.sdpMLineIndex, c.sdp))
        }
        override fun onConnectionChange(s: PeerConnection.PeerConnectionState?) {
            if (!closed && s == PeerConnection.PeerConnectionState.FAILED) events.closed()
        }
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
        override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) = Unit
        override fun onAddStream(s: MediaStream?) = Unit
        override fun onRemoveStream(s: MediaStream?) = Unit
        override fun onDataChannel(c: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private companion object {
        const val FULL = 1_000_000L
        const val GATHER = 700L
    }
}
