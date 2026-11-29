package cn.linkvault

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProductivityUpgradesTest {

    @Test
    fun quickCaptureParserExtractsUrlInlineTagsAndNotes() {
        val parsed = QuickCaptureParser.parse(
            "https://sspai.com/post/99881 很实用 #阅读 #方法 #阅读",
            extraTags = listOf("工具", "方法")
        )
        assertTrue(parsed is QuickCaptureResult.Link)
        val link = parsed as QuickCaptureResult.Link
        assertEquals("https://sspai.com/post/99881", link.url)
        assertEquals("很实用", link.note)
        assertEquals(listOf("工具", "方法", "阅读"), link.tags)

        val note = QuickCaptureParser.parse("今天想到的一个产品灵感 #随手记")
        assertTrue(note is QuickCaptureResult.PlainNote)
        assertEquals("今天想到的一个产品灵感 #随手记", (note as QuickCaptureResult.PlainNote).text)

        assertNull(QuickCaptureParser.parse("   \n  "))
    }

    @Test
    fun fullTextIndexCrossArchiveAndSiteSourceSearchWork() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val store = ViewModelStore()
        try {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val dao = VaultDb.get(app).bookmarks()
            FullTextIndex.clear()

            val activeUrl = "https://sspai.com/post/fulltext-1"
            val archivedUrl = "https://example.com/archived-only-9"
            val activeId = runBlocking {
                dao.byKey(activeUrl)?.id ?: dao.insert(
                    Bookmark(url = activeUrl, canonical = activeUrl, title = "效率工作流指南")
                )
            }
            val archivedId = runBlocking {
                dao.byKey(archivedUrl)?.id ?: dao.insert(
                    Bookmark(
                        url = archivedUrl,
                        canonical = archivedUrl,
                        title = "已归档的深度学习笔记",
                        archived = true
                    )
                )
            }

            Snapshots.save(app, activeId, "文章正文提到量子退火与本地索引优化技巧")
            Snapshots.saveTranslation(app, activeId, "译文包含可复现基准测试指标")
            AnalysisStore.save(
                app,
                "b-$activeId",
                AnalysisRecord(
                    hash = "h1",
                    system = "sys",
                    template = "quick",
                    sourceChars = 100,
                    messages = listOf(AnalysisMessage("assistant", "核心结论是采用渐进式同步架构")),
                    suggestedTitle = "AI 推荐标题"
                )
            )

            val allIds = listOf(activeId, archivedId)
            assertEquals(setOf(activeId), FullTextIndex.search(app, allIds, "量子退火"))
            assertEquals(setOf(activeId), FullTextIndex.search(app, allIds, "可复现基准测试"))
            assertEquals(setOf(activeId), FullTextIndex.search(app, allIds, "渐进式同步架构"))

            // 缓存失效后更新正文能立刻搜到新关键词
            Snapshots.save(app, activeId, "替换后的新正文仅含向量检索")
            assertEquals(emptySet<Long>(), FullTextIndex.search(app, allIds, "量子退火"))
            assertEquals(setOf(activeId), FullTextIndex.search(app, allIds, "向量检索"))

            // 站点显示名（如「少数派」）也能被列表搜索命中
            val activeBookmark = runBlocking { dao.byId(activeId)!! }
            assertTrue(matches(activeBookmark, "少数派", ""))

            // 全部收藏视图：空搜索隐藏已归档，有搜索词时跨归档透出且命中全文
            val vm = VaultViewModel(app, SavedStateHandle())
            store.put("search", vm)
            runBlocking {
                withTimeout(5000) {
                    while (vm.items.none { it.id == activeId } || vm.items.none { it.id == archivedId }) delay(10)
                }
            }
            vm.scope(0)
            vm.search("")
            assertFalse("空搜索下全部收藏不应混入已归档", vm.visible().any { it.id == archivedId })

            vm.search("深度学习")
            assertTrue("搜索时全部收藏应跨归档命中已归档条目", vm.visible().any { it.id == archivedId })

            vm.search("渐进式同步架构")
            runBlocking {
                withTimeout(5000) {
                    while (!vm.fullTextMatches.contains(activeId)) delay(10)
                }
            }
            assertTrue("命中 AI 总结正文时应出现在搜索结果中", vm.visible().any { it.id == activeId })
        } finally {
            FullTextIndex.clear()
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun archiveBackupRoundTripRemapsIdsAndRejectsZipSlip() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val store = ViewModelStore()
        try {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val dao = VaultDb.get(app).bookmarks()
            val url = "https://example.com/archive-zip-item"
            val oldId = runBlocking {
                dao.byKey(url)?.id ?: dao.insert(
                    Bookmark(url = url, canonical = url, title = "完整归档条目", tags = "阅读")
                )
            }
            val item = runBlocking { dao.byId(oldId)!! }
            Snapshots.save(app, oldId, "离线保存的完整文章正文")
            Snapshots.saveTranslation(app, oldId, "离线保存的中文译文")
            AnalysisStore.save(
                app,
                "b-$oldId",
                AnalysisRecord(
                    hash = "hash-zip",
                    system = "sys",
                    template = "quick",
                    sourceChars = 20,
                    messages = listOf(AnalysisMessage("assistant", "这是归档前的 AI 总结"))
                )
            )

            // 导出 ZIP 并验证解包内容
            val zipBytes = ArchiveBackup.encode(app, listOf(item), emptyList())
            assertTrue(ArchiveBackup.isZipArchive(zipBytes))
            val decoded = ArchiveBackup.decode(zipBytes)
            assertEquals(1, decoded.snapshots.size)
            assertEquals(1, decoded.translations.size)
            assertEquals(1, decoded.bookmarkAnalyses.size)

            // 模拟换机：删除旧记录及本地快照/AI，重新导入后自动按 canonical 映射到新 ID
            Snapshots.delete(app, oldId)
            AnalysisStore.delete(app, "b-$oldId")
            runBlocking { dao.delete(oldId) }

            val vm = VaultViewModel(app, SavedStateHandle())
            store.put("archive", vm)
            val uri = Uri.parse("content://cn.linkvault.test/full-archive.zip")
            Shadows.shadowOf(app.contentResolver).registerInputStream(uri, zipBytes.inputStream())
            vm.prepareImport(uri)
            runBlocking { withTimeout(10000) { while (vm.busy) delay(10) } }
            assertNotNull(vm.preview)
            assertEquals(1, vm.preview!!.added)
            assertEquals(1, vm.preview!!.snapshotCount)
            assertEquals(1, vm.preview!!.analysisCount)

            vm.confirmImport()
            runBlocking { withTimeout(10000) { while (vm.busy) delay(10) } }

            val restored = runBlocking { dao.byKey(url) }
            assertNotNull("导入后应恢复书签", restored)
            val newId = restored!!.id
            assertEquals("离线保存的完整文章正文", Snapshots.get(app, newId))
            assertEquals("离线保存的中文译文", Snapshots.getTranslation(app, newId))
            val restoredAi = AnalysisStore.read(app, "b-$newId")
            assertNotNull(restoredAi)
            assertEquals("这是归档前的 AI 总结", restoredAi!!.messages.first().text)

            // 安全校验：非法 zip-slip 路径必须被拒绝
            val evilOut = ByteArrayOutputStream()
            ZipOutputStream(evilOut).use { z ->
                z.putNextEntry(ZipEntry("../evil.txt"))
                z.write("boom".toByteArray())
                z.closeEntry()
            }
            assertThrows(IllegalArgumentException::class.java) {
                ArchiveBackup.decode(evilOut.toByteArray())
            }
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun quickShareHandlerSavesLinkNoteDeduplicatesAndForwardsMultiLink() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val singleIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "链藏极速分享测试")
            putExtra(Intent.EXTRA_TEXT, "https://example.com/quick-share-demo 值得一看")
        }
        val first = QuickShareHandler.handle(app, singleIntent, fetchMetadata = false)
        assertTrue(first is QuickShareOutcome.SavedLink)
        val firstSaved = first as QuickShareOutcome.SavedLink
        assertFalse(firstSaved.existed)

        val duplicate = QuickShareHandler.handle(app, singleIntent, fetchMetadata = false)
        assertTrue(duplicate is QuickShareOutcome.SavedLink)
        val dupSaved = duplicate as QuickShareOutcome.SavedLink
        assertTrue(dupSaved.existed)
        assertEquals(firstSaved.bookmarkId, dupSaved.bookmarkId)

        val noteIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "一段纯文字摘录，直接存为随手笔记")
        }
        val noteOutcome = QuickShareHandler.handle(app, noteIntent, fetchMetadata = false)
        assertTrue(noteOutcome is QuickShareOutcome.SavedNote)

        val multiIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "https://example.com/a\nhttps://example.com/b")
        }
        val multiOutcome = QuickShareHandler.handle(app, multiIntent, fetchMetadata = false)
        assertTrue(multiOutcome is QuickShareOutcome.NeedsFullApp)
    }
}
