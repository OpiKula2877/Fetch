package com.fetch.core.nostr

import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class PagePeekTest {
    private val site = MockWebServer().apply { start() }
    private val at = site.url("/").toString().trimEnd('/')
    /** The test's own site is neither https nor public, so here it is let through by name. */
    private val peek = PagePeek({ it.host == site.hostName }, Dns.SYSTEM)
    private fun html(s: String, type: String = "text/html") = MockResponse().setHeader("Content-Type", type).setBody(Buffer().write(s.toByteArray()))

    @After fun down() = site.shutdown()

    @Test fun aPageAndItsPicture() {
        site.enqueue(html("""<head><title>Trams</title><meta property="og:image" content="/p.png"></head>"""))
        site.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(byteArrayOf(1, 2, 3))))
        val p = peek.look("$at/a/b")!!
        assertEquals("Trams", p.head.title)
        assertArrayEquals(byteArrayOf(1, 2, 3), p.picture)
        val asked = site.takeRequest()
        assertNull(asked.getHeader("Cookie")); assertFalse(asked.getHeader("User-Agent")!!.contains("fetch", ignoreCase = true))
        assertEquals("/p.png", site.takeRequest().path)
    }

    @Test fun itFollowsButOnlyWhereItMay() {
        site.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/next"))
        site.enqueue(html("<title>Next</title>"))
        assertEquals("Next", peek.look("$at/")!!.head.title)
        site.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://router.example/reboot"))
        assertNull(peek.look("$at/"))
        repeat(9) { site.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/again")) }
        val before = site.requestCount
        assertNull(peek.look("$at/"))
        assertTrue(site.requestCount - before <= 5)
    }

    @Test fun aPictureItself_andThingsThatAreNoPage() {
        site.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody("xyz"))
        assertEquals("xyz", peek.look("$at/x.jpg")!!.picture!!.decodeToString())
        site.enqueue(MockResponse().setHeader("Content-Type", "application/zip").setBody("xyz")); assertNull(peek.look("$at/x.zip"))
        site.enqueue(html("<title>Lost</title>").setResponseCode(404)); assertNull(peek.look("$at/lost"))
        assertNull(peek.look("not an address"))
    }

    @Test fun oldCzechPagesAreReadRight() {
        val body = Buffer().write("<meta charset=windows-1250><title>Žluťoučký kůň</title>".toByteArray(charset("windows-1250")))
        site.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody(body))
        assertEquals("Žluťoučký kůň", peek.look("$at/")!!.head.title)
    }

    @Test fun anEndlessPageIsCutOff() {
        site.enqueue(html("<title>Long</title>" + "x".repeat(6_000_000)))
        val began = System.currentTimeMillis()
        assertEquals("Long", peek.look("$at/")!!.head.title)
        assertTrue(System.currentTimeMillis() - began < 5_000)
        site.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(ByteArray(PagePeek.MAX_PICTURE + 1))))
        assertNull(peek.look("$at/huge.png"))
    }

    @Test fun nothingPrivateIsEverAsked() {
        val real = PagePeek()
        listOf("http://example.com", "https://127.0.0.1/", "https://[::1]/", "https://2130706433/", "https://localhost/", "https://router/", "https://192.168.1.1/", "https://10.0.0.1.")
            .forEach { assertFalse(it, PagePeek.fit(it)) }
        assertTrue(PagePeek.fit("https://example.com/x"))
        assertNull(real.look(site.url("/").newBuilder().scheme("https").build().toString()))
        assertEquals(0, site.requestCount)
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "224.0.0.1", "198.18.0.1", "255.255.255.255", "::1", "fe80::1", "fd00::1", "::ffff:10.0.0.1", "64:ff9b::a00:1")
            .forEach { assertFalse(it, PagePeek.public(InetAddress.getByName(it))) }
        listOf("93.184.216.34", "2606:4700::1111", "64:ff9b::808:808").forEach { assertTrue(it, PagePeek.public(InetAddress.getByName(it))) }
    }
}
