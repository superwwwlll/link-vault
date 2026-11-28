package cn.linkvault

/**
 * 标题的离线整理。
 *
 * 全是纯字符串处理，不发起任何网络请求。统一收敛空白折叠、剥离站点名后缀、空壳词识别与从本地正文提炼标题。
 */
internal object Titles {
    const val LIMIT: Int = VaultLimits.MAX_TITLE_CHARS

    private val spaces = Regex("[\\s\\u00A0\\u2000-\\u200B\\u2028\\u2029\\u3000\\uFEFF]+")
    private val control = Regex("[\\u0000-\\u001F\\u007F]")

    /** 中文标题里的换行该接回句子，不留西文空格；中西文混排两侧的空格照原样保留。 */
    private val cjkGap = Regex(
        "(?<=[\\u2E80-\\u303F\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF\\uFF00-\\uFFEF]) " +
            "(?=[\\u2E80-\\u303F\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF\\uFF00-\\uFFEF])"
    )

    /** 站点名常见的分隔写法。刻意不含裸连字符，避免截断 "Well-Known" 等词。 */
    private val tails = listOf(" | ", " \uFF5C ", " |", " - ", " \u2013 ", " \u2014 ", " \u00B7 ", " \u2022 ", " _ ", "_", " \u00BB ", " \u300B ")
    private val bracketTail = Regex("\\s*[\\[\\u3010(\\uFF08\\u3008][^\\]\\u3011)\\uFF09\\u3009]{1,40}[\\]\\u3011)\\uFF09\\u3009]$")

    private val EMPTY_TITLES = setOf(
        "首页", "主页", "欢迎", "未命名", "无标题", "无标题文档", "新标签页", "新标签", "正文", "文章",
        "详情", "新闻", "原文", "登录", "注册", "加载中", "页面不存在", "出错了", "错误", "示例域名",
        "home", "homepage", "welcome", "untitled", "no title", "new page", "loading", "article", "post",
        "news", "document", "example domain", "sign in", "log in", "login", "error", "404", "404 not found",
        "page not found", "not found", "index"
    )

    private val EMPTY = EMPTY_TITLES.map { normalize(it) }.toSet()

    fun collapse(value: String): String =
        value.replace(control, " ").replace(spaces, " ").replace(cjkGap, "").trim().take(LIMIT)

    private fun normalize(value: String): String =
        value.lowercase().replace(spaces, "")

    /** 域名主干："bilibili.com" -> "bilibili"。 */
    private fun hostStemOf(url: String): String = Links.host(url).substringBefore(".").trimEnd('-')

    private fun knownOf(url: String, siteName: String): List<String> =
        listOf(siteName, Links.siteName(url), Links.host(url), hostStemOf(url)).map { normalize(it) }

    fun stripTails(url: String, title: String, siteName: String = ""): String {
        var value = title
        val known = knownOf(url, siteName).filter { it.isNotEmpty() }
        var steps = 0
        while (steps++ < 3) {
            val before = value
            bracketTail.find(value)?.let { match ->
                val inner = normalize(match.value)
                if (known.any { it.isNotEmpty() && inner.contains(it) }) value = value.removeSuffix(match.value).trim()
            }
            if (value != before) continue
            val cut = tails.mapNotNull { mark -> value.lastIndexOf(mark).takeIf { it > 0 } }
                .maxOrNull() ?: break
            val tail = value.substring(cut).let { t -> tails.fold(t) { s, mark -> s.removePrefix(mark) }.trim() }
            val normalized = normalize(tail)
            val droppable = tail.isNotBlank() && normalized.length <= 40 &&
                (known.any { it == normalized } || normalized.isEmpty() || EMPTY.contains(normalized))
            if (!droppable) break
            value = value.substring(0, cut).trim()
        }
        return value.trim()
    }

    fun meaningless(url: String, title: String): Boolean {
        val value = collapse(title)
        if (value.isBlank()) return true
        val normalized = normalize(value)
        if (normalized.length < 2) return true
        if (EMPTY.contains(normalized)) return true
        if (value.none { it.isLetterOrDigit() }) return true
        if (value.all { it.isDigit() }) return true
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) return true
        return knownOf(url, "").any { it.isNotEmpty() && it == normalized }
    }

    fun cleanse(url: String, title: String, siteName: String = ""): String {
        val value = collapse(stripTails(url, title, siteName))
        return if (meaningless(url, value)) "" else value
    }

    fun fromArticle(markdown: String): String {
        if (markdown.isBlank()) return ""
        val heading = markdown.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")?.trim().orEmpty()
        if (heading.length >= 4) return collapse(heading).take(80)

        val skip = listOf("#", ">", "-", "*", "!", "|", "```")
        val paragraph = markdown.lineSequence()
            .map { it.trim() }
            .firstOrNull { line -> line.isNotEmpty() && line.length >= 12 && skip.none { line.startsWith(it) } }
            ?: return ""
        val first = paragraph.split(Regex("[\\u3002\\uFF01\\uFF1F\\uFF1B;\uFF1A]")).firstOrNull { normalize(it).length >= 8 }.orEmpty().trim()
        if (first.length < 8) return ""
        return if (first.length > 48) collapse(first.take(48)) + "\u2026" else collapse(first)
    }

    fun resolve(url: String, stored: String, fetched: String, siteName: String = "", article: String? = null): String {
        val mine = cleanse(url, stored, siteName)
        if (mine.isNotEmpty()) return mine
        val page = cleanse(url, fetched, siteName)
        if (page.isNotEmpty()) return page
        if (article != null) {
            val derived = cleanse(url, fromArticle(article), siteName)
            if (derived.isNotEmpty()) return derived
        }
        return ""
    }
}
