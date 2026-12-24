package com.fetch.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val sum = "4dec008b7816859e1bb945e158c2742917b9a0c557c2cceaa7ece61da6840bdc"
    private fun answer(tag: String = "v1.2.0", url: String = "${Releases.HOME}v1.2.0/Fetch.apk", digest: String? = "sha256:$sum", extra: String = "") =
        """{"tag_name":"$tag","id":1,"body":"Hello\n\n- **One** thing\n- `Two`",$extra"assets":[{"name":"notes.txt","size":3,"browser_download_url":"x"},{"name":"Fetch.apk","size":10,"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"$url"}]}"""

    @Test fun `offers a newer release with everything needed to check it`() {
        val r = Releases.newer(answer(), "1.1.0")!!
        assertEquals("1.2.0", r.version); assertEquals(sum, r.sha256); assertEquals(10, r.size)
        assertEquals("• One thing\n• Two", r.notes)
    }

    @Test fun `says nothing about the same or an older version`() {
        assertNull(Releases.newer(answer(), "1.2.0"))
        assertNull(Releases.newer(answer(), "1.10.0"))
    }

    @Test fun `leaves out drafts and trial versions`() {
        assertNull(Releases.newer(answer(extra = "\"prerelease\":true,"), "1.1.0"))
        assertNull(Releases.newer(answer(extra = "\"draft\":true,"), "1.1.0"))
    }

    @Test fun `takes files only from our own releases and only with a digest`() {
        assertNull(Releases.newer(answer(url = "https://example.com/Fetch.apk"), "1.1.0"))
        assertNull(Releases.newer(answer(url = "https://github.com/OpiKula2877/FetchFake/releases/download/a.apk"), "1.1.0"))
        assertNull(Releases.newer(answer(digest = null), "1.1.0"))
        assertNull(Releases.newer(answer(digest = "sha256:short"), "1.1.0"))
    }

    @Test fun `the installer for Windows needs its signature next to it`() {
        val exe = "${Releases.HOME}v1.3.0/Fetch-1.3.0-setup.exe"
        fun answer(vararg urls: String) = """{"tag_name":"v1.3.0","assets":[{"name":"Fetch.apk","size":10,"digest":"sha256:$sum","browser_download_url":"${Releases.HOME}v1.3.0/Fetch.apk"},""" +
            urls.joinToString(",") { """{"name":"${it.substringAfterLast('/')}","size":20,"digest":"sha256:$sum","browser_download_url":"$it"}""" } + "]}"
        val both = answer(exe, "$exe.sig")
        val r = Releases.newerForWindows(both, "1.2.0")!!
        assertEquals(exe, r.url); assertEquals("$exe.sig", r.proof); assertEquals(20, r.size)
        assertNull(Releases.newerForWindows(answer(exe), "1.2.0"))
        assertNull("a signature from somewhere else", Releases.newerForWindows(answer(exe, "https://example.com/Fetch-1.3.0-setup.exe.sig"), "1.2.0"))
        assertNull(Releases.newerForWindows(both, "1.3.0"))
        assertTrue("phones go on taking theirs", Releases.newer(both, "1.2.0")!!.url.endsWith("Fetch.apk"))
        assertEquals("fetch-windows-v1|1.3.0|$sum", Releases.signed("1.3.0", sum).decodeToString())
    }

    @Test fun `asks again only when the last answer is old`() {
        val now = 1_800_000_000_000
        assertTrue(Releases.due(0, now, Releases.IN_BACKGROUND))
        assertFalse(Releases.due(now, now, Releases.WHEN_OPENED))
        assertFalse(Releases.due(now - Releases.WHEN_OPENED + 1, now, Releases.WHEN_OPENED))
        assertTrue(Releases.due(now - Releases.WHEN_OPENED, now, Releases.WHEN_OPENED))
        assertFalse(Releases.due(now - Releases.WHEN_OPENED, now, Releases.IN_BACKGROUND))
        assertTrue(Releases.due(now + 60_000, now, Releases.IN_BACKGROUND))
    }

    @Test fun `an error page is not an answer`() {
        assertTrue(runCatching { Releases.newer("""{"message":"API rate limit exceeded"}""", "1.1.0") }.isFailure)
        assertTrue(runCatching { Releases.newer("<html>", "1.1.0") }.isFailure)
    }
}
