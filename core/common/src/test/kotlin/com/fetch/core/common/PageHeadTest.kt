package com.fetch.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageHeadTest {
    @Test fun whatAPageSaysAboutItself() {
        val h = PageHead.read("""<html><head><title>Plain</title><meta property="og:title" content="Tom &amp; Jerry&#39;s &#x201C;day&#x201D;">
            <META content='A > B' name='description'/><meta property=og:site_name content=Films><meta property="og:image" content="/p.jpg?a=1&amp;b=2"></head>""")
        assertEquals(PageHead("Tom & Jerry's “day”", "A > B", "Films", "/p.jpg?a=1&b=2"), h)
    }

    @Test fun aPageWithoutMarks() {
        assertEquals(PageHead("Just a title", null, null, null), PageHead.read("<title lang=cs>\n Just  a\ttitle </title><p>x"))
        assertNull(PageHead.read("<p>nothing").title)
        assertNull(PageHead.read("<title> </title>").title)
    }

    @Test fun nonsenseIsSurvived() { PageHead.read("<meta " + "a=\"b\" ".repeat(50_000)); PageHead.read("<title>".repeat(20_000)); PageHead.read("&#99999999999; &#xD800; <title>&#99999999999;&#xD800;x</title>") }
}
