package com.fetch.windows

import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.toHex
import com.fetch.core.model.UpdateState
import com.fetch.core.protocol.Releases
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The updater against a stand-in for GitHub, with a key of its own. */
class UpdatesTest {
    private val pair = Ed25519.generate()
    private fun sum(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).toHex()

    private class Site(val files: Map<String, ByteArray>, val feed: (String) -> String) : AutoCloseable {
        val server = MockWebServer()
        val asked = mutableListOf<String>()
        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path!!.trim('/'); asked += path
                    if (path == "latest") return if (request.getHeader("If-None-Match") == "\"one\"") MockResponse().setResponseCode(304) else MockResponse().setHeader("ETag", "\"one\"").setBody(feed("http://127.0.0.1:${server.port}/"))
                    return files[path]?.let { MockResponse().setBody(okio.Buffer().write(it)) } ?: MockResponse().setResponseCode(404)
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

    @Test fun `installs what is signed, once it was loaded`() = site(good, sign("9.0.0", good)).let { s -> with(s) { home, ran ->
        Updates.check(true, 0)
        val r = (Updates.state.value as UpdateState.Ready).release
        assertEquals("9.0.0", Updates.unannounced()!!.version)
        Updates.announced("9.0.0"); assertNull(Updates.unannounced())
        // The same answer again is only a mark, and what it found still stands after a restart.
        Updates.check(true, 0); assertTrue(Updates.state.value is UpdateState.Ready)
        Updates.open(home); assertTrue(Updates.state.value is UpdateState.Current)
        val before = s.asked.size; Updates.check(false, 60_000); assertEquals(before, s.asked.size); assertTrue(Updates.state.value is UpdateState.Ready)
        Updates.install(r)
        assertTrue(ran.single().contentEquals(good)); assertTrue(Updates.state.value is UpdateState.Installing)
    } }

    private fun refused(s: Site, why: String, loads: Boolean) = with(s) { _, ran ->
        Updates.check(true, 0)
        Updates.install((Updates.state.value as UpdateState.Ready).release)
        assertTrue("${Updates.state.value}", (Updates.state.value as UpdateState.Failed).why.contains(why))
        assertTrue(ran.isEmpty()); assertEquals(loads, "s-setup.exe" in s.asked)
    }

    @Test fun `a foreign signature is refused before anything is loaded`() = refused(site(good, Ed25519.sign(Ed25519.generate().private, Releases.signed("9.0.0", sum(good))).toHex()), "somebody else", false)
    @Test fun `an old installer can't pass for a new one`() = refused(site(good, sign("1.1.0", good)), "somebody else", false)
    @Test fun `no signature, no installer`() = refused(site(good, "nothing"), "somebody else", false)
    @Test fun `another file than announced is thrown away`() = refused(site(good.copyOf().also { it[5] = 1 }, sign("9.0.0", good), good), "isn't the one", true)
    @Test fun `nothing newer`() = with(site(good, sign("1.2.0", good), version = "1.2.0")) { _, _ -> Updates.check(true, 0); assertTrue((Updates.state.value as UpdateState.Current).checked > 0) }
}
