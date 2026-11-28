package cn.linkvault

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 极简 HTML 片段与实体编解码工具（纯函数，零第三方依赖）。
 *
 * 统一承载 HTML 转义 [escape]、实体反转义 [decodeEntities]、Meta/Title 提取与离线正文 Markdown 转换。
 */
internal object Html {
    private val tags = Regex("<[^>]*>")
    private val whitespace = Regex("\\s+")
    private val metaTag = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val titleTag = Regex("<title\\b[^>]*>(.*?)</title\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val attrCache = ConcurrentHashMap<String, Regex>()
    private val imgTag = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val brackets = Regex("[\\[\\]]")

    private val IMAGE_ATTRS = listOf("data-src", "data-original", "data-lazy-src", "src")

    const val SCAN_LIMIT = 200_000
    const val VALUE_LIMIT = 800

    private fun attrPattern(name: String) = attrCache.getOrPut(name) {
        Regex("(?:^|\\s)" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>\"']+))", RegexOption.IGNORE_CASE)
    }

    fun attribute(tag: String, name: String): String? {
        val match = attrPattern(name).find(tag) ?: return null
        val value = match.groupValues[1].ifEmpty { match.groupValues[2].ifEmpty { match.groupValues[3] } }
        val decoded = collapse(decodeEntities(value))
        return decoded.ifBlank { null }
    }

    fun metaContent(html: String, keys: List<String>): String? {
        val source = html.take(SCAN_LIMIT)
        val found = HashMap<String, String>()
        for (match in metaTag.findAll(source)) {
            val tag = match.value
            val key = attribute(tag, "property") ?: attribute(tag, "name") ?: attribute(tag, "itemprop") ?: continue
            val content = attribute(tag, "content") ?: continue
            found.putIfAbsent(key.lowercase(Locale.ROOT), content)
        }
        keys.forEach { wanted -> found[wanted.lowercase(Locale.ROOT)]?.let { return it } }
        return null
    }

    fun titleTag(html: String): String? {
        val match = titleTag.find(html.take(SCAN_LIMIT)) ?: return null
        return collapse(decodeEntities(match.groupValues[1]))
    }

    fun text(fragment: String): String = collapse(decodeEntities(fragment.replace(tags, " ")))

    fun collapse(value: String): String = value.replace(whitespace, " ").trim().take(VALUE_LIMIT)

    /** 标准 HTML 属性与正文转义（单遍扫描，不会二次编码）。 */
    fun escape(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /** 标准单遍 HTML 实体解码，免疫 `&amp;lt;` 二次解码注入。 */
    fun decodeEntities(value: String): String {
        if (value.indexOf('&') < 0) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char != '&') { out.append(char); index++; continue }
            val end = value.indexOf(';', index + 1)
            if (end < 0 || end - index > 12) { out.append(char); index++; continue }
            val body = value.substring(index + 1, end)
            val replacement = when {
                body.startsWith("#x", true) -> body.drop(2).toIntOrNull(16)?.let(::fromCodePoint)
                body.startsWith("#") -> body.drop(1).toIntOrNull()?.let(::fromCodePoint)
                else -> named[body.lowercase(Locale.ROOT)]
            }
            if (replacement == null) { out.append(char); index++ } else { out.append(replacement); index = end + 1 }
        }
        return out.toString()
    }

