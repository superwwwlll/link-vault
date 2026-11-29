package cn.linkvault

/** 底部一框极速录入解析结果：识别到链接走收藏，纯文字走随手笔记。 */
internal sealed class QuickCaptureResult {
    data class Link(val url: String, val note: String, val tags: List<String>) : QuickCaptureResult()
    data class PlainNote(val text: String) : QuickCaptureResult()
}

/**
 * 解析 flomo 式单框输入：
 * - 自动提取首个合法链接与行内 `#标签`（如 `https://sspai.com/post/1 很实用 #阅读 #方法`）；
 * - 剩余文字整理为个人备注；无链接时整段作为随手笔记保留原样。
 */
internal object QuickCaptureParser {
    private val hashTagPattern = Regex("""(?:^|[\s\u3000])#([^\s#,，;；/]{1,24})""")

    fun parse(rawText: String, extraTags: List<String> = emptyList()): QuickCaptureResult? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null
        val urls = Links.extract(trimmed.take(VaultLimits.MAX_URL_CHARS))
        if (urls.isEmpty()) {
            return QuickCaptureResult.PlainNote(trimmed.take(NoteCrypto.MAX_TEXT))
        }
        val url = urls.first()
        val inlineTags = hashTagPattern.findAll(trimmed)
            .map { it.groupValues[1].trim() }
            .filter { TagRules.isValidSingleTag(it, maxLength = 24) }
            .toList()
        val allTags = (extraTags + inlineTags)
            .map { it.trim() }
            .filter { TagRules.isValidSingleTag(it, maxLength = 24) }
            .distinctBy(Links::tagKey)
            .take(10)
        val note = trimmed
            .replaceFirst(url, " ")
            .replace(hashTagPattern, " ")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .take(VaultLimits.MAX_BOOKMARK_NOTES_CHARS)
        return QuickCaptureResult.Link(url = url, note = note, tags = allTags)
    }
}
