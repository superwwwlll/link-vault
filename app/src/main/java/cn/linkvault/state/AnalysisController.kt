package cn.linkvault

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.room.withTransaction
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal class AnalysisController(
    private val context: Context,
    private val db: VaultDb,
    private val scope: CoroutineScope,
    private val config: () -> AiConfig,
    private val verified: () -> Boolean,
    private val fetchEnabled: () -> Boolean,
    private val onClear: (String) -> Unit = {},
    private val prefs: VaultPreferences = VaultPreferences(context),
    private val readRecord: (Context, String) -> AnalysisRecord? = AnalysisStore::read
) {
    var auto by mutableStateOf(prefs.analysisAuto); private set
    var profile by mutableStateOf(prefs.analysisProfile); private set
    var templates by mutableStateOf(prefs.loadAnalysisTemplates()); private set
    var selected by mutableStateOf(prefs.analysisTemplateId); private set
    val active: AnalysisTemplate get() = templates.firstOrNull { it.id == selected } ?: templates.first()
    val records = mutableStateMapOf<String, AnalysisRecord>()
    val states = mutableStateMapOf<String, String>()
    val streaming = mutableStateMapOf<String, String>()
    val errors = mutableStateMapOf<String, String>()
    private val jobs = mutableMapOf<String, Job>()
    private val automatic = mutableSetOf<String>()
    private val loaded = mutableSetOf<String>()
    private val loading = mutableMapOf<String, Job>()
    private val versions = mutableMapOf<String, Long>()
    private val queue = Semaphore(1)

    fun auto(value: Boolean) {
        auto = value; prefs.analysisAuto = value
        if (!value) automatic.toList().forEach { cancel(it) }
    }
    fun profile(value: String) { profile = value.take(4_000); prefs.analysisProfile = profile }
    fun select(id: String) { selected = id; prefs.analysisTemplateId = id }
    fun updateTemplate(name: String, prompt: String) {
        templates = templates.map { if (it.id == active.id) it.copy(name = name.take(40), prompt = prompt.take(6_000)) else it }
        prefs.saveAnalysisTemplates(templates)
    }
    fun addTemplate() {
        val next = AnalysisTemplate(UUID.randomUUID().toString(), "自定义框架", Analysis.defaults.first().prompt)
        templates = templates + next; prefs.saveAnalysisTemplates(templates); select(next.id)
    }
    fun removeTemplate() {
        if (templates.size <= 1) return
        templates = templates.filterNot { it.id == active.id }; prefs.saveAnalysisTemplates(templates); select(templates.first().id)
    }

    fun load(key: String) {
        if (key in loaded || key in loading || key in records) return
        val version = versions[key] ?: 0L
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val record = withContext(Dispatchers.IO) { readRecord(context, key) }
                // 请求可以先发布新记录；迟到的读盘永远不能覆盖它。
                if ((versions[key] ?: 0L) == version && key !in records) {
                    if (record != null) records[key] = record
                    loaded.add(key)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if ((versions[key] ?: 0L) == version && key !in records) errors[key] = "本机 AI 记录读取失败，可重新分析；原文未改动"
            }
            finally { if (loading[key] === coroutineContext[Job]) loading.remove(key) }
        }
        loading[key] = job
        job.start()
    }

    fun afterBookmarkSave(id: Long) { if (auto) reschedule("b-$id") }
    fun afterNoteSave(note: Note) {
        val key = "n-${note.id}"
        if (note.secret) clear(key) else if (auto) reschedule(key)
    }
    private fun reschedule(key: String) {
        if (jobs.containsKey(key)) cancel(key)
        run(key, automaticRequest = true)
    }
    fun cancel(key: String) = cancelRequest(key, restoreRecord = true)
    private fun cancelRequest(key: String, restoreRecord: Boolean) {
        versions[key] = (versions[key] ?: 0L) + 1
        jobs.remove(key)?.cancel(); automatic.remove(key); states.remove(key); streaming.remove(key)
        loading.remove(key)?.cancel()
        if (restoreRecord && key !in records) { loaded.remove(key); load(key) }
    }
    fun clear(key: String) {
        onClear(key)
        cancelRequest(key, restoreRecord = false); records.remove(key); loaded.remove(key); errors.remove(key); streaming.remove(key)
        // 小文件删除同步完成，避免立即重新分析与异步删除互相覆盖。
        AnalysisStore.delete(context, key)
    }

    /** 每次请求前重新读库，私密笔记没有任何可上传路径。 */
    private suspend fun source(key: String, allowFetch: Boolean): String {
        val id = key.substringAfter('-').toLong()
        if (key.startsWith("n-")) {
            val note = db.notes().byId(id) ?: error("笔记已不存在")
            require(!note.secret) { "私密笔记不参与 AI 分析或对话" }
            return note.text
        }
        val item = db.bookmarks().byId(id)?.takeIf { it.deletedAt == 0L } ?: error("收藏已删除")
        var body = withContext(Dispatchers.IO) { Snapshots.get(context, id) }
        if (body.isNullOrBlank() && allowFetch && fetchEnabled() && item.url.startsWith("https://", true)) {
            states[key] = "正在提取正文…"
            body = runCatching { withContext(Dispatchers.IO) { Net.fetchArticle(item.url) } }.getOrNull()
            if (!body.isNullOrBlank()) {
                val current = db.bookmarks().byId(id)
                require(current != null && current.deletedAt == 0L && current.url == item.url) { "收藏已变化，本次抓取未保存" }
                // 文件写入与主线程的编辑/删除不交错。
                Snapshots.save(context, id, body)
            }
        }
        if (!body.isNullOrBlank()) return bookmarkSource(item, body)
        val hasMeta = item.title.isNotBlank() || item.summary.isNotBlank() || item.notes.isNotBlank()
        require(hasMeta) {
            if (!fetchEnabled()) "没有正文：请开启「页面信息抓取」，或补充标题/备注后再分析"
            else "没有可分析的正文，请补充标题/备注或粘贴为普通笔记"
        }
        return bookmarkMetaSource(item)
    }

    private fun bookmarkSource(item: Bookmark, body: String): String =
        "标题：${item.title}\n链接：${item.url}\n我的备注：${item.notes}\n\n$body"

    private fun bookmarkMetaSource(item: Bookmark): String =
        "（注：未抓取到网页正文，以下仅依据已保存的标题、网页描述与个人备注整理，严禁编造原文细节）\n" +
            "标题：${item.title}\n链接：${item.url}\n网页描述：${item.summary}\n我的备注：${item.notes}"

    private fun currentBookmarkSource(item: Bookmark, body: String?): String =
        if (!body.isNullOrBlank()) bookmarkSource(item, body) else bookmarkMetaSource(item)

    /** 只由用户确认调用，不发网络请求；标签与现有标签合并。 */
    fun applySuggestions(key: String) = applyBookmarkSuggestions(key, applyTitle = true, tagsToMerge = null)

    /** 仅替换收藏标题，不改动现有标签。 */
    fun applySuggestedTitle(key: String) = applyBookmarkSuggestions(key, applyTitle = true, tagsToMerge = emptyList())

    /** 单独追加某一个推荐标签，不覆盖标题，也不因改过备注而锁死。 */
    fun applySuggestedTag(key: String, tag: String) {
        val clean = tag.trim()
        if (!key.startsWith("b-") || clean.isEmpty() || jobs.containsKey(key) || states.containsKey(key)) return
        val id = key.substringAfter('-').toLong()
        val version = (versions[key] ?: 0L) + 1
        versions[key] = version
        states[key] = "正在添加标签…"; errors.remove(key)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                queue.withPermit {
                    db.withTransaction {
                        val current = db.bookmarks().byId(id)?.takeIf { it.deletedAt == 0L } ?: error("收藏已删除")
                        val tags = TagRules.mergeCsv(current.tags, listOf(clean))
                        check(db.bookmarks().setTags(id, tags) == 1) { "收藏已不存在" }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (versions[key] == version) errors[key] = e.localizedMessage ?: "添加标签失败，请重试" }
            finally { if (versions[key] == version) { states.remove(key); jobs.remove(key) } }
        }
        jobs[key] = job
        job.start()
    }

    private fun applyBookmarkSuggestions(key: String, applyTitle: Boolean, tagsToMerge: List<String>?) {
        if (!key.startsWith("b-") || jobs.containsKey(key) || states.containsKey(key)) return
        val record = records[key] ?: return
        if (applyTitle && record.suggestedTitle.isBlank()) return
        val mergeList = tagsToMerge ?: record.suggestedTags
        val id = key.substringAfter('-').toLong()
        val version = (versions[key] ?: 0L) + 1
        versions[key] = version
        states[key] = if (mergeList.isEmpty()) "正在应用标题…" else "正在应用标题与标签…"; errors.remove(key)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                queue.withPermit {
                    val body = withContext(Dispatchers.IO) { Snapshots.get(context, id) }
                    val updated = db.withTransaction {
                        val current = db.bookmarks().byId(id)?.takeIf { it.deletedAt == 0L } ?: error("收藏已删除")
                        require(Analysis.hash(currentBookmarkSource(current, body)) == record.hash) { "收藏内容已变化，请重新分析后再应用建议" }
                        val nextTitle = if (applyTitle) record.suggestedTitle else current.title
                        val nextTags = if (mergeList.isNotEmpty()) TagRules.mergeCsv(current.tags, mergeList) else current.tags
                        if (applyTitle) check(db.bookmarks().setTitle(id, nextTitle) == 1) { "收藏已不存在" }
                        if (mergeList.isNotEmpty()) check(db.bookmarks().setTags(id, nextTags) == 1) { "收藏已不存在" }
                        current.copy(title = nextTitle, tags = nextTags)
                    }
                    val next = record.copy(hash = Analysis.hash(currentBookmarkSource(updated, body)), updatedAt = System.currentTimeMillis())
                    AnalysisStore.save(context, key, next)
                    records[key] = next
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (versions[key] == version) errors[key] = e.localizedMessage ?: "应用标题与标签失败，请重试" }
            finally { if (versions[key] == version) { states.remove(key); jobs.remove(key) } }
        }
        jobs[key] = job
        job.start()
    }

    fun run(key: String, question: String? = null, automaticRequest: Boolean = false) {
        if (jobs.containsKey(key)) return
        if (question != null && (question.isBlank() || question.length > Analysis.MAX_QUESTION)) return
        val selectedTemplate = active
        val system = Analysis.system(profile, selectedTemplate.prompt)
        val suggest = question == null && key.startsWith("b-")
        val connection = config()
        val version = (versions[key] ?: 0L) + 1
        versions[key] = version
        errors.remove(key); streaming.remove(key); states[key] = "等待分析…"
        if (automaticRequest) automatic.add(key)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                queue.withPermit {
                    require(verified() && AiProviders.fingerprint(connection) == AiProviders.fingerprint(config())) { "请先在设置里测试当前 AI 连接，验证通过后才能分析或对话" }
                    require(connection.ready && connection.model.isNotBlank()) { "请先在设置里填好 AI 的 https 接口、模型和密钥" }
                    require(selectedTemplate.prompt.isNotBlank()) { "提示词框架不能为空" }
                    val old = records[key] ?: withContext(Dispatchers.IO) {
                        if (question == null) runCatching { readRecord(context, key) }.getOrNull()
                        else readRecord(context, key)
                    }
                    // 先恢复落盘的旧总结；新请求失败或取消也不会使旧记录消失。
                    if (old != null) { records[key] = old; loaded.add(key) }
                    val text = source(key, allowFetch = true)
                    val hash = Analysis.hash(text)
                    if (automaticRequest && old?.hash == hash) { records[key] = old; return@withPermit }
                    if (question != null) require(old != null && old.hash == hash) { "正文已变化或还没有总结，请先重新分析再继续对话" }
                    states[key] = if (question == null) "正在分析…" else "正在回答…"
                    val existingTags = if (suggest) withContext(Dispatchers.IO) { Links.tagTotals(db.bookmarks().all()).map { it.first } } else emptyList()
                    val requestSystem = if (question == null) {
                        system + (if (suggest) Analysis.suggestionsInstruction(existingTags) else "")
                    } else old!!.system
                    val answer = if (suggest) {
                        Analysis.answer(connection, requestSystem, text, null, null)
                    } else {
                        Analysis.answerStreaming(connection, requestSystem, text, if (question == null) null else old, question) { partial ->
                            scope.launch {
                                if (versions[key] == version) streaming[key] = partial
                            }
                        }
                    }
                    val suggestions = if (suggest) Analysis.parseSuggestionsOrFallback(answer) else null
                    // 网络返回后再次验证，防止删除/加密/改正文期间旧结果落盘。
                    require(Analysis.hash(source(key, allowFetch = false)) == hash) { "内容已变化，本次结果未保存，请重新分析" }
                    val record = if (question == null) AnalysisRecord(hash, system, selectedTemplate.name, text.length,
                        listOf(AnalysisMessage("assistant", suggestions?.summary ?: answer)),
                        suggestedTitle = suggestions?.title.orEmpty(), suggestedTags = suggestions?.tags.orEmpty())
                    else old!!.copy(messages = old.messages + AnalysisMessage("user", question) + AnalysisMessage("assistant", answer), updatedAt = System.currentTimeMillis())
                    // 小 JSON 在主线程原子落盘，取消/转私密不会与 IO 写入交错使明文记录复活。
                    AnalysisStore.save(context, key, record)
                    records[key] = record; loaded.add(key); errors.remove(key); streaming.remove(key)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (versions[key] == version) errors[key] = Secrets.redact(e.localizedMessage, connection.apiKey, "AI 分析失败，请重试")
            }
            finally {
                if (versions[key] == version) {
                    states.remove(key); streaming.remove(key); jobs.remove(key); automatic.remove(key)
                    if (key !in records) {
                        loading.remove(key)?.cancel(); loaded.remove(key); load(key)
                    }
                }
            }
        }
        jobs[key] = job
        job.start()
    }
}
