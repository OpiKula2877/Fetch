package com.fetch.core.nostr

import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BlossomTest {
    private val picky = MockWebServer().apply { start() }
    private val open = MockWebServer().apply { start() }
    private val blob = ByteArray(300) { it.toByte() }
    private val blossom = Blossom(OkHttpClient())
    private fun MockWebServer.address() = url("/").toString().trimEnd('/')

    @After fun down() { picky.shutdown(); open.shutdown() }

    @Test fun refusedUpload_goesToTheNextServer_andRemembersIt() {
        picky.enqueue(MockResponse().setResponseCode(415))
        repeat(2) { open.enqueue(MockResponse().setBody("""{"url":"https://media.example/abc.bin"}""")) }
        repeat(2) { assertEquals("https://media.example/abc.bin", blossom.upload(blob, picky.address(), listOf(open.address()))) }
        assertEquals("the refusing server isn't asked again right away", 1, picky.requestCount)
        assertEquals(2, open.requestCount)
        assertTrue(open.takeRequest().getHeader("Authorization")!!.startsWith("Nostr "))
    }

    @Test fun deadServer_isSkipped_andAPlainAnswerStillGivesAnAddress() {
        val gone = MockWebServer().apply { start() }
        val dead = gone.address()
        gone.shutdown()
        open.enqueue(MockResponse().setBody("ok"))
        assertEquals("${open.address()}/${sha256(blob).toHex()}", blossom.upload(blob, dead, listOf(open.address())))
    }

    @Test fun everybodyRefusing_isAnError() {
        picky.enqueue(MockResponse().setResponseCode(500))
        open.enqueue(MockResponse().setResponseCode(413))
        val e = assertThrows(IOException::class.java) { blossom.upload(blob, picky.address(), listOf(open.address())) }
        assertTrue(e.message!!.contains("413"))
    }
}
