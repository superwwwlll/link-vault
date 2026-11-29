package cn.linkvault

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * 轻量本地全文检索索引：覆盖离线正文快照、译文与 AI 总结/对话。
 *
 * 按条目 ID 懒加载并缓存于内存，正文或 AI 记录更新时调用 [invalidate] 失效，
 * 无需新增 Room 迁移即可实现跨正文与 AI 总结的瞬时检索。
 */
internal object FullTextIndex {
    private val cache = ConcurrentHashMap<Long, String>()

    fun invalidate(id: Long) {
        cache.remove(id)
    }

    fun clear() {
        cache.clear()
    }

    fun search(context: Context, ids: List<Long>, query: String): Set<Long> {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty() || ids.isEmpty()) return emptySet()
        val matched = HashSet<Long>()
        for (id in ids) {
            val corpus = corpusFor(context, id)
            if (corpus.isEmpty()) continue
            if (terms.all { term -> corpus.contains(term, ignoreCase = true) }) {
                matched.add(id)
            }
        }
        return matched
    }

    private fun corpusFor(context: Context, id: Long): String = cache.computeIfAbsent(id) {
        val sb = StringBuilder()
        Snapshots.get(context, id)?.let { sb.append(it).append('\n') }
        Snapshots.getTranslation(context, id)?.let { sb.append(it).append('\n') }
        runCatching { AnalysisStore.read(context, "b-$id") }.getOrNull()?.let { record ->
            if (record.suggestedTitle.isNotBlank()) sb.append(record.suggestedTitle).append('\n')
            record.messages.forEach { sb.append(it.text).append('\n') }
        }
        sb.toString()
    }
}
