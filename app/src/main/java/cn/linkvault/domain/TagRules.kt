package cn.linkvault

import java.util.Locale

internal enum class TagSort(val label: String) {
    COUNT("数量最多"), NAME("名称 A–Z")
}

/**
 * 标签领域的唯一权威规则实现（解析、归一键、统计、排序、单标签校验、合并与批量改删）。
 */
internal object TagRules {
    private val SEPARATORS = charArrayOf(',', '，', ';', '；', '\n')

    fun key(tag: String): String = tag.trim().lowercase(Locale.ROOT)

    fun sanitizeSingleTag(value: String): String =
        value.replace('\r', ' ').replace('\t', ' ').trim()

    fun parse(value: String): List<String> {
        val seen = LinkedHashSet<String>()
        return value.split(*SEPARATORS)
            .map(::sanitizeSingleTag)
            .filter { it.isNotEmpty() && seen.add(key(it)) }
    }

    fun formatCsv(tags: Iterable<String>): String =
        parse(tags.joinToString(",")).joinToString(",")

    fun mergeCsv(existingCsv: String, incoming: Iterable<String>): String =
        (parse(existingCsv) + incoming).distinctBy(::key).joinToString(",")

    fun isValidSingleTag(value: String, maxLength: Int = VaultLimits.MAX_TAGS_CHARS): Boolean =
        value.isNotEmpty() &&
            value.length <= maxLength &&
            value == value.trim() &&
            !value.any { it == '\r' || it == '\n' || it == '\t' } &&
            parse(value).singleOrNull() == value

    /** 兼容旧版备份中可能含内部 `\t`/`\r` 的单标签，但拒绝空串、首尾空白、超长或含标签分隔符。 */
    fun isValidBackupSingleTag(value: String, maxLength: Int = VaultLimits.MAX_TAGS_CHARS): Boolean {
        if (value.isBlank() || value.length > maxLength || value != value.trim()) return false
        val clean = sanitizeSingleTag(value)
        return clean.isNotEmpty() && parse(clean) == listOf(clean)
    }

    fun totals(tagCsvRows: Iterable<String>): List<Pair<String, Int>> {
        val names = LinkedHashMap<String, String>()
        val counts = LinkedHashMap<String, Int>()
        tagCsvRows.forEach { csv ->
            parse(csv).forEach { tag ->
                val k = key(tag)
                names.putIfAbsent(k, tag)
                counts[k] = (counts[k] ?: 0) + 1
            }
        }
        return counts.keys.sorted().map { names[it].orEmpty() to (counts[it] ?: 0) }
    }

    /** 将 [csv] 中的 [from] 标签重命名/合并为 [target]；若原本未包含 [from] 则返回 null。 */
    fun renameInCsv(csv: String, from: String, target: String): String? {
        val tags = parse(csv)
        val fromKey = key(from)
        if (tags.none { key(it) == fromKey }) return null
        val targetKey = key(target)
        val next = tags.filterNot { key(it) == fromKey }.toMutableList()
        if (next.none { key(it) == targetKey }) next.add(target)
        return next.joinToString(",")
    }

    /** 从 [csv] 中移除 [target] 标签；若原本未包含则返回 null。 */
    fun removeFromCsv(csv: String, target: String): String? {
        val tags = parse(csv)
        val targetKey = key(target)
        if (tags.none { key(it) == targetKey }) return null
        return tags.filterNot { key(it) == targetKey }.joinToString(",")
    }

    /** 按归一键匹配标签筛选，并在多文本字段上做不区分大小写的关键词匹配。 */
    fun matchesFields(tagsCsv: String, search: String, filterTag: String, vararg fields: String): Boolean {
        val wanted = key(filterTag)
        val tagOk = filterTag.isEmpty() || parse(tagsCsv).any { key(it) == wanted }
        if (!tagOk) return false
        if (search.isBlank()) return true
        val needle = search.trim()
        return tagsCsv.contains(needle, ignoreCase = true) || fields.any { it.contains(needle, ignoreCase = true) }
    }
}

/** 标签输入归一：中英文逗号、分号、换行都算分隔符，并按归一键去重。 */
fun parseTags(value: String): List<String> = TagRules.parse(value)

internal fun visibleTags(totals: List<Pair<String, Int>>, query: String, sort: TagSort): List<Pair<String, Int>> {
    val filtered = totals.filter { it.first.contains(query, ignoreCase = true) }
    val byName = compareBy<Pair<String, Int>> { TagRules.key(it.first) }.thenBy { it.first }
    return filtered.sortedWith(if (sort == TagSort.COUNT) compareByDescending<Pair<String, Int>> { it.second }.then(byName) else byName)
}

internal fun validTagRename(from: String, to: String): Boolean {
    val target = to.trim()
    return TagRules.isValidSingleTag(target) && TagRules.key(from) != TagRules.key(target)
}
