package com.fetch.windows

import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.toHex
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import com.fetch.core.data.shownUpdate
import com.fetch.core.designsystem.UPDATE_LATER
import com.fetch.core.designsystem.UPDATE_READY
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import com.fetch.feature.settings.SettingsPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The updater against a stand-in for GitHub, with a key of its own. */
@OptIn(ExperimentalTestApi::class)
class UpdatesTest {
    private val pair = Ed25519.generate()
    private fun sum(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).toHex()

    private class Site(val files: Map<String, ByteArray>, val feed: (String) -> String) : AutoCloseable {
        val server = MockWebServer()
        val asked = mutableListOf<String>()
        val ranges = mutableListOf<String?>()
        @Volatile var breakAt: Int? = null
        /** So many bytes every tenth of a second. */
        @Volatile var slow: Long? = null
        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path!!.trim('/'); asked += path
                    if (path == "latest") return if (request.getHeader("If-None-Match") == "\"one\"") MockResponse().setResponseCode(304) else MockResponse().setHeader("ETag", "\"one\"").setBody(feed("http://127.0.0.1:${server.port}/"))
                    val file = files[path] ?: return MockResponse().setResponseCode(404)
                    if (path.endsWith(".sig")) return MockResponse().setBody(okio.Buffer().write(file))
                    val range = request.getHeader("Range"); ranges += range
                    val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                    val answer = if (from > 0) MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-${file.size - 1}/${file.size}") else MockResponse()
                    // A connection that breaks: less comes than was announced.
                    return breakAt?.let { answer.setBody(okio.Buffer().write(file, from, it - from)) } ?: answer.setBody(okio.Buffer().write(file, from, file.size - from)).apply { slow?.let { throttleBody(it, 100, java.util.concurrent.TimeUnit.MILLISECONDS) } }
                }
            }
            server.start()
        }
        override fun close() = server.shutdown()
    }

    private fun site(setup: ByteArray, proof: String, announced: ByteArray = setup, version: String = "9.0.0") = Site(mapOf("s-setup.exe" to setup, "s-setup.exe.sig" to proof.toByteArray())) { at ->
        """{"tag_name":"v$version","body":"- New","assets":[{"name":"s-setup.exe","size":${announced.size},"digest":"sha256:${sum(announced)}","browser_download_url":"${at}s-setup.exe"},{"name":"s-setup.exe.sig","size":128,"browser_download_url":"${at}s-setup.exe.sig"}]}"""
    }

    private fun with(s: Site, act: suspend (File, MutableList<ByteArray>) -> Unit) = runBlocking {
        val home = kotlin.io.path.createTempDirectory("updates").toFile()
        val ran = mutableListOf<ByteArray>()
        try {
            val at = "http://127.0.0.1:${s.server.port}/"
            Updates.feed = "${at}latest"; Updates.home = at; Updates.key = pair.public.toHex(); Updates.installed = "1.2.0"; Updates.run = { ran += it.readBytes() }
            Updates.open(home)
            act(home, ran)
        } finally { s.close(); home.deleteRecursively() }
    }

    private fun sign(version: String, b: ByteArray) = Ed25519.sign(pair.private, Releases.signed(version, sum(b))).toHex()
    private val good = ByteArray(300_000) { (it * 7).toByte() }

    private suspend fun installed() = Updates.install().join()
    /** What a screen shows at this moment, when asking again takes [minutes]. */
    private suspend fun shown(minutes: Int = 30) = Updates.shown(flowOf(minutes)).first()

    @Test fun `asks only once it is here, and installs it without loading again`() = site(good, sign("9.0.0", good)).let { s -> with(s) { home, ran ->
        assertNull(shown())
        val seen = mutableListOf<UpdateState?>()
        val states = mutableListOf<UpdateState>()
        val watch = CoroutineScope(Dispatchers.Unconfined).launch { launch { Updates.shown(flowOf(30)).collect { seen += it } }; launch { Updates.state.collect { states += it } } }
        Updates.check(false, 0)
        val r = (Updates.state.value as UpdateState.Ready).release
        assertEquals("9.0.0", r.version)
        assertTrue("it was loaded", states.any { it is UpdateState.Loading })
        withTimeout(5_000) { while (seen.lastOrNull() !is UpdateState.Ready) delay(20) }
        watch.cancel()
        assertEquals("not a word before it was here", listOf(null, UpdateState.Ready(r)), seen)
        // After a restart it still lies here, and nobody is asked for it.
        Updates.open(home); assertNull(shown())
        val before = s.asked.size; Updates.check(false, 60_000)
        assertEquals(before, s.asked.size); assertTrue(shown() is UpdateState.Ready)
        installed()
        assertEquals("nothing was loaded again", before, s.asked.size)
        assertTrue(ran.single().contentEquals(good)); assertTrue(shown() is UpdateState.Installing)
    } }

    @Test fun `next time means after the chosen time`() = with(site(good, sign("9.0.0", good))) { home, _ ->
        Updates.check(false, 0)
        assertTrue(Updates.due(30)); Updates.told(); assertFalse("a card in the corner asked just now", Updates.due(30))
        assertTrue("the card in the app stays", shown() is UpdateState.Ready)
        Updates.askLater()
        assertNull(shown())
        val now = System.currentTimeMillis()
        assertFalse(Updates.due(30, now + 29 * 60_000)); assertTrue(Updates.due(30, now + 31 * 60_000))
        assertFalse(Updates.due(60, now + 31 * 60_000)); assertTrue(Updates.due(15, now + 16 * 60_000))
        assertTrue("a clock moved back doesn't keep it quiet for ever", Updates.due(30, now - 86_400_000))
        // It holds over a restart.
        Updates.open(home); Updates.check(false, 60_000); assertTrue(Updates.state.value is UpdateState.Ready); assertNull(shown())
    }

    @Test fun `asks again by itself when the time is over`() = runBlocking {
        val r = UpdateState.Ready(Release("9.0.0", "", 1, ""))
        var clock = 1_000_000L
        val seen = mutableListOf<UpdateState?>()
        val watch = launch { shownUpdate(flowOf(r), flowOf(1_000_000L), flowOf(30)) { clock }.collect { seen += it } }
        withTimeout(5_000) { while (seen.isEmpty()) delay(20) }; delay(100); assertEquals(listOf<UpdateState?>(null), seen)
        // The last step before the end is as short as what is left.
        watch.cancel(); seen.clear(); clock += 30 * 60_000L - 300
        val again = launch { shownUpdate(flowOf(r), flowOf(1_000_000L), flowOf(30)) { clock }.collect { seen += it } }
        withTimeout(5_000) { while (seen.isEmpty()) delay(20) }; delay(100); assertEquals(listOf<UpdateState?>(null), seen)
        clock += 300; withTimeout(5_000) { while (seen.size < 2) delay(20) }
        assertEquals(listOf(null, r), seen); again.cancel()
    }

    @Test fun `a broken download is quiet and goes on where it stopped`() = site(good, sign("9.0.0", good)).let { s -> with(s) { _, _ ->
        s.breakAt = 120_000
        Updates.check(false, 0)
        assertTrue("${Updates.state.value}", (Updates.state.value as UpdateState.Failed).silent); assertNull(shown())
        s.breakAt = null
        Updates.check(false, 60_000)
        assertTrue("${Updates.state.value}", Updates.state.value is UpdateState.Ready)
        assertTrue("only the rest: ${s.ranges}", s.ranges.last()!!.removePrefix("bytes=").removeSuffix("-").toInt() in 1..120_000)
    } }

    @Test fun `an installer that was changed afterwards isn't run`() = with(site(good, sign("9.0.0", good))) { home, ran ->
        Updates.check(false, 0)
        File(home, "updates/fetch-9.0.0.exe").let { f -> f.writeBytes(f.readBytes().also { it[9] = 0 }) }
        installed()
        assertTrue(ran.isEmpty()); assertTrue((shown() as UpdateState.Failed).why.contains("changed"))
        // Trying again loads it anew.
        installed(); assertTrue(ran.single().contentEquals(good))
    }

    private fun refused(s: Site, why: String, loads: Boolean) = with(s) { _, ran ->
        Updates.check(false, 0)
        val f = Updates.state.value as UpdateState.Failed
        assertTrue("$f", f.why.contains(why)); assertTrue("nobody is bothered with it", f.silent && shown() == null)
        assertEquals(loads, "s-setup.exe" in s.asked)
        // It isn't loaded over and over.
        val before = s.asked.size; Updates.check(false, 60_000); assertEquals(before, s.asked.size)
        installed(); assertTrue(ran.isEmpty())
    }

    @Test fun `a foreign signature is refused before anything is loaded`() = refused(site(good, Ed25519.sign(Ed25519.generate().private, Releases.signed("9.0.0", sum(good))).toHex()), "somebody else", false)
    @Test fun `an old installer can't pass for a new one`() = refused(site(good, sign("1.1.0", good)), "somebody else", false)
    @Test fun `no signature, no installer`() = refused(site(good, "nothing"), "somebody else", false)
    @Test fun `another file than announced is thrown away`() = refused(site(good.copyOf().also { it[5] = 1 }, sign("9.0.0", good), good), "isn't the one", true)
    @Test fun `nothing newer`() = with(site(good, sign("1.2.0", good), version = "1.2.0")) { _, _ -> Updates.check(true, 0); assertTrue((Updates.state.value as UpdateState.Current).checked > 0) }

    /** The same from the outside: nothing while it loads, then one line and two buttons, in the app and in the corner. */
    @Test fun `one line and two buttons`() = World().use { w ->
        val s = site(good, sign("9.0.0", good))
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val at = "http://127.0.0.1:${s.server.port}/"
        val ran = mutableListOf<File>()
        val home = kotlin.io.path.createTempDirectory("updates").toFile()
        Updates.feed = "${at}latest"; Updates.home = at; Updates.key = pair.public.toHex(); Updates.installed = "1.2.0"; Updates.run = { ran += it }
        Updates.open(home)
        try {
            stage(desk, 1000, 760) {
                waitText("Messages")
                // Half of it is there and the connection breaks: not a word in the list of chats.
                s.breakAt = 150_000; runBlocking { ada.parts.updates.check(now = false, 0) }
                rest(600); assertFalse(sees(UPDATE_READY)); shot("update/quiet")
                s.breakAt = null; runBlocking { ada.parts.updates.check(now = false, 60_000) }
                waitText(UPDATE_READY); rest(400); shot("update/asks")
                assertTrue(sees("Update") && sees(UPDATE_LATER)); assertFalse("nothing else to read", sees("9.0.0", part = true) || sees("MB", part = true))
                click(UPDATE_LATER); wait("quiet again") { !sees(UPDATE_READY) }; shot("update/later")
                ui.runOnUiThread { keys.go(Paths.settings(SettingsPage.ABOUT)) }
                waitText("Update now"); rest(400); shot("update/settings")
                assertEquals(30, runBlocking { ada.parts.settings.current().updateAgain })
                click("1 h"); wait("the choice is kept") { runBlocking { ada.parts.settings.current().updateAgain } == 60 }
                assertTrue(ran.isEmpty())
            }
            val news = News(Tones()) { true }
            stageOf(ada, 372, 300, { Box(Modifier.fillMaxSize().padding(12.dp)) { NewsCards(desk, news, {}, { _, _ -> }) } }) {
                assertTrue(news.update(ada.id)); rest(600); shot("update/corner")
                click(UPDATE_LATER); wait("it goes") { news.items.value.isEmpty() }
                assertFalse(runBlocking { ada.parts.updates.due() })
                assertTrue(news.update(ada.id)); rest(400)
                click("Update"); wait("the installer") { ran.size == 1 }
            }
            assertFalse("a film on the whole screen isn't covered", News(Tones()) { false }.update(ada.id))
        } finally { s.close(); home.deleteRecursively() }
    }

    /** How far it is can be seen in the settings, and nowhere else. */
    @Test fun `the settings show how far a download is`() = World().use { w ->
        val big = ByteArray(12_000_000) { (it * 7).toByte() }
        val s = site(big, sign("9.0.0", big)).apply { slow = 120_000 }
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val at = "http://127.0.0.1:${s.server.port}/"
        val home = kotlin.io.path.createTempDirectory("updates").toFile()
        Updates.feed = "${at}latest"; Updates.home = at; Updates.key = pair.public.toHex(); Updates.installed = "1.2.0"; Updates.run = { }
        Updates.open(home)
        try {
            stage(desk, 1000, 760) {
                waitText("Messages")
                val load = CoroutineScope(Dispatchers.IO).launch { ada.parts.updates.check(now = false, 0) }
                wait("the download") { (Updates.state.value as? UpdateState.Loading)?.let { it.done > 0.05f } == true }
                rest(400); assertFalse("quiet everywhere else", sees("Downloading", part = true) || sees(" %", part = true)); shot("update/loading_chats")
                ui.runOnUiThread { keys.go(Paths.settings(SettingsPage.ROOT)) }
                waitText("Downloading a new version"); assertTrue(sees(" %", part = true)); rest(400); shot("update/loading_root")
                click("About"); waitText("Downloading Fetch 9.0.0"); waitText("left", part = true); rest(300); shot("update/loading_about")
                assertTrue(sees("of 12.0 MB", part = true)); assertTrue(has("Download"))
                val first = (Updates.state.value as UpdateState.Loading).done
                wait("it goes on") { (Updates.state.value as? UpdateState.Loading)?.let { it.done > first } != false }
                wait("the end", 40) { load.isCompleted }; waitText(UPDATE_READY); rest(300); shot("update/loading_ready")
            }
        } finally { s.close(); home.deleteRecursively() }
    }
}