    private fun fromCodePoint(value: Int): String? = try {
        if (value in 0x20..0x10FFFF) String(Character.toChars(value)) else null
    } catch (_: IllegalArgumentException) { null }

    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "mdash" to "—", "ndash" to "–", "hellip" to "…", "middot" to "·",
        "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "laquo" to "«", "raquo" to "»",
        "times" to "×", "copy" to "©", "reg" to "®", "trade" to "™", "deg" to "°", "bull" to "•",
        "ensp" to " ", "emsp" to " ", "thinsp" to " ", "shy" to "", "minus" to "−", "plusmn" to "±",
        "frac12" to "½", "sect" to "§", "para" to "¶", "prime" to "′", "rarr" to "→", "larr" to "←"
    )

    fun extractArticle(html: String, baseUrl: String = ""): String {
        if (html.isBlank()) return ""
        val source = html.take(600_000)

        var s = source
            .replace(Regex("<(script|style|noscript|svg|iframe|header|footer|nav|aside|button|form)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ")

        s = s.replace(Regex("<pre\\b[^>]*>(?:<code\\b[^>]*>)?(.*?)(?:</code>)?</pre>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))) { m ->
            val code = m.groupValues[1].replace(tags, "").trim()
            "\n\n```\n${decodeEntities(code)}\n```\n\n"
        }

        s = s.replace(Regex("<h1\\b[^>]*>(.*?)</h1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "\n\n# $1\n\n")
            .replace(Regex("<h2\\b[^>]*>(.*?)</h2>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "\n\n## $1\n\n")
            .replace(Regex("<h3\\b[^>]*>(.*?)</h3>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "\n\n### $1\n\n")
            .replace(Regex("<h[4-6]\\b[^>]*>(.*?)</h[4-6]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "\n\n#### $1\n\n")

        s = s.replace(Regex("<blockquote\\b[^>]*>(.*?)</blockquote>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))) { m ->
            val content = m.groupValues[1].replace(tags, " ")
            val lines = decodeEntities(content).lines().map { it.trim() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) "" else "\n\n" + lines.joinToString("\n") { "> $it" } + "\n\n"
        }

        s = s.replace(Regex("<li\\b[^>]*>(.*?)</li>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "\n- $1\n")

        s = s.replace(Regex("<(strong|b)\\b[^>]*>(.*?)</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "**$2**")
            .replace(Regex("<(em|i)\\b[^>]*>(.*?)</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "*$2*")
            .replace(Regex("<code\\b[^>]*>(.*?)</code>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "`$1`")

        s = s.replace(imgTag) { m ->
            val tag = m.value
            val src = IMAGE_ATTRS.firstNotNullOfOrNull { name ->
                attribute(tag, name)?.let { Links.absolute(baseUrl, it) }.orEmpty().takeIf { it.isNotEmpty() }
            } ?: return@replace ""
            val spacer = listOf("width", "height").any { attribute(tag, it) in setOf("1", "1px") }
            if (spacer) return@replace ""
            val alt = attribute(tag, "alt").orEmpty().replace(brackets, "").take(200)
            "\n\n![${alt}]($src)\n\n"
        }

        s = s.replace(Regex("""<a\b[^>]*href=["'](https?://[^"'\s]+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))) { m ->
            val href = m.groupValues[1].trim()
            val text = m.groupValues[2].replace(tags, " ").trim()
            val cleanText = decodeEntities(text).replace(whitespace, " ").trim()
            if (cleanText.isBlank() || cleanText.equals(href, ignoreCase = true)) href
            else "[$cleanText]($href)"
        }

        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</?(p|div|section|article|tr|hr|table|tbody)\\b[^>]*>"), "\n\n")

        val stripped = s.replace(tags, " ")
        val decoded = decodeEntities(stripped)

        val lines = mutableListOf<String>()
        var inCodeBlock = false
        for (rawLine in decoded.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                lines.add(line)
                continue
            }
            if (inCodeBlock) {
                lines.add(rawLine)
                continue
            }
            if (line.isBlank()) {
                if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
                continue
            }
            val collapsed = line.replace(Regex("[ \\t]{2,}"), " ")
            lines.add(pangu(collapsed))
        }

        val result = lines.joinToString("\n").replace(Regex("\\n{3,}"), "\n\n").trim()
        return result.take(35_000)
    }

    fun pangu(text: String): String {
        if (text.isEmpty()) return text
        return text
            .replace(Regex("([\\u4e00-\\u9fa5])([a-zA-Z0-9])"), "$1 $2")
            .replace(Regex("([a-zA-Z0-9])([\\u4e00-\\u9fa5])"), "$1 $2")
    }
}
