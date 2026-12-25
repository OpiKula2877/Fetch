package com.fetch.core.common

/** Finds web addresses in what people write. Only http and https count: nothing else is ever opened. */
object Links {
    /** [start] to [end] in the text leads to [url]. */
    data class Link(val start: Int, val end: Int, val url: String)

    // Invisible characters end an address, because some of them can make it look like another one.
    private const val REST = """[^\s<>"`\p{Cf}\p{Cc}]"""
    private val WHOLE = Regex("""(?<![\p{L}\p{N}@/._-])(https?://(?=[\p{L}\p{N}\[])|www\.(?=[\p{L}\p{N}-]{1,63}\.))$REST*""", RegexOption.IGNORE_CASE)
    private val SHORT = Regex("""(?<![\p{L}\p{N}@/._:-])(?:[\p{L}\p{N}][\p{L}\p{N}-]{0,62}\.){1,5}([a-z]{2,6})(?::\d{2,5})?([/?#]$REST*)?(?![\p{L}\p{N}@-]|\.[\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

    /** Endings that count without anything before or after them. */
    private val CLEAR = setOf("com", "net", "org", "cz", "sk", "eu", "de", "pl", "uk", "io", "dev", "app", "gg", "tv", "info", "xyz")
    /** Also ordinary words, or the start of the next sentence, unless a path follows. */
    private val WITH_PATH = CLEAR + setOf("be", "me", "to", "it", "at", "fr", "es", "nl", "ch", "co", "ly", "gl", "ai", "us", "link", "shop", "online", "page", "site", "store", "fm", "am")

    fun find(text: String): List<Link> {
        if ('.' !in text && "://" !in text) return emptyList()
        val found = WHOLE.findAll(text).mapNotNull { m ->
            val shown = trim(m.value)
            if (shown.length > m.groupValues[1].length) Link(m.range.first, m.range.first + shown.length, address(shown)) else null
        }.toMutableList()
        SHORT.findAll(text).forEach { m ->
            if (found.any { m.range.first < it.end && it.start <= m.range.last }) return@forEach
            val ending = m.groupValues[1].lowercase()
            val shown = trim(m.value)
            val path = m.groupValues[2].let { it.startsWith("/") && it.length > 1 }
            if (ending in CLEAR || path && ending in WITH_PATH) found += Link(m.range.first, m.range.first + shown.length, address(shown))
        }
        return found.sortedBy { it.start }
    }

    /** Where a message leads at first sight: what hides behind `||` is left out. */
    fun open(source: String): List<String> {
        val m = Markup.parse(source)
        val hidden = m.spans.filter { it.style == Markup.Style.SPOILER }
        return find(m.text).filter { l -> hidden.none { l.start < it.end && it.start < l.end } }.map { it.url }
    }

    /** Leaves out marks and punctuation that belong to the sentence. A closing bracket stays if it was opened inside. */
    private fun trim(raw: String): String {
        val cut = listOf("**", "||", "~~").map { raw.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: raw.length
        var end = cut
        val open = IntArray(3)
        for (i in 0 until cut) { val o = "([{".indexOf(raw[i]); val c = ")]}".indexOf(raw[i]); if (o >= 0) open[o]++; if (c >= 0) open[c]-- }
        while (end > 0) {
            val ch = raw[end - 1]
            val c = ")]}".indexOf(ch)
            if (c >= 0 && open[c] < 0) open[c]++ else if (ch !in ".,;:!?'*~|…’”“„") break
            end--
        }
        return raw.substring(0, end)
    }

    private fun address(shown: String): String {
        val at = shown.indexOf("://")
        val whole = if (at in 4..5 && shown.startsWith("http", ignoreCase = true)) shown.substring(0, at).lowercase() + shown.substring(at) else "https://$shown"
        return buildString {
            whole.forEachIndexed { i, ch ->
                val odd = ch in "\\^{|}" || ch == '%' && !(i + 2 < whole.length && whole[i + 1].isHex() && whole[i + 2].isHex())
                if (odd) append('%').append(ch.code.toString(16).uppercase()) else append(ch)
            }
        }
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    /** Who really answers at [url]. What stands before an `@` is only a name to sign in with. */
    fun host(url: String): String = url.substringAfter("://").takeWhile { it !in "/?#\\" }.substringBefore("%5C").substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")
}
