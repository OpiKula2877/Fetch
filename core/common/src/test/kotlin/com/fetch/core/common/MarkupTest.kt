package com.fetch.core.common

import com.fetch.core.common.Markup.Span
import com.fetch.core.common.Markup.Style.BOLD
import com.fetch.core.common.Markup.Style.CODE
import com.fetch.core.common.Markup.Style.ITALIC
import com.fetch.core.common.Markup.Style.SPOILER
import com.fetch.core.common.Markup.Style.STRIKE
import org.junit.Test
import org.junit.Assert.assertEquals

class MarkupTest {
    private fun check(source: String, text: String, vararg spans: Span) = assertEquals(Markup.Marked(text, spans.toList()), Markup.parse(source))

    @Test fun marksComeOff() {
        check("a **b** c", "a b c", Span(BOLD, 2, 3))
        check("*soft* ~~gone~~ `x**y**`", "soft gone x**y**", Span(ITALIC, 0, 4), Span(STRIKE, 5, 9), Span(CODE, 10, 16))
        check("||boo||", "boo", Span(SPOILER, 0, 3))
    }

    @Test fun marksNest() {
        check("**bold and *both***", "bold and both", Span(BOLD, 0, 13), Span(ITALIC, 9, 13))
        check("||**x**||", "x", Span(SPOILER, 0, 1), Span(BOLD, 0, 1))
    }

    @Test fun ordinaryTextStays() {
        listOf("2 * 3 * 4 = 24", "a ** b", "**", "||", "*", "price*", "~~", "`", "c:\\a|b", "**open").forEach { check(it, it) }
    }

    @Test fun addressesKeepTheirCharacters() {
        check("https://a.com/x*y*z", "https://a.com/x*y*z")
        check("*see https://a.com/x*y now*", "see https://a.com/x*y now", Span(ITALIC, 0, 25))
        check("**https://a.com/a~b** ||https://b.com||", "https://a.com/a~b https://b.com", Span(BOLD, 0, 17), Span(SPOILER, 18, 31))
    }

    @Test fun hiddenWordsStayHiddenInPreviews() {
        assertEquals("it was ▒▒▒ ▒▒▒▒▒▒", Markup.plain("it was ||the butler||"))
        assertEquals("bold", Markup.plain("**bold**"))
    }
}
