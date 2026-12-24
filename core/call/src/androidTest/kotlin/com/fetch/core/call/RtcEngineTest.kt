package com.fetch.core.call

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fetch.core.model.CallQuality
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.SdpCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Real WebRTC, two ends in one process: sound and picture have to come out on the other side. */
@RunWith(AndroidJUnit4::class)
class RtcEngineTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var a: RtcEngine
    private lateinit var b: RtcEngine

    private class End : LinkEvents {
        val ice = CopyOnWriteArrayList<IceW>()
        val health = CopyOnWriteArrayList<Health>()
        val flags = CopyOnWriteArrayList<MediaFlags>()
        var onIce: ((IceW) -> Unit)? = null
        override fun candidate(ice: IceW) { this.ice += ice; onIce?.invoke(ice) }
        override fun health(health: Health) { this.health += health }
        override fun flags(flags: MediaFlags) { this.flags += flags }
    }

    @Before fun setUp() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA).forEach {
            inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, it)
        }
        a = RtcEngine(inst.targetContext, scope)
        b = RtcEngine(inst.targetContext, scope)
    }

    @After fun tearDown() { a.dispose(); b.dispose(); scope.cancel() }

    private suspend fun until(what: String, ms: Long = 15_000, test: suspend () -> Boolean) {
        runCatching { withTimeout(ms) { while (!test()) delay(150) } }.onFailure { throw AssertionError("Timed out: $what") }
    }

    private suspend fun connect(ea: End, eb: End): Pair<Link, Link> {
        val la = a.open("b", true, ea)
        val lb = b.open("a", false, eb)
        val offer = la.offer(false)
        val packed = SdpCodec.pack(offer)
        assertTrue("offer is ${packed.size} bytes", packed.size < 3_000)
        val answer = lb.answer(SdpCodec.unpack(packed))
        la.accept(answer)
        ea.onIce = { lb.candidates(listOf(it)) }; ea.ice.forEach { lb.candidates(listOf(it)) }
        eb.onIce = { la.candidates(listOf(it)) }; eb.ice.forEach { la.candidates(listOf(it)) }
        until("both ends up") { Health.UP in ea.health && Health.UP in eb.health }
        return la to lb
    }

    @Test fun soundAndFlagsArriveAndRestartKeepsTheLink() = runBlocking {
        val ea = End(); val eb = End()
        val (la, lb) = connect(ea, eb)
        la.tell(MediaFlags(mic = false, screen = true))
        until("flags") { eb.flags.lastOrNull() == MediaFlags(mic = false, screen = true, sounds = true) }
        until("sound") { (b.measure()["a"]?.audioPackets ?: 0) > 20 }
        assertEquals(true, a.measure()["b"]!!.direct)
        // A new attempt over the same connection, as after a change of network.
        la.accept(lb.answer(la.offer(true)))
        val before = b.measure()["a"]!!.audioPackets
        until("sound after the restart") { b.measure()["a"]!!.audioPackets > before + 20 }
        lb.close(); la.close()
        assertTrue(a.videos.value.isEmpty())
    }

    @Test fun cameraTurnedOnLaterShowsUp() = runBlocking {
        val (la, lb) = connect(End(), End())
        assertEquals(0L, b.measure()["a"]!!.framesIn)
        a.quality = CallQuality.LOW
        assertTrue("this device has no camera", a.startCamera())
        until("picture", 25_000) { b.measure()["a"]!!.framesIn > 10 }
        val heights = linkedSetOf<Int?>()
        runCatching { until("360p", 10_000) { a.measure(); b.measure()["a"]!!.heightIn.also(heights::add) == 360 } }
            .onFailure { throw AssertionError("Never 360p, but $heights") }
        a.stopCamera()
        delay(1_500)
        val still = b.measure()["a"]!!.framesIn
        delay(1_500)
        assertTrue(b.measure()["a"]!!.framesIn - still <= 2)
        lb.close(); la.close()
    }

    /** With the address hidden and no TURN server there must be no way through at all. */
    @Test fun hiddenAddressNeverLeaks() = runBlocking {
        a.ice = IceSetup(relayOnly = true)
        val offer = a.open("b", true, End()).offer(false)
        assertTrue(offer.lines().none { it.startsWith("a=candidate") })
        assertTrue(offer.lines().filter { it.startsWith("c=IN") }.all { "0.0.0.0" in it })
    }
}
