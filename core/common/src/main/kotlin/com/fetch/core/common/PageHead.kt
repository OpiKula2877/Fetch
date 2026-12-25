package com.fetch.core.common

/** What a web page says about itself in its first lines. */
data class PageHead(val title: String?, val about: String?, val site: String?, val image: String?) {
    companion object {
        private val META = Regex("""<meta\s(?:[^>"']++|"[^"]*+"|'[^']*+'){0,60}+>""", RegexOption.IGNORE_CASE)
        private val PART = Regex("""([a-z:_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""", RegexOption.IGNORE_CASE)
        private val TITLE = Regex("""<title(?:\s[^>]{0,200})?>([^<]{0,1000})""", RegexOption.IGNORE_CASE)
        private val ENTITY = Regex("""&(#x[0-9a-f]{1,6}|#[0-9]{1,7}|[a-z]{2,6});""", RegexOption.IGNORE_CASE)
        private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…")

        fun read(html: String): PageHead {
            val said = HashMap<String, String>()
            META.findAll(html).forEach { m ->
                val parts = PART.findAll(m.value).associate { p -> p.groupValues[1].lowercase() to p.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty() }
                val name = (parts["property"] ?: parts["name"])?.lowercase() ?: return@forEach
                parts["content"]?.let(::words)?.let { said.putIfAbsent(name, it) }
            }
            fun first(vararg names: String) = names.firstNotNullOfOrNull { said[it] }
            return PageHead(
                first("og:title", "twitter:title") ?: TITLE.find(html)?.let { words(it.groupValues[1]) },
                first("og:description", "twitter:description", "description"),
                first("og:site_name", "application-name"),
                first("og:image:secure_url", "og:image", "og:image:url", "twitter:image", "twitter:image:src"),
            )
        }

        private fun words(raw: String): String? = ENTITY.replace(raw) { m ->
            val e = m.groupValues[1].lowercase()
            val code = when { e.startsWith("#x") -> e.drop(2).toIntOrNull(16); e.startsWith("#") -> e.drop(1).toIntOrNull(); else -> return@replace NAMED[e] ?: m.value }
            if (code == null || code !in 32..0x10FFFF || code in 0xD800..0xDFFF) "" else String(Character.toChars(code))
        }.replace(Regex("""[\s\p{Cc}\p{Cf}]+"""), " ").trim().ifEmpty { null }
    }
}
