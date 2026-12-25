package com.fetch.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    /** What is underlined, and where it leads. */
    private fun check(text: String, vararg found: Pair<String, String>) =
        assertEquals(text, found.toList(), Links.find(text).map { text.substring(it.start, it.end) to it.url })
    private fun same(text: String, vararg found: String) = check(text, *found.map { it to it }.toTypedArray())

    @Test fun wholeAddresses() {
        same("https://example.com", "https://example.com")
        same("look https://example.com/a_b_c?x=1&y=2#top and http://b.cz:8080/x", "https://example.com/a_b_c?x=1&y=2#top", "http://b.cz:8080/x")
        same("https://medium.com/@name/a-b", "https://medium.com/@name/a-b")
        check("HTTPS://Example.com/A", "HTTPS://Example.com/A" to "https://Example.com/A")
        same("žluťoučký:https://čeština.cz/kůň", "https://čeština.cz/kůň")
    }

    @Test fun theSentenceGoesOnAroundThem() {
        same("Go to https://a.com/x.", "https://a.com/x")
        same("(see https://a.com/x), or https://a.com/y?!", "https://a.com/x", "https://a.com/y")
        same("https://en.wikipedia.org/wiki/Fetch_(film)", "https://en.wikipedia.org/wiki/Fetch_(film)")
        same("**https://a.com/x** ||https://b.com|| `https://c.com`", "https://a.com/x", "https://b.com", "https://c.com")
        same("**https://a.com**,then", "https://a.com")
    }

    @Test fun shortOnes() {
        check("youtube.com/watch?v=1 www.seznam.cz, google.com", "youtube.com/watch?v=1" to "https://youtube.com/watch?v=1", "www.seznam.cz" to "https://www.seznam.cz", "google.com" to "https://google.com")
        check("youtu.be/abc discord.gg/abc t.me/x", "youtu.be/abc" to "https://youtu.be/abc", "discord.gg/abc" to "https://discord.gg/abc", "t.me/x" to "https://t.me/x")
    }

    @Test fun ordinaryTextIsNoLink() {
        listOf("ahoj.to je super", "main.kt a build.gradle", "ada@example.com", "1.2.4", "e.g. this", "http://", "https://.", "www.", "konec.Potom", "a.b.c", "example.company").forEach { check(it) }
    }

    @Test fun oddCharactersDontBreakTheAddress() {
        check("https://a.com/x{1}|y^z", "https://a.com/x{1}|y^z" to "https://a.com/x%7B1%7D%7Cy%5Ez")
        check("https://a.com/100%", "https://a.com/100%" to "https://a.com/100%25")
        check("https://a.com/%20b", "https://a.com/%20b" to "https://a.com/%20b")
        // A character that turns the direction of the text could make an address look like another one.
        same("https://a.com/\u202Egpj.exe", "https://a.com/")
        Links.find("https://a.com/x{1}|y^z\\q https://čeština.cz/ů").forEach { java.net.URI(it.url) }
    }

    @Test fun theHostIsTheRealOne() {
        assertEquals("evil.com", Links.host("https://google.com@evil.com/x"))
        assertEquals("example.com", Links.host("https://www.example.com:8080?a=/b"))
        assertEquals("evil.com", Links.host(Links.find("https://evil.com\\@google.com").single().url))
    }

    @Test fun hiddenLinksStayHidden() {
        assertEquals(listOf("https://a.com/x", "https://c.com"), Links.open("**https://a.com/x** ||https://b.com|| c.com"))
        assertEquals(emptyList<String>(), Links.open("nothing here"))
    }

    @Test fun aLongTextIsQuick() {
        val began = System.currentTimeMillis()
        Links.find("a.b-".repeat(2_000)); Links.find("https://a.com/" + "(".repeat(8_000)); Links.find("www.".repeat(2_000))
        assertTrue(System.currentTimeMillis() - began < 1_000)
    }
}
