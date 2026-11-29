package cn.linkvault

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AnalysisTest {
    private lateinit var app: Application
    private lateinit var db: VaultDb
    private lateinit var scope: CoroutineScope
    private lateinit var ai: AnalysisController
    private val config = AiConfig(AiProviders.default.endpoint, "fake-test-key", AiProviders.default.model)
    private val realTransport = Analysis.transport
    private var verified = true
    private val calls = java.util.concurrent.atomic.AtomicInteger()

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(app, VaultDb::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        ai = AnalysisController(app, db, scope, { config }, { verified }, { false })
        Analysis.transport = { _, _, _ -> calls.incrementAndGet(); response("## 核心观点\n有用的总结") }
    }
    @After fun teardown() {
        val job = scope.coroutineContext[Job]!!
        scope.cancel()
        runBlocking { withTimeout(10_000) { job.join() } }
        db.close(); Analysis.transport = realTransport; Dispatchers.resetMain()
    }
    private fun response(text: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop").put("message", JSONObject().put("content", text)))).toString()
    private fun waitUntil(condition: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!condition()) delay(5) } }
    private fun note(text: String = "研究方法与应用"): Note = runBlocking {
        val n = Note(text = text)
        n.copy(id = db.notes().insert(n)).also { ai.clear("n-${it.id}") }
    }

    @Test fun lateDiskLoadCannotReplaceANewerSuccessfulSummary() {
        val n = note(); val key = "n-${n.id}"
        val old = AnalysisRecord(Analysis.hash(n.text), "旧框架", "旧模板", n.text.length, listOf(AnalysisMessage("assistant", "旧总结")))
        AnalysisStore.save(app, key, old)
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        ai = AnalysisController(app, db, scope, { config }, { true }, { false }) { context, recordKey ->
            val value = AnalysisStore.read(context, recordKey)
            if (reads.incrementAndGet() == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
            value
        }
        try {
            ai.load(key); assertTrue(entered.await(5, TimeUnit.SECONDS))
            Analysis.transport = { _, _, _ -> response("新总结") }
            ai.run(key)
            waitUntil { ai.records[key]?.messages?.first()?.text == "新总结" && ai.states[key] == null }
        } finally { release.countDown() }
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]!!.children.toList().joinAll() } }
        assertEquals("新总结", ai.records[key]!!.messages.first().text)
        assertEquals(ai.records[key], AnalysisStore.read(app, key))
    }

    private fun sameGenerationLateLoad(lateFailure: Boolean) {
        val n = note(); val key = "n-${n.id}"
        val old = AnalysisRecord(Analysis.hash(n.text), "框架", "模板", n.text.length, listOf(AnalysisMessage("assistant", "旧总结")))
        AnalysisStore.save(app, key, old)
        val runRead = CountDownLatch(1); val loadRead = CountDownLatch(1)
        val releaseRun = CountDownLatch(1); val releaseLoad = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        ai = AnalysisController(app, db, scope, { config }, { true }, { false }) { context, recordKey ->
            val value = AnalysisStore.read(context, recordKey)
            when (reads.incrementAndGet()) {
                1 -> { runRead.countDown(); check(releaseRun.await(10, TimeUnit.SECONDS)) }
                2 -> { loadRead.countDown(); check(releaseLoad.await(10, TimeUnit.SECONDS)); if (lateFailure) error("迟到的读盘异常") }
            }
            value
        }
        try {
            Analysis.transport = { _, _, _ -> response("本轮新总结") }
            ai.run(key); assertTrue(runRead.await(5, TimeUnit.SECONDS))
            ai.load(key); assertTrue(loadRead.await(5, TimeUnit.SECONDS))
            releaseRun.countDown()
            waitUntil { ai.records[key]?.messages?.first()?.text == "本轮新总结" && ai.states[key] == null }
        } finally { releaseRun.countDown(); releaseLoad.countDown() }
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]!!.children.toList().joinAll() } }
        assertEquals("本轮新总结", ai.records[key]!!.messages.first().text)
        assertNull(ai.errors[key])
    }
    @Test fun sameGenerationLateReadCannotOverwriteSuccessfulAnalysis() = sameGenerationLateLoad(false)
    @Test fun sameGenerationLateReadErrorCannotPolluteSuccessfulAnalysis() = sameGenerationLateLoad(true)

    @Test fun clearWhileDiskReadIsBlockedCannotRevivePrivateRecord() {
        val n = note(); val key = "n-${n.id}"
        AnalysisStore.save(app, key, AnalysisRecord("hash", "框架", "模板", n.text.length, listOf(AnalysisMessage("assistant", "旧总结"))))
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        ai = AnalysisController(app, db, scope, { config }, { true }, { false }) { context, recordKey ->
            reads.incrementAndGet()
            val value = AnalysisStore.read(context, recordKey)
            entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); value
        }
        try {
            ai.load(key); assertTrue(entered.await(5, TimeUnit.SECONDS))
            ai.afterNoteSave(n.copy(secret = true))
            assertNull(AnalysisStore.read(app, key))
        } finally { release.countDown() }
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]!!.children.toList().joinAll() } }
        assertNull(ai.records[key]); assertNull(ai.errors[key]); assertEquals(1, reads.get())
    }

    @Test fun concurrentDiskLoadAndFailedAnalysisKeepThePreviousSummary() {
        val n = note(); val key = "n-${n.id}"
        val old = AnalysisRecord(Analysis.hash(n.text), "旧框架", "旧模板", n.text.length, listOf(AnalysisMessage("assistant", "保留的旧总结")))
        AnalysisStore.save(app, key, old)
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        ai = AnalysisController(app, db, scope, { config }, { true }, { false }) { context, recordKey ->
            val value = AnalysisStore.read(context, recordKey)
            if (reads.incrementAndGet() == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
            value
        }
        try {
            ai.load(key); assertTrue(entered.await(5, TimeUnit.SECONDS))
            Analysis.transport = { _, _, _ -> error("模拟请求失败") }
            ai.run(key)
            waitUntil { ai.errors[key] != null && ai.states[key] == null }
            assertEquals(old, ai.records[key])
        } finally { release.countDown() }
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]!!.children.toList().joinAll() } }
        assertEquals(old, ai.records[key])
    }

    @Test fun cancellingDuringDiskLoadAllowsPreviousRecordToReload() {
        val n = note(); val key = "n-${n.id}"
        val old = AnalysisRecord(Analysis.hash(n.text), "框架", "模板", n.text.length, listOf(AnalysisMessage("assistant", "原总结")))
        AnalysisStore.save(app, key, old)
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        ai = AnalysisController(app, db, scope, { config }, { true }, { false }) { context, recordKey ->
            val value = AnalysisStore.read(context, recordKey)
            if (reads.incrementAndGet() == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
            value
        }
        try {
            ai.load(key); assertTrue(entered.await(5, TimeUnit.SECONDS))
            ai.cancel(key)
            waitUntil { ai.records[key] != null }
            assertEquals(old, ai.records[key])
        } finally { release.countDown() }
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]!!.children.toList().joinAll() } }
        assertEquals(old, ai.records[key])
        ai.clear(key)
        assertNull(ai.records[key]); assertNull(AnalysisStore.read(app, key))
    }

    @Test fun sourceIsBoundedAndHistoryKeepsOnlyCompleteRecentPairs() {
        val messages = listOf(AnalysisMessage("assistant", "总结")) + (1..10).flatMap { listOf(AnalysisMessage("user", "问$it"), AnalysisMessage("assistant", "答$it")) }
        val record = AnalysisRecord("hash", "旧框架", "模板", 30_000, messages)
        val body = JSONObject(Analysis.request(config, "系统", "字".repeat(30_000), record, "继续问"))
        val sent = body.getJSONArray("messages")
        assertTrue(sent.getJSONObject(1).getString("content").contains("提供前24000字"))
        assertFalse(sent.getJSONObject(1).getString("content").contains("字".repeat(24_001)))
        assertEquals(16, sent.length())
        assertEquals("问5", sent.getJSONObject(3).getString("content"))
        assertEquals("继续问", sent.getJSONObject(15).getString("content"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
    }
    @Test fun recordsRoundTripAndAreSeparatedByKind() {
        val record = AnalysisRecord("hash", "提示词", "研究分析", 100, listOf(AnalysisMessage("assistant", "总结\n换行")), 123)
        assertEquals(record, AnalysisStore.decode(AnalysisStore.encode(record)))
        AnalysisStore.save(app, "b-901", record)
        AnalysisStore.save(app, "n-901", record.copy(template = "笔记"))
        assertEquals("研究分析", AnalysisStore.read(app, "b-901")!!.template)
        AnalysisStore.delete(app, "b-901")
        assertNull(AnalysisStore.read(app, "b-901"))
        assertEquals("笔记", AnalysisStore.read(app, "n-901")!!.template)
        AnalysisStore.delete(app, "n-901")
    }
    @Test fun autoIsOffUntilEnabledAndUnchangedSavesDoNotBillAgain() {
        val n = note(); val key = "n-${n.id}"
        ai.afterNoteSave(n)
        assertEquals(0, calls.get())
        ai.auto(true); ai.afterNoteSave(n)
        waitUntil { ai.records[key] != null && ai.states[key] == null }
        assertEquals(1, calls.get())
        ai.afterNoteSave(n)
        waitUntil { ai.states[key] == null }
        assertEquals(1, calls.get())
    }
    @Test fun summaryAndFollowupPersistAndUseOriginalFramework() {
        val n = note(); val key = "n-${n.id}"
        ai.profile("关注实验方法"); ai.run(key)
        waitUntil { ai.records[key] != null && ai.states[key] == null }
        val original = ai.records[key]!!.system
        ai.profile("另一个方向")
        var sent = ""
        Analysis.transport = { _, _, body -> sent = body; response("下一步建议") }
        ai.run(key, "怎么应用？")
        waitUntil { ai.records[key]!!.messages.size == 3 }
        assertEquals(original, JSONObject(sent).getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("怎么应用？", ai.records[key]!!.messages[1].text)
        val reopened = AnalysisController(app, db, scope, { config }, { true }, { false })
        reopened.load(key)
        waitUntil { reopened.records[key] != null }
        assertEquals(ai.records[key], reopened.records[key])
    }
    @Test fun changedBodyRequiresFreshSummaryAndFailureKeepsOldConversation() {
        val n = note(); val key = "n-${n.id}"
        ai.run(key); waitUntil { ai.records[key] != null && ai.states[key] == null }
        val old = ai.records[key]
        runBlocking { db.notes().update(n.copy(text = "改过的新正文")) }
        ai.run(key, "追问")
        waitUntil { ai.states[key] == null }
        assertTrue(ai.errors[key]!!.contains("正文已变化"))
        assertEquals(1, calls.get()); assertEquals(old, ai.records[key])
        Analysis.transport = { _, _, _ -> error("服务不可用 fake-test-key") }
        ai.run(key); waitUntil { ai.states[key] == null }
        assertEquals(old, ai.records[key]); assertFalse(ai.errors[key]!!.contains("fake-test-key"))
    }
    @Test fun privateNotesAndUnverifiedConfigsNeverUpload() {
        val n = note(); val key = "n-${n.id}"
        verified = false; ai.run(key)
        waitUntil { ai.states[key] == null }
        assertEquals(0, calls.get())
        verified = true
        runBlocking { db.notes().update(n.copy(text = "", secret = true, cipher = "cipher")) }
        ai.run(key); waitUntil { ai.states[key] == null }
        assertEquals(0, calls.get()); assertTrue(ai.errors[key]!!.contains("私密"))
    }
    @Test fun makingNotePrivateWhileAnswerIsPendingDeletesAllAiRecords() {
        val n = note(); val key = "n-${n.id}"
        ai.run(key); waitUntil { ai.records[key] != null && ai.states[key] == null }
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        Analysis.transport = { _, _, _ -> started.countDown(); release.await(5, TimeUnit.SECONDS); response("不该落盘") }
        ai.run(key, "追问")
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val secret = n.copy(text = "", cipher = "cipher", secret = true)
        runBlocking { db.notes().update(secret) }
        ai.afterNoteSave(secret); release.countDown()
        runBlocking { delay(100) }
        assertNull(ai.records[key]); assertNull(AnalysisStore.read(app, key))
    }
    @Test fun anotherSaveDuringAnalysisProcessesLatestBodyRatherThanDroppingIt() {
        val n = note(); val key = "n-${n.id}"
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        Analysis.transport = { _, _, body ->
            if (requests.incrementAndGet() == 1) { started.countDown(); release.await(5, TimeUnit.SECONDS) }
            response(JSONObject(body).getJSONArray("messages").getJSONObject(1).getString("content"))
        }
        ai.auto(true); ai.afterNoteSave(n)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val latest = n.copy(text = "最新保存的正文")
        runBlocking { db.notes().update(latest) }
        ai.afterNoteSave(latest); release.countDown()
        waitUntil { ai.records[key]?.hash == Analysis.hash(latest.text) && ai.states[key] == null }
        assertTrue(ai.records[key]!!.messages.first().text.contains(latest.text))
        assertEquals(2, requests.get())
    }
    @Test fun disablingAutoCancelsQueuedRequestsWithoutUploadingThem() {
        val first = note("第一篇"); val second = note("第二篇")
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        Analysis.transport = { _, _, _ -> calls.incrementAndGet(); started.countDown(); release.await(5, TimeUnit.SECONDS); response("总结") }
        ai.auto(true); ai.afterNoteSave(first)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        ai.afterNoteSave(second); ai.auto(false); release.countDown()
        runBlocking { delay(100) }
        assertEquals(1, calls.get())
        assertTrue(ai.states.isEmpty()); assertTrue(ai.records.isEmpty())
    }
    @Test fun missingBookmarkBodyDoesNotGuessFromUrl() {
        val id = runBlocking { db.bookmarks().insert(Bookmark(url = "https://example.com", canonical = "https://example.com")) }
        val key = "b-$id"; ai.clear(key); Snapshots.delete(app, id)
        ai.run(key); waitUntil { ai.states[key] == null }
        assertEquals(0, calls.get()); assertTrue(ai.errors[key]!!.contains("没有正文"))
    }
    @Test fun templatesAreEditablePersistentAndNeverAllDeleted() {
        ai.addTemplate(); ai.updateTemplate("我的模板", "按工作价值排序")
        val reopened = AnalysisController(app, db, scope, { config }, { true }, { false })
        assertEquals("我的模板", reopened.active.name)
        assertEquals("按工作价值排序", reopened.active.prompt)
        repeat(10) { reopened.removeTemplate() }
        assertEquals(1, reopened.templates.size)
    }
    @Test fun apiErrorsEmptyAndTruncatedOutputsAreNotSavedAsSummaries() {
        listOf("不是JSON", "{}", "{\"choices\":[]}", response(""), response("未完").replace("stop", "length")).forEach {
            assertTrue(runCatching { Analysis.reply(it) }.isFailure)
        }
        assertEquals("完整结果", Analysis.reply(response("完整结果")))
    }
    @Test fun presetsAndValidationFingerprintsAreSafe() {
        assertEquals("deepseek", AiProviders.default.id)
        AiProviders.presets.filter { it.id != "custom" }.forEach { assertTrue(it.endpoint.startsWith("https://")); assertTrue(it.endpoint.endsWith("/chat/completions")); assertTrue(it.console.startsWith("https://")) }
        assertNotEquals(AiProviders.fingerprint(config), AiProviders.fingerprint(config.copy(model = "other")))
        assertNotEquals(AiProviders.fingerprint(config), AiProviders.fingerprint(config.copy(apiKey = "other")))
        val custom = AiProviders.adapt(config.copy(endpoint = "https://example.com/chat/completions"), JSONObject())
        assertEquals(0, custom.length())
    }
    @Test fun bookmarkAnalysisSuggestsTitleAndTagsButOnlyConfirmationChangesBookmark() {
        val original = Bookmark(url = "https://example.com/study", canonical = "https://example.com/study", title = "原来的标题", notes = "我的备注", tags = "Research,收藏", pinned = true)
        val id = runBlocking { db.bookmarks().insert(original) }
        val key = "b-$id"; ai.clear(key); Snapshots.save(app, id, "关于结构化阅读和实践方法的正文")
        Analysis.transport = { _, _, body ->
            val system = JSONObject(body).getJSONArray("messages").getJSONObject(0).getString("content")
            assertTrue(system.contains("JSON 对象"))
            response("""{"summary":"## 核心观点\n值得尝试结构化阅读。","title":"结构化阅读：把知识变成行动","tags":["research","阅读方法","知识管理"]}""")
        }
        ai.run(key); waitUntil { ai.records[key] != null && ai.states[key] == null }
        val suggested = ai.records[key]!!
        assertEquals("结构化阅读：把知识变成行动", suggested.suggestedTitle)
        assertEquals(3, suggested.suggestedTags.size)
        assertFalse(suggested.messages.first().text.contains("\"summary\""))
        assertEquals("原来的标题", runBlocking { db.bookmarks().byId(id)!!.title })
        ai.applySuggestions(key); waitUntil { ai.states[key] == null }
        val updated = runBlocking { db.bookmarks().byId(id)!! }
        assertEquals(suggested.suggestedTitle, updated.title)
        assertEquals("Research,收藏,阅读方法,知识管理", updated.tags)
        assertEquals(original.notes, updated.notes); assertTrue(updated.pinned)
        assertEquals(original.createdAt, updated.createdAt); assertEquals(original.updatedAt, updated.updatedAt)
        Analysis.transport = { _, _, body ->
            assertFalse(JSONObject(body).getJSONArray("messages").getJSONObject(0).getString("content").contains("JSON 对象"))
            response("可以这样应用")
        }
        ai.run(key, "继续追问")
        waitUntil { ai.records[key]!!.messages.size == 3 || ai.errors[key] != null }
        assertNull(ai.errors[key]); assertEquals(3, ai.records[key]!!.messages.size)
        assertEquals(ai.records[key], AnalysisStore.read(app, key))
    }
    @Test fun changedBookmarkRejectsStaleTitleSuggestions() {
        val id = runBlocking { db.bookmarks().insert(Bookmark(url = "https://example.com", canonical = "https://example.com", title = "原标题")) }
        val key = "b-$id"; ai.clear(key); Snapshots.save(app, id, "原文")
        Analysis.transport = { _, _, _ -> response("""{"summary":"总结","title":"建议标题","tags":["主题"]}""") }
        ai.run(key); waitUntil { ai.records[key] != null && ai.states[key] == null }
        runBlocking { db.bookmarks().setTitle(id, "用户刚修改的标题") }
        ai.applySuggestions(key); waitUntil { ai.states[key] == null }
        assertTrue(ai.errors[key]!!.contains("内容已变化"))
        assertEquals("用户刚修改的标题", runBlocking { db.bookmarks().byId(id)!!.title })
        assertEquals("", runBlocking { db.bookmarks().byId(id)!!.tags })
    }
    @Test fun suggestionsHaveStrictBoundsAndOldRecordsRemainReadable() {
        val wrapped = "```json\n{\"summary\":\"总结\",\"title\":\"标题\",\"tags\":[\"研究\",\"研究\"]}\n```"
        assertEquals(listOf("研究"), Analysis.suggestions(wrapped).tags)
        listOf("总结而非JSON", "{}", """{"summary":"总结","title":"标题","tags":["a,b"]}""", """{"summary":"总结","title":"标题","tags":[]}""").forEach {
            assertTrue(runCatching { Analysis.suggestions(it) }.isFailure)
        }
        val record = AnalysisRecord("hash", "system", "模板", 100, listOf(AnalysisMessage("assistant", "总结")))
        val old = JSONObject(AnalysisStore.encode(record)).apply { remove("suggestedTitle"); remove("suggestedTags") }
        assertEquals(record, AnalysisStore.decode(old.toString()))
    }

    @Test fun resilientSuggestionParserDegradesInsteadOfDroppingPaidSummary() {
        val noisy = "好的，分析结果如下：\n{\"summary\":\"## 结论\\n值得保留\",\"title\":\"超长".plus("字".repeat(140)) +
            "\",\"tags\":[\"阅读\",\"a,b\",\"设计\",\"技术\",\"方法\",\"架构\",\"多余\"]}\n供参考。"
        val parsed = Analysis.parseSuggestionsOrFallback(noisy)
        assertEquals("## 结论\n值得保留", parsed.summary)
        assertEquals(120, parsed.title.length)
        assertEquals(listOf("阅读", "设计", "技术", "方法", "架构"), parsed.tags)

        val plainMarkdown = "## 一句话概括\n模型没有输出 JSON，但总结内容本身完整。"
        val fallback = Analysis.parseSuggestionsOrFallback(plainMarkdown)
        assertEquals(plainMarkdown, fallback.summary)
        assertEquals("", fallback.title)
        assertTrue(fallback.tags.isEmpty())
    }

    @Test fun bookmarkAnalysisReusesExistingTagLibraryAndSupportsMetadataFallbackAndGranularApply() {
        runBlocking {
            db.bookmarks().insert(Bookmark(url = "https://a.example", canonical = "https://a.example", title = "历史条目", tags = "架构,阅读"))
        }
        val id = runBlocking {
            db.bookmarks().insert(Bookmark(
                url = "https://x.com/demo/status/1",
                canonical = "https://x.com/demo/status/1",
                title = "一条抓不到正文的 X 帖子",
                notes = "讲极简工具为什么要把低频入口收进左侧栏",
                tags = "设计"
            ))
        }
        val key = "b-$id"; ai.clear(key); Snapshots.delete(app, id)
        var capturedSystem = ""
        var capturedUser = ""
        Analysis.transport = { _, _, body ->
            val msgs = JSONObject(body).getJSONArray("messages")
            capturedSystem = msgs.getJSONObject(0).getString("content")
            capturedUser = msgs.getJSONObject(1).getString("content")
            response("""{"summary":"## 轻量整理\n极简工具应克制首页元素。","title":"极简工具的左侧栏收纳原则","tags":["架构","极简"]}""")
        }
        ai.run(key); waitUntil { ai.records[key] != null && ai.states[key] == null }
        assertTrue("系统提示词应注入已有标签库：$capturedSystem", capturedSystem.contains("架构") && capturedSystem.contains("阅读"))
        assertTrue("无正文时应显式标注轻量模式：$capturedUser", capturedUser.contains("未抓取到网页正文"))
        // 单独点选一个建议标签，不改动原标题
        ai.applySuggestedTag(key, "架构"); waitUntil { ai.states[key] == null }
        assertEquals("一条抓不到正文的 X 帖子", runBlocking { db.bookmarks().byId(id)!!.title })
        assertEquals("设计,架构", runBlocking { db.bookmarks().byId(id)!!.tags })
        // 单独替换标题，不追加未勾选的 "极简"
        ai.applySuggestedTitle(key); waitUntil { ai.states[key] == null }
        assertEquals("极简工具的左侧栏收纳原则", runBlocking { db.bookmarks().byId(id)!!.title })
        assertEquals("设计,架构", runBlocking { db.bookmarks().byId(id)!!.tags })
    }

    @Test fun sseDeltaParserAndStreamingFollowupUpdateLiveBuffer() {
        assertEquals("你好", AiClient.parseStreamDelta("""{"choices":[{"delta":{"content":"你好"}}]}"""))
        assertNull(AiClient.parseStreamDelta("""{"choices":[{"delta":{"role":"assistant"}}]}"""))
        assertTrue(runCatching { AiClient.parseStreamDelta("""{"error":{"message":"rate limit"}}""") }.isFailure)

        val n = note("流式追问测试材料"); val key = "n-${n.id}"
        ai.run(key); waitUntil { ai.records[key] != null && ai.states[key] == null }
        val prevStream = Analysis.streamTransport
        val seen = mutableListOf<String>()
        try {
            Analysis.streamTransport = { _, _, body, onDelta ->
                assertTrue(JSONObject(body).optBoolean("stream"))
                onDelta("第一段"); seen += ai.streaming[key].orEmpty()
                onDelta("，第二段")
                "第一段，第二段"
            }
            ai.run(key, "用大白话讲透")
            waitUntil { ai.records[key]?.messages?.size == 3 && ai.states[key] == null }
            assertEquals("第一段，第二段", ai.records[key]!!.messages.last().text)
            assertNull(ai.streaming[key])
        } finally {
            Analysis.streamTransport = prevStream
        }
    }
}
