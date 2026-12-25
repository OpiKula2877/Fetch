package com.fetch.core.common

/** The few marks a message may carry: `**bold**`, `*italic*`, `~~struck~~`, `` `code` `` and `||hidden||`. */
object Markup {
    enum class Style { BOLD, ITALIC, STRIKE, CODE, SPOILER }

    /** [text] without its marks and [spans] over it, by position. Outer spans come first. */
    data class Marked(val text: String, val spans: List<Span>)
    data class Span(val style: Style, val start: Int, val end: Int)

    private val MARKS = listOf("||" to Style.SPOILER, "**" to Style.BOLD, "~~" to Style.STRIKE, "`" to Style.CODE, "*" to Style.ITALIC)

    fun parse(source: String): Marked {
        if (source.none { it == '*' || it == '~' || it == '`' || it == '|' }) return Marked(source, emptyList())
        val out = StringBuilder()
        val spans = mutableListOf<Span>()
        // The characters of an address are its own: a star in it marks nothing.
        read(source, 0, source.length, out, spans, Links.find(source))
        return Marked(out.toString(), spans.asReversed().sortedWith(compareBy({ it.start }, { -it.end })))
    }

    private fun read(s: String, from: Int, to: Int, out: StringBuilder, spans: MutableList<Span>, links: List<Links.Link>) {
        var i = from
        while (i < to) {
            val link = links.firstOrNull { it.start == i && it.end <= to }
            if (link != null) { out.append(s, i, link.end); i = link.end; continue }
            val (mark, style) = MARKS.firstOrNull { s.startsWith(it.first, i) && i + it.first.length <= to } ?: run { out.append(s[i++]); null } ?: continue
            val open = i + mark.length
            val close = closing(s, mark, open, to, links)
            if (close < 0) {
                out.append(mark)
                i = open
                continue
            }
            val start = out.length
            if (style == Style.CODE) out.append(s, open, close) else read(s, open, close, out, spans, links)
            spans += Span(style, start, out.length)
            i = close + mark.length
        }
    }

    /** Where [mark] closes. Marks hug their words: `2 * 3 * 4` stays a sum. */
    private fun closing(s: String, mark: String, open: Int, to: Int, links: List<Links.Link>): Int {
        if (open >= to || s[open].isWhitespace()) return -1
        var at = s.indexOf(mark, open + 1)
        while (at in 0..(to - mark.length)) {
            // In `**a *b***` the first of three stars belongs to the inner mark.
            if (mark == "**") while (at + 2 < to && s[at + 2] == '*') at++
            val whole = mark != "*" || ((at + 1 >= to || s[at + 1] != '*') && s[at - 1] != '*')
            if (!s[at - 1].isWhitespace() && whole && links.none { at >= it.start && at < it.end }) return at
            at = s.indexOf(mark, at + 1)
        }
        return -1
    }

    /** For lists and notifications: no marks, and what is hidden stays hidden. */
    fun plain(source: String): String {
        val m = parse(source)
        if (m.spans.isEmpty()) return m.text
        val hidden = m.spans.filter { it.style == Style.SPOILER }
        return buildString {
            m.text.forEachIndexed { i, ch -> append(if (!ch.isWhitespace() && hidden.any { i >= it.start && i < it.end }) '▒' else ch) }
        }
    }
}
