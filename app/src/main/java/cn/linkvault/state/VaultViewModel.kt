package cn.linkvault

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class DeletionUndo(val ids: Set<Long>, val deletedAt: Long, val token: String = UUID.randomUUID().toString())
internal data class ConversationDraft(val question: String = "", val pendingQuestion: String? = null, val baselineSize: Int = 0)

/**
 * 应用顶层状态编排门面。
 *
 * 复杂子域已解耦下沉至独立深模块：
 * - 本地偏好与会话键：[VaultPreferences]、[VaultSavedState]
 * - 笔记与主密码会话：[NotesController]
 * - AI 阅读助手：[AnalysisController]
 * - 备份导入导出：[BackupCoordinator]
 * - 应用内自更新：[UpdateController]
 * - 协程互斥与错误收敛：[BusyRunner]
 */
class VaultViewModel(private val app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val db = VaultDb.get(app)
    private val dao = db.bookmarks()
    private val prefs = VaultPreferences(app)
    private val savedState = VaultSavedState(saved)

    private val installed: Pair<String, Long> = runCatching {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION") val legacy = info.versionCode
            legacy.toLong()
        }
        info.versionName.orEmpty() to code
    }.getOrDefault("" to 0L)

    val installedVersionCode: Long get() = installed.second
    val installedVersionName: String get() = installed.first
    val versionLabel: String =
        if (installed.second > 0L) "链藏 ${installed.first}（build ${installed.second}）" else "链藏"

    // ------------------------------------------------------------ 全局反馈与互斥门控（最先初始化）

    var error by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null); private set
    private val runner = BusyRunner(viewModelScope, ::fail)
    val busy: Boolean get() = runner.busy

    fun fail(text: String) { error = text.take(600) }
    fun clearError() { error = null }
    fun toast(text: String) { message = text.take(600) }
    fun clearMessage() { message = null }

    // ------------------------------------------------------------ 导航、筛选与阅读状态

    var theme by mutableStateOf(prefs.theme); private set
    var compactCollection by mutableStateOf(prefs.compactCollection); private set
    var tab by mutableIntStateOf(savedState.tab); private set
    var detailId by mutableStateOf(savedState.detailId); private set
    var scope by mutableIntStateOf(savedState.scope); private set
    var sortOrder by mutableIntStateOf(savedState.readSortOrder(prefs.sortOrder)); private set
    var trashOpen by mutableStateOf(savedState.trashOpen); private set
    var search by mutableStateOf(savedState.search); private set
    var filter by mutableStateOf(savedState.filter); private set
    var settingsTarget by mutableStateOf<String?>(null)
    private var settingsReturn = 0

    var analysisConversationKey by mutableStateOf<String?>(null); private set
    private val conversationDrafts = mutableStateMapOf<String, ConversationDraft>()

    var currentSnapshot by mutableStateOf<String?>(null); private set
    var fetchingSnapshot by mutableStateOf(false); private set
    var currentTranslation by mutableStateOf<String?>(null); private set
    var translating by mutableStateOf(false); private set
    var translateStep by mutableStateOf(0 to 0); private set

    var fetchEnabled by mutableStateOf(prefs.fetchEnabled); private set
    var aiEnabled by mutableStateOf(prefs.aiEnabled); private set
    var aiEndpoint by mutableStateOf(prefs.aiEndpoint); private set
    var aiModel by mutableStateOf(prefs.aiModel); private set
    var aiKey by mutableStateOf(prefs.aiKey); private set
    private var aiVerifiedHash by mutableStateOf(prefs.aiVerifiedHash)
    var aiTesting by mutableStateOf(false); private set
    var aiTestResult by mutableStateOf(""); private set
    internal var aiProvider by mutableStateOf(prefs.readAiProvider(aiEndpoint)); private set

    var items by mutableStateOf(emptyList<Bookmark>()); private set
    var trashItems by mutableStateOf(emptyList<Bookmark>()); private set
    private var readJob: Job? = null
    private var trashJob: Job? = null
    var readFailed by mutableStateOf(false); private set
    var loading by mutableStateOf(true); private set
    var notice by mutableStateOf<String?>(null); private set
    var pending by mutableStateOf(savedState.pending); private set
    var pendingTitle by mutableStateOf(savedState.pendingTitle); private set
    var pendingHtml by mutableStateOf(savedState.pendingHtml); private set
    var detected by mutableStateOf(savedState.detected); private set
    var fetchingId by mutableStateOf<Long?>(null); private set
    var clipboardCandidate by mutableStateOf<String?>(null); private set
    var clipboardText by mutableStateOf<String?>(null); private set
    private var lastDismissedClipboard: String? = null
    private var lastDismissedText: String? = null
    var fullTextMatches by mutableStateOf<Set<Long>>(emptySet()); private set
    private var fullTextJob: Job? = null
    var quickCaptureOpen by mutableStateOf(false); private set

    internal var deletionUndo by mutableStateOf<DeletionUndo?>(null); private set
    private var undoInFlightToken: String? = null
    private val autoFetchQueue = Semaphore(2)

    var draft by mutableStateOf(savedState.restoreBookmarkDraft() ?: prefs.restoreProcessDraft(PROCESS_TOKEN)); private set

    // ------------------------------------------------------------ 子域深模块控制器

    internal val analysis = AnalysisController(
        context = app,
        db = db,
        scope = viewModelScope,
        config = ::currentAiConfig,
        verified = { aiVerified },
        fetchEnabled = { fetchEnabled },
        onClear = { key ->
            clearConversationDraft(key)
            if (analysisConversationKey == key) closeAnalysisConversation()
        },
        prefs = prefs
    )

    val notes = NotesController(
        db = db,
        scope = viewModelScope,
        savedState = savedState,
        toast = ::toast,
        fail = ::fail,
        onSaved = { analysis.afterNoteSave(it) },
        onDeleted = { analysis.clear("n-$it") }
    )

    private val backups = BackupCoordinator(
        app = app,
        db = db,
        prefs = prefs,
        savedState = savedState,
        scope = viewModelScope,
        runner = runner,
        masterForBackup = notes::masterForBackup,
        onAfterImport = notes::afterImport,
        toast = ::toast,
        fail = ::fail
    )

    private val updater = UpdateController(
        app = app,
        prefs = prefs,
        scope = viewModelScope,
        installedVersionCode = installedVersionCode,
        versionLabel = versionLabel,
        onMessage = { message = it }
    )

    internal val relay = RelaySyncController(
        app = app,
        db = db,
        prefs = prefs,
        scope = viewModelScope,
        toast = ::toast
    )

    init {
        reload()
        reloadTrash()
        detailId?.let(::loadSnapshot)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val cutoff = System.currentTimeMillis() - VaultLimits.TRASH_RETENTION_MS
                val gone = dao.trashedIdsBefore(cutoff)
                dao.purgeTrash(cutoff)
                gone.forEach { id ->
                    Snapshots.delete(app, id)
                    AnalysisStore.delete(app, "b-$id")
                }
            }
        }
    }

    // ------------------------------------------------------------ 导航与界面偏好

    fun theme(value: String) {
        if (value in listOf("system", "light", "dark")) {
            theme = value
            prefs.theme = value
        }
    }

    fun compactCollection(value: Boolean) {
        compactCollection = value
        prefs.compactCollection = value
    }

    fun tab(value: Int) {
        if (value == 3 && tab != 3) settingsReturn = tab
        closeAnalysisConversation()
        tab = value
        savedState.tab = value
        clearMessage()
    }

    fun openSettings(page: String) {
        closeAnalysisConversation()
        closeDetail()
        edit(null)
        notes.edit(null)
        tab(3)
        settingsTarget = page
    }

    fun closeSettings() {
        val back = settingsReturn
        settingsReturn = 0
        tab(back)
    }

    fun scope(value: Int) {
        if (value in 0..3) {
            scope = value
            savedState.scope = value
            clearMessage()
        }
    }

    fun setSort(value: Int) {
        if (value in 0..3) {
            sortOrder = value
            savedState.writeSortOrder(value)
            prefs.sortOrder = value
        }
    }

    fun show(item: Bookmark) {
        closeAnalysisConversation()
        detailId = item.id
        savedState.detailId = item.id
        loadSnapshot(item.id)
        clearMessage()
    }

    fun closeDetail() {
        detailId = null
        savedState.detailId = null
        currentSnapshot = null
        currentTranslation = null
        clearMessage()
    }

    fun tag(value: String) {
        scope(0)
        filter(value)
        search("")
        closeDetail()
        tab(0)
    }

    fun openTrash() { trashOpen = true; savedState.trashOpen = true }
    fun closeTrash() { trashOpen = false; savedState.trashOpen = false }

    fun search(value: String) {
        search = value.take(VaultLimits.MAX_SEARCH_CHARS)
        savedState.search = search
        refreshFullTextSearch(search)
    }

    fun refreshFullTextSearch(query: String = search) {
        fullTextJob?.cancel()
        if (query.isBlank()) {
            fullTextMatches = emptySet()
            return
        }
        val ids = items.map { it.id }
        fullTextJob = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { FullTextIndex.search(app, ids, query) }
            if (search == query) fullTextMatches = found
        }
    }

    fun openQuickCapture() { quickCaptureOpen = true }
    fun closeQuickCapture() { quickCaptureOpen = false }

    /** flomo 式单框极速录入：有链接直接存收藏，纯文字存笔记，支持行内 `#标签`。 */
    fun submitQuickCapture(rawText: String, extraTags: List<String> = emptyList()) {
        val parsed = QuickCaptureParser.parse(rawText, extraTags)
        if (parsed == null) {
            fail("请先粘贴链接或输入内容")
            return
        }
        when (parsed) {
            is QuickCaptureResult.PlainNote -> {
                quickCaptureOpen = false
                notes.capture(parsed.text)
            }
            is QuickCaptureResult.Link -> {
                val key = runCatching { Links.canonical(parsed.url) }.getOrNull()
                if (key == null) {
                    fail("链接格式不正确")
                    return
                }
                runner.launch(errorPrefix = "收录失败") {
                    if (dao.byKey(key) != null) {
                        quickCaptureOpen = false
                        toast("此链接已存在于收藏中")
                        return@launch
                    }
                    val now = System.currentTimeMillis()
                    val tagsCsv = TagRules.formatCsv(parsed.tags)
                    val item = Bookmark(
                        url = parsed.url,
                        canonical = key,
                        title = Links.fallbackTitle(parsed.url),
                        notes = parsed.note,
                        tags = tagsCsv,
                        createdAt = now,
                        updatedAt = now
                    )
                    val id = dao.insert(item)
                    quickCaptureOpen = false
                    tab(0)
                    toast("已收录")
                    relay.onBookmarkChanged(key)
                    autoComplete(item.copy(id = id))
                }
            }
        }
    }

    /** 从底部极速录入框一键展开到完整编辑页，保留已输入的网址、备注与 `#标签`。 */
    fun expandQuickCaptureToEditor(rawText: String) {
        quickCaptureOpen = false
        when (val parsed = QuickCaptureParser.parse(rawText)) {
            is QuickCaptureResult.Link -> edit(
                Draft(
                    url = parsed.url,
                    notes = parsed.note,
                    tags = TagRules.formatCsv(parsed.tags)
                )
            )
            is QuickCaptureResult.PlainNote -> edit(Draft(notes = parsed.text))
            null -> edit(Draft())
        }
    }

    fun filter(value: String) {
        filter = value
        savedState.filter = value
    }

    fun openAnalysisConversation(key: String) {
        if (AnalysisStore.validKey(key)) {
            analysisConversationKey = key
            analysis.load(key)
        }
    }

    fun closeAnalysisConversation() { analysisConversationKey = null }

    internal fun conversationDraft(key: String): ConversationDraft = conversationDrafts[key] ?: ConversationDraft()
    internal fun conversationQuestion(key: String, value: String) {
        conversationDrafts[key] = conversationDraft(key).copy(question = value.take(Analysis.MAX_QUESTION))
    }
    internal fun beginConversationQuestion(key: String, sent: String, baseline: Int) {
        conversationDrafts[key] = conversationDraft(key).copy(pendingQuestion = sent, baselineSize = baseline)
    }
    internal fun finishConversationQuestion(key: String, succeeded: Boolean) {
        val current = conversationDraft(key)
        conversationDrafts[key] = current.copy(
            question = if (succeeded && current.question.trim() == current.pendingQuestion) "" else current.question,
            pendingQuestion = null
        )
    }
    internal fun clearConversationDraft(key: String) { conversationDrafts.remove(key) }

    // ------------------------------------------------------------ 离线正文快照与抓取

    fun fetchEnabled(value: Boolean) {
        fetchEnabled = value
        prefs.fetchEnabled = value
    }

    private fun loadSnapshot(id: Long) {
        currentTranslation = null
        translating = false
        viewModelScope.launch {
            val pair = withContext(Dispatchers.IO) { Snapshots.get(app, id) to Snapshots.getTranslation(app, id) }
            if (detailId == id) {
                currentSnapshot = pair.first
                currentTranslation = pair.second
            }
        }
    }

    private suspend fun fetchAndSaveSnapshot(item: Bookmark): String {
        val text = withContext(Dispatchers.IO) { Net.fetchArticle(item.url) }
        val current = dao.byId(item.id)
        require(current != null && current.deletedAt == 0L && current.url == item.url) { "收藏已变化，本次正文未保存" }
        Snapshots.save(app, item.id, text)
        return text
    }

    private fun autoComplete(item: Bookmark) {
        if (!fetchEnabled || !item.url.startsWith("https://", true)) {
            analysis.afterBookmarkSave(item.id)
            return
        }
        viewModelScope.launch {
            autoFetchQueue.withPermit {
                val current = dao.byId(item.id)
                if (current == null || current.deletedAt != 0L || current.url != item.url) return@withPermit
                if (fetchEnabled) {
                    fetchingId = item.id
                    try {
                        val head = try { withContext(Dispatchers.IO) { Net.fetchHead(item.url) } }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                        val latest = dao.byId(item.id)
                        if (latest == null || latest.deletedAt != 0L || latest.url != item.url) return@withPermit
                        var applied = latest.title
                        var updatedForRelay = false
                        if (head != null && !head.isEmpty) {
                            applied = Titles.resolve(item.url, latest.title, head.title, head.siteName)
                            dao.applyFetch(
                                item.id,
                                head.description.take(VaultLimits.MAX_SUMMARY_CHARS),
                                head.siteName.take(VaultLimits.MAX_SITE_NAME_CHARS),
                                applied,
                                head.image.ifBlank { latest.image },
                                System.currentTimeMillis()
                            )
                            updatedForRelay = true
                        }
                        if (fetchEnabled) {
                            val text = try { fetchAndSaveSnapshot(latest) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                            if (text != null) updatedForRelay = true
                            if (text != null && detailId == item.id) currentSnapshot = text
                            if (text != null && Titles.meaningless(item.url, applied)) {
                                val derived = Titles.fromArticle(text)
                                if (derived.isNotEmpty()) dao.setTitle(item.id, derived.take(Titles.LIMIT))
                            }
                        }
                        if (updatedForRelay) relay.onBookmarkChanged(latest.canonical)
                    } finally {
                        if (fetchingId == item.id) fetchingId = null
                    }
                }
                analysis.afterBookmarkSave(item.id)
            }
        }
    }

    fun fetch(item: Bookmark) {
        if (busy) return
        if (!fetchEnabled) { fail("页面信息抓取未开启。请先到「设置 → 联网抓取」打开开关。"); return }
        if (!item.url.startsWith("https://", true)) { fail("只抓取 https 链接，这一条是明文 http，为安全起见已跳过"); return }
        fetchingId = item.id
        val started = runner.launch(errorPrefix = "抓取失败", onFinally = { fetchingId = null }) {
            val head = withContext(Dispatchers.IO) { Net.fetchHead(item.url) }
            val title = Titles.resolve(item.url, item.title, head.title, head.siteName)
            check(
                dao.applyFetch(
                    item.id,
                    head.description.take(VaultLimits.MAX_SUMMARY_CHARS),
                    head.siteName.take(VaultLimits.MAX_SITE_NAME_CHARS),
                    title,
                    head.image.ifBlank { item.image },
                    System.currentTimeMillis()
                ) == 1
            ) { "收藏已不存在" }
            relay.onBookmarkChanged(item.canonical)
            toast(if (head.isEmpty) "页面里没有找到标题或描述" else "已抓取页面标题与描述")
        }
        if (!started) fetchingId = null
    }

    fun captureSnapshot(item: Bookmark) {
        if (busy || fetchingSnapshot) return
        if (!fetchEnabled) { toast("请先在设置中开启「页面信息抓取」"); return }
        if (!item.url.startsWith("https://", true)) { toast("只能抓取 https 链接"); return }
        fetchingSnapshot = true
        viewModelScope.launch {
            try {
                val text = fetchAndSaveSnapshot(item)
                if (detailId == item.id) currentSnapshot = text
                relay.onBookmarkChanged(item.canonical)
                toast("已提取 Markdown 正文快照 (${text.length} 字)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("正文抓取失败: ${e.message ?: "未知错误"}")
            } finally {
                fetchingSnapshot = false
            }
        }
    }

    fun removeSnapshot(id: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Snapshots.delete(app, id) }
            if (detailId == id) {
                currentSnapshot = null
                currentTranslation = null
            }
            toast("已删除正文快照")
        }
    }

    fun tidyTitles() {
        runner.launch(errorPrefix = "整理标题失败，改动已整体回滚") {
            val rows = dao.all()
            val plans = withContext(Dispatchers.IO) {
                rows.mapNotNull { item ->
                    val next = Titles.resolve(item.url, item.title, "", item.siteName, Snapshots.get(app, item.id))
                    if (next.isEmpty() || next == item.title) null else Triple(item.id, next, item.canonical)
                }
            }
            if (plans.isEmpty()) { toast("没有需要整理的标题"); return@launch }
            db.withTransaction {
                plans.forEach { (id, title, _) -> check(dao.setTitle(id, title) == 1) { "收藏已不存在" } }
            }
            relay.onBookmarksChanged(plans.map { it.third })
            toast("已按内容整理 ${plans.size} 条标题，原文与笔记未改动")
        }
    }

    // ------------------------------------------------------------ AI 连接与翻译

    private fun currentAiConfig(): AiConfig = AiConfig(aiEndpoint, aiKey, aiModel)

    val aiVerified: Boolean
        get() = aiVerifiedHash.isNotEmpty() && aiVerifiedHash == AiProviders.fingerprint(currentAiConfig())

    val canTranslate: Boolean
        get() = aiEnabled && currentAiConfig().ready

    internal fun selectAiProvider(provider: AiProvider) {
        if (aiProvider != provider.id) clearAiKey()
        aiProvider = provider.id
        prefs.writeAiProvider(provider.id)
        if (provider.id != "custom") {
            aiEndpoint(provider.endpoint)
            aiModel(provider.model)
        }
        aiTestResult = ""
    }

    fun testAiConnection() {
        if (aiTesting) return
        val connection = currentAiConfig()
        aiTesting = true
        aiTestResult = "正在测试…"
        viewModelScope.launch {
            try {
                Analysis.answer(connection, "请简短回答。", "连接测试，请只回答 OK。", null, null)
                if (connection == currentAiConfig()) {
                    aiVerifiedHash = AiProviders.fingerprint(connection)
                    prefs.aiVerifiedHash = aiVerifiedHash
                    aiTestResult = "连接验证通过"
                } else {
                    aiTestResult = "配置已变化，请重新测试"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aiVerifiedHash = ""
                prefs.clearAiVerifiedHash()
                aiTestResult = "连接失败：${Secrets.redact(e.localizedMessage, connection.apiKey, "未知错误")}"
            } finally {
                aiTesting = false
            }
        }
    }

    fun aiEnabled(value: Boolean) { aiEnabled = value; prefs.aiEnabled = value }
    fun aiEndpoint(value: String) { aiEndpoint = value.trim(); prefs.aiEndpoint = aiEndpoint }
    fun aiModel(value: String) { aiModel = value.trim().take(100); prefs.aiModel = aiModel }
    fun aiKey(value: String) { aiKey = value.trim(); prefs.aiKey = aiKey }
    fun clearAiKey() { aiKey = ""; prefs.clearAiKey(); toast("已清除接口密钥") }

    fun translate(item: Bookmark) {
        if (translating || busy) return
        val source = currentSnapshot
        if (source.isNullOrBlank()) { fail("这条还没有正文快照，先提取正文再翻译"); return }
        if (!aiEnabled) { fail("先在「设置 → AI 翻译」打开开关"); return }
        val config = currentAiConfig()
        if (!config.ready) { fail("接口地址必须是 https，并且要填密钥"); return }
        translating = true
        translateStep = 0 to 0
        viewModelScope.launch {
            try {
                val text = Translate.translate(config, source) { done, total -> translateStep = done to total }
                if (detailId == item.id) currentTranslation = text
                withContext(Dispatchers.IO) { Snapshots.saveTranslation(app, item.id, text) }
                toast("已译成简体中文 · ${text.length} 字")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail("翻译失败：${Secrets.redact(e.localizedMessage, config.apiKey, "未知错误")}")
            } finally {
                translating = false
            }
        }
    }

    // ------------------------------------------------------------ 收藏查询、操作与回收站

    fun reload() {
        readJob?.cancel()
        loading = true
        readFailed = false
        readJob = viewModelScope.launch {
            dao.observe()
                .catch {
                    if (it is CancellationException) throw it
                    loading = false
                    readFailed = true
                    fail("读取失败，请重试：${it.localizedMessage}")
                }
                .collect { items = it; loading = false }
        }
    }

    private fun reloadTrash() {
        trashJob?.cancel()
        trashJob = viewModelScope.launch {
            dao.observeTrash()
                .catch { if (it is CancellationException) throw it; fail("读取回收站失败：${it.localizedMessage}") }
                .collect { trashItems = it }
        }
    }

    fun visible(): List<Bookmark> {
        val searching = search.isNotBlank()
        val filtered = items.filter { item ->
            when (scope) {
                1 -> !item.archived && !item.read
                2 -> !item.archived && item.read
                3 -> item.archived
                // 默认「全部收藏」在主动输入搜索词时联合检索已归档，避免归档后搜不到旧文章。
                else -> searching || !item.archived
            }
        }.filter { item ->
            matches(item, search, filter) ||
                (searching && TagRules.matchesFields(item.tags, "", filter) && item.id in fullTextMatches)
        }

        return when (sortOrder) {
            1 -> filtered.sortedWith(compareBy<Bookmark> { !it.pinned }.thenBy { it.createdAt }.thenBy { it.id })
            2 -> filtered.sortedWith(compareBy<Bookmark> { !it.pinned }.thenBy { it.title.lowercase(Locale.ROOT) }.thenByDescending { it.createdAt })
            3 -> filtered.sortedWith(compareBy<Bookmark> { !it.pinned }.thenBy { Links.siteName(it.url).lowercase(Locale.ROOT) }.thenByDescending { it.createdAt })
            else -> filtered
        }
    }

    private fun act(success: String, block: suspend () -> Unit) {
        runner.launch(errorPrefix = "操作失败") {
            block()
            toast(success)
        }
    }

    fun togglePin(item: Bookmark) = act(if (item.pinned) "已取消置顶" else "已置顶") {
        check(dao.pin(item.id, !item.pinned) == 1) { "收藏已不存在" }
    }

    fun toggleRead(item: Bookmark) = act(if (item.read) "已标为未读" else "已标为已读") {
        check(dao.markRead(item.id, !item.read) == 1) { "收藏已不存在" }
    }

    fun toggleArchived(item: Bookmark) = act(if (item.archived) "已移出归档" else "已归档") {
        check(dao.archive(item.id, !item.archived) == 1) { "收藏已不存在" }
        if (!item.archived && detailId == item.id) closeDetail()
    }

    fun bulkMarkRead(ids: Set<Long>) = bulkAct(ids, "已标记为已读") { dao.markReadBulk(it, true) }
    fun bulkArchive(ids: Set<Long>) = bulkAct(ids, "已归档") { dao.archiveBulk(it, true) }

    private fun bulkAct(ids: Set<Long>, success: String, block: suspend (List<Long>) -> Int) {
        if (ids.isEmpty()) return
        runner.launch(errorPrefix = "批量操作失败") {
            block(ids.toList())
            toast(success)
        }
    }

    fun delete(id: Long) {
        runner.launch(errorPrefix = "删除失败") {
            val at = System.currentTimeMillis()
            check(dao.softDelete(id, at) == 1) { "收藏已不存在" }
            if (detailId == id) closeDetail()
            deletionUndo = DeletionUndo(setOf(id), at)
            toast("已移入回收站，可在 30 天内恢复")
        }
    }

    fun bulkDelete(ids: Set<Long>) {
        if (ids.isEmpty()) return
        runner.launch(errorPrefix = "批量删除失败") {
            val now = System.currentTimeMillis()
            val deleted = db.withTransaction { ids.filter { dao.softDelete(it, now) == 1 }.toSet() }
            check(deleted.isNotEmpty()) { "收藏已不存在" }
            deletionUndo = DeletionUndo(deleted, now)
            toast("已移入回收站，可在 30 天内恢复")
        }
    }

    fun restoreTrash(item: Bookmark) = act("已恢复收藏") {
        check(dao.restore(item.id) == 1) { "这条收藏已不存在" }
        relay.onBookmarkChanged(item.canonical)
    }

    internal fun dismissDeletionUndo(expected: DeletionUndo) {
        if (deletionUndo?.token == expected.token) deletionUndo = null
    }

    internal fun undoDeletion(expected: DeletionUndo) {
        if (deletionUndo?.token != expected.token || undoInFlightToken != null) return
        undoInFlightToken = expected.token
        runner.launchAfterIdle(
            errorPrefix = "撤销失败",
            onFinally = { undoInFlightToken = null },
            beforeAcquireCheck = {
                if (deletionUndo?.token != expected.token) {
                    toast("删除批次已变化，可到回收站恢复")
                    false
                } else {
                    true
                }
            }
        ) {
            val restored = db.withTransaction {
                expected.ids.count { id ->
                    val current = dao.byId(id)
                    current != null && current.deletedAt == expected.deletedAt && dao.restore(id) == 1
                }
            }
            dismissDeletionUndo(expected)
            toast(if (restored > 0) "已撤销删除，恢复 $restored 条收藏" else "收藏已恢复或不再可撤销")
        }
    }

    fun deleteForever(item: Bookmark) = act("已永久删除") {
        check(dao.deleteForever(item.id) == 1) { "这条收藏已不存在" }
        analysis.clear("b-${item.id}")
        withContext(Dispatchers.IO) { Snapshots.delete(app, item.id) }
        if (detailId == item.id) currentSnapshot = null
    }

    // ------------------------------------------------------------ 标签管理

    fun renameTag(from: String, to: String) {
        val target = to.trim()
        if (target.isEmpty()) { fail("标签名不能为空"); return }
        if (target.length > VaultLimits.MAX_TAGS_CHARS) { fail("标签名过长"); return }
        if (!TagRules.isValidSingleTag(target)) { fail("标签名不能包含逗号、分号、制表符或换行"); return }
        if (Links.tagKey(target) == Links.tagKey(from)) { fail("新旧标签名相同"); return }
        runner.launch(errorPrefix = "重命名失败，改动已回滚") {
            val touched = mutableListOf<String>()
            val merged = db.withTransaction {
                var moved = 0
                dao.all().forEach { item ->
                    val updated = TagRules.renameInCsv(item.tags, from, target) ?: return@forEach
                    require(updated.length <= VaultLimits.MAX_TAGS_CHARS) { "「${item.title.ifBlank { item.url }}」的标签会超出长度上限" }
                    dao.setTags(item.id, updated)
                    touched += item.canonical
                    moved++
                }
                moved
            }
            if (touched.isNotEmpty()) relay.onBookmarksChanged(touched)
            if (filter.isNotEmpty() && Links.tagKey(filter) == Links.tagKey(from)) filter(target)
            toast(if (merged == 0) "没有收藏在用这个标签" else "已把 $merged 条收藏的标签改为「$target」")
        }
    }

    fun deleteTag(tag: String) {
        runner.launch(errorPrefix = "删除标签失败，改动已回滚") {
            val touched = mutableListOf<String>()
            val changed = db.withTransaction {
                var hit = 0
                dao.all().forEach { item ->
                    val updated = TagRules.removeFromCsv(item.tags, tag) ?: return@forEach
                    dao.setTags(item.id, updated)
                    touched += item.canonical
                    hit++
                }
                hit
            }
            if (touched.isNotEmpty()) relay.onBookmarksChanged(touched)
            if (filter.isNotEmpty() && Links.tagKey(filter) == Links.tagKey(tag)) filter("")
            toast(if (changed == 0) "没有收藏在用这个标签" else "已从 $changed 条收藏上移除「$tag」")
        }
    }

    // ------------------------------------------------------------ 采集、草稿与保存

    fun edit(value: Draft?) {
        draft = value
        savedState.saveBookmarkDraft(value)
        prefs.saveProcessDraft(value, PROCESS_TOKEN)
    }

    fun open(item: Bookmark) {
        notice = null
        edit(Draft(item.id, item.url, item.title, item.notes, item.tags))
    }

    fun extractText(text: String, html: String = "", suggested: String = "") {
        val urls = Links.extract(text.take(VaultLimits.MAX_URL_CHARS), html)
        if (urls.isEmpty()) { fail("没有找到有效的 HTTP/HTTPS 链接"); return }
        notice = if (urls.size > 1) "检测到 ${urls.size} 个链接，本次仅取第一个；其余链接请分别收藏。" else null
        detected = urls
        savedState.detected = urls
        val old = draft ?: Draft()
        val fromHtml = if (html.isBlank()) "" else Links.titleFromHtml(html, urls.first())
        val title = old.title.ifBlank { suggested.ifBlank { fromHtml }.ifBlank { Links.fallbackTitle(urls.first()) } }
        edit(old.copy(url = urls.first(), title = title.take(VaultLimits.MAX_TITLE_CHARS)))
    }

    fun paste(text: String, html: String) = extractText(text, html)

    fun pasteFromClipboard(context: Context) {
        val shared = Capture.clipboard(context)
        if (shared.text.isBlank() && shared.html.isBlank()) fail("剪贴板里没有可用的文字")
        else paste(shared.text, shared.html)
    }

    fun receiveIntent(intent: android.content.Intent?) {
        val editId = intent?.getLongExtra(QuickShareHandler.EXTRA_EDIT_BOOKMARK_ID, 0L) ?: 0L
        if (editId > 0L) {
            intent?.removeExtra(QuickShareHandler.EXTRA_EDIT_BOOKMARK_ID)
            viewModelScope.launch {
                val target = withContext(Dispatchers.IO) { dao.byId(editId) }
                if (target != null && target.deletedAt == 0L) {
                    tab(0)
                    open(target)
                }
            }
            return
        }
        val shared = Capture.fromShare(intent) ?: return
        if (shared.text.isBlank() && shared.html.isBlank()) fail("分享中没有可识别的链接文字")
        else receive(shared)
        intent?.removeExtra(android.content.Intent.EXTRA_TEXT)
        intent?.removeExtra("android.intent.extra.HTML_TEXT")
    }

    fun receive(text: String) = receive(Shared(text))

    fun receive(shared: Shared) {
        if (shared.text.isBlank() && shared.html.isBlank()) { fail("分享中没有可识别的链接文字"); return }
        if (analysisConversationKey != null) {
            queuePendingShare(shared)
            toast("新分享已暂存，退出对话后可处理；多次分享只保留最新一条")
            return
        }
        if (draft != null || busy || preview != null) {
            queuePendingShare(shared)
            fail("收到新分享，当前草稿未覆盖。完成或取消编辑后，可点击“处理待收分享”。多次分享只保留最新一条待收内容。")
        } else {
            edit(Draft())
            extractText(shared.text, shared.html, shared.title)
        }
    }

    private fun queuePendingShare(shared: Shared) {
        pending = shared.text.take(VaultLimits.MAX_URL_CHARS)
        savedState.pending = pending
        pendingTitle = shared.title.take(VaultLimits.MAX_TITLE_CHARS)
        savedState.pendingTitle = pendingTitle
        pendingHtml = shared.html.take(VaultLimits.MAX_PENDING_HTML_CHARS)
        savedState.pendingHtml = pendingHtml
    }

    fun importPending() {
        if (draft != null || notes.draft != null || analysisConversationKey != null || busy) return
        val text = pending ?: return
        val title = pendingTitle.orEmpty()
        val html = pendingHtml.orEmpty()
        pending = null; savedState.pending = null
        pendingTitle = null; savedState.pendingTitle = null
        pendingHtml = null; savedState.pendingHtml = null
        receive(Shared(text, title, html))
    }

    fun cancel() {
        if (!busy) {
            edit(null)
            notice = null
            detected = emptyList()
            savedState.detected = emptyList()
        }
    }

    fun checkClipboard(context: Context) {
        if (draft != null || notes.draft != null || detailId != null || busy || trashOpen) return
        val text = Capture.primaryClipPlainText(context) ?: return
        val urls = Links.extract(text.take(4000))
        if (urls.isEmpty()) {
            val plain = text.take(NoteCrypto.MAX_TEXT)
            if (plain.length < 4 || plain == lastDismissedText || notes.rows.any { it.text == plain }) return
            clipboardText = plain
            return
        }
        val candidate = urls.first()
        if (candidate == lastDismissedClipboard) return
        val key = runCatching { Links.canonical(candidate) }.getOrNull() ?: return
        if (items.any { it.canonical == key || it.url == candidate }) return
        if (trashItems.any { it.canonical == key || it.url == candidate }) return
        clipboardCandidate = candidate
    }

    fun dismissClipboard() {
        clipboardCandidate?.let { lastDismissedClipboard = it }
        clipboardText?.let { lastDismissedText = it }
        clipboardCandidate = null
        clipboardText = null
    }

    fun saveClipboardAsNote() {
        val text = clipboardText ?: return
        dismissClipboard()
        notes.capture(text)
    }

    fun quickSaveClipboard() {
        val url = clipboardCandidate ?: return
        dismissClipboard()
        if (busy) return
        val key = runCatching { Links.canonical(url) }.getOrNull() ?: return
        runner.launch(errorPrefix = "收录失败") {
            if (dao.byKey(key) != null) {
                toast("此链接已存在于收藏中")
                return@launch
            }
            val now = System.currentTimeMillis()
            val item = Bookmark(url = url, canonical = key, title = Links.fallbackTitle(url), createdAt = now, updatedAt = now)
            val id = dao.insert(item)
            toast("已收录剪贴板链接")
            relay.onBookmarkChanged(key)
            autoComplete(item.copy(id = id))
        }
    }

    fun randomRead() {
        if (items.isEmpty()) { toast("暂无收藏可供温故"); return }
        val pool = when (scope) {
            1 -> items.filter { !it.archived && !it.read }
            2 -> items.filter { !it.archived && it.read }
            3 -> items.filter { it.archived }
            else -> items.filter { !it.archived && !it.read }.ifEmpty { items.filter { !it.archived } }
        }
        val scoped = if (filter.isNotBlank()) pool.filter { matches(it, "", filter) } else pool
        val target = scoped.randomOrNull() ?: items.filter { !it.archived }.randomOrNull() ?: items.randomOrNull()
        if (target != null) {
            show(target)
            toast("为你翻出：${Links.displayTitle(target.url, target.title)}")
        } else {
            toast("暂无符合条件的收藏可供温故")
        }
    }

    fun save() {
        val d = draft ?: return
        if (busy) return
        val url = d.url.trim()
        val key = try { Links.canonical(url) } catch (e: IllegalArgumentException) { fail(e.message ?: "链接无效"); return }
        runner.launch(errorPrefix = "保存失败，草稿已保留，请重试") {
            val existing = if (d.id == 0L) null else dao.byId(d.id)
            if (d.id != 0L && existing == null) { fail("原收藏已不存在，草稿已保留"); return@launch }
            val duplicate = dao.byKey(key)
            if (duplicate != null && duplicate.id != d.id) {
                fail("此链接已收藏：${Links.displayTitle(duplicate.url, duplicate.title)}。请返回列表编辑已有收藏。")
                return@launch
            }
            val now = System.currentTimeMillis()
            val tags = parseTags(d.tags).joinToString(",")
            val title = Titles.collapse(d.title).take(Titles.LIMIT)
            val item = existing?.copy(
                url = url, canonical = key, title = title, notes = d.notes.trim(), tags = tags, updatedAt = now
            ) ?: Bookmark(
                url = url, canonical = key, title = title, notes = d.notes.trim(), tags = tags,
                createdAt = now, updatedAt = now
            )
            val id = if (d.id == 0L) dao.insert(item) else { check(dao.update(item) == 1) { "原收藏已不存在" }; d.id }
            val written = item.copy(id = id)
            show(written)
            tab(0)
            relay.onBookmarkChanged(written.canonical)
            if (existing != null && existing.url != written.url) {
                analysis.clear("b-$id")
                withContext(Dispatchers.IO) { Snapshots.delete(app, id) }
                currentSnapshot = null
                currentTranslation = null
            }
            if (written.fetchedAt == 0L || existing?.url != written.url) autoComplete(written)
            else analysis.afterBookmarkSave(id)
            edit(null)
            notice = null
            detected = emptyList()
            savedState.detected = emptyList()
        }
    }

    fun saveAllDetected() {
        val urls = detected
        if (urls.isEmpty()) return
        runner.launch(errorPrefix = "批量收藏失败，已整体回滚") {
            var added = 0
            var skipped = 0
            val written = mutableListOf<Bookmark>()
            db.withTransaction {
                val now = System.currentTimeMillis()
                urls.forEach { raw ->
                    val key = runCatching { Links.canonical(raw) }.getOrNull() ?: return@forEach
                    if (dao.byKey(key) != null) { skipped++; return@forEach }
                    val item = Bookmark(url = raw, canonical = key, title = Links.fallbackTitle(raw), createdAt = now, updatedAt = now)
                    written += item.copy(id = dao.insert(item))
                    added++
                }
            }
            edit(null)
            notice = null
            detected = emptyList()
            savedState.detected = emptyList()
            tab(0)
            toast("已收藏 $added 条，跳过 $skipped 条重复链接")
            if (written.isNotEmpty()) relay.onBookmarksChanged(written.map { it.canonical })
            written.forEach(::autoComplete)
        }
    }

    // ------------------------------------------------------------ 备份与导入导出（委托 BackupCoordinator）

    val preview: ImportPreview? get() = backups.preview
    val lastBackupAt: Long get() = backups.lastBackupAt
    val backupFolder: String get() = backups.backupFolder

    fun setBackupFolder(uri: Uri) = backups.setBackupFolder(uri)
    fun clearBackupFolder() = backups.clearBackupFolder()
    fun backupNow() = backups.backupNow()
    fun prepareImport(uri: Uri) = backups.prepareImport(uri)
    fun cancelImport() = backups.cancelImport()
    fun confirmImport() = backups.confirmImport()
    fun exportEncrypted(uri: Uri, password: CharArray) = backups.exportEncrypted(uri, password)
    fun prepareEncryptedImport(uri: Uri, password: CharArray) = backups.prepareEncryptedImport(uri, password)
    fun export(uri: Uri) = backups.exportJson(uri)
    fun exportHtml(uri: Uri) = backups.exportHtml(uri)
    fun exportMarkdown(uri: Uri) = backups.exportMarkdown(uri)
    fun exportPortalHtml(uri: Uri) = backups.exportPortalHtml(uri)
    fun exportFullArchive(uri: Uri) = backups.exportFullArchive(uri)

    // ------------------------------------------------------------ 应用内更新（委托 UpdateController）

    val updateChecking: Boolean get() = updater.checking
    val updateDownloading: Boolean get() = updater.downloading
    val updateProgress: Float get() = updater.progress
    val updateBytes: Long get() = updater.bytes
    val updateTotal: Long get() = updater.total
    val updateSpeed: Long get() = updater.speed
    val available: Updater.Info? get() = updater.available
    val downloaded: File? get() = updater.downloaded
    val updateError: String? get() = updater.error
    val needInstallPermission: Boolean get() = updater.needInstallPermission
    val autoCheckUpdates: Boolean get() = updater.autoCheck
    val updateBannerDismissed: Boolean get() = updater.bannerDismissed

    fun dismissUpdateBanner() = updater.dismissBanner()
    fun autoCheckUpdates(value: Boolean) = updater.autoCheck(value)
    fun clearUpdateError() = updater.clearError()
    fun downloadedFile(): File? = updater.downloadedFile()
    fun checkUpdate(manual: Boolean) = updater.check(manual)
    fun downloadUpdate() = updater.download()
    fun installDownloaded() = updater.installDownloaded()
    fun canInstallNow(): Boolean = updater.canInstallNow()
    fun openDownloadInBrowser() = updater.openDownloadInBrowser()
    fun openInstallPermission() = updater.openInstallPermission()

    companion object {
        private val PROCESS_TOKEN: String = UUID.randomUUID().toString()
    }
}
