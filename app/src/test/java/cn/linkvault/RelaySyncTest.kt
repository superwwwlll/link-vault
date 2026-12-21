package cn.linkvault

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelaySyncTest {
    private lateinit var app: Application
    private lateinit var db: VaultDb
    private val realGet = RelaySync.getTransport
    private val realPost = RelaySync.postTransport

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = VaultDb.get(app)
        RelaySync.clearQueue(app)
        app.getSharedPreferences(VaultPreferences.PREFS_SETTINGS, Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking {
            db.bookmarks().allIncludingDeleted().forEach {
                Snapshots.delete(app, it.id)
                db.bookmarks().delete(it.id)
            }
            db.notes().clear()
        }
    }

    @After
    fun tearDown() {
        RelaySync.getTransport = realGet
        RelaySync.postTransport = realPost
        RelaySync.clearQueue(app)
    }

    @Test
    fun payloadContractMatchesLinkVaultRelayV1() {
        val bookmark = Bookmark(
            id = 12L,
            url = "https://example.org/post?id=12&utm_source=share",
            canonical = "https://example.org/post?id=12",
            title = "链藏协议测试文章",
            notes = "这是随手记下的备注",
            tags = "AI, 知识管理, AI",
            createdAt = 1_766_275_200_000L,
            updatedAt = 1_766_275_260_000L,
            summary = "一句话摘要",
            siteName = "Example Blog"
        )
        val payload = RelaySync.buildPushPayload(listOf(bookmark to "## 标题\n\n离线正文内容"))
        val root = JSONObject(payload)
        val items = root.getJSONArray("items")
        assertEquals(1, items.length())

        val obj = items.getJSONObject(0)
        assertEquals("https://example.org/post?id=12&utm_source=share", obj.getString("url"))
        assertEquals("https://example.org/post?id=12", obj.getString("canonical"))
        assertEquals("链藏协议测试文章", obj.getString("title"))
        assertEquals("这是随手记下的备注", obj.getString("notes"))
        assertEquals("一句话摘要", obj.getString("summary"))
        assertEquals("Example Blog", obj.getString("siteName"))
        assertEquals("## 标题\n\n离线正文内容", obj.getString("snapshot"))
        assertEquals(1_766_275_200_000L, obj.getLong("createdAt"))
        assertEquals(1_766_275_260_000L, obj.getLong("updatedAt"))
        assertEquals("link-vault-android", obj.getString("source"))

        val tags = obj.getJSONArray("tags")
        assertEquals(2, tags.length())
        assertEquals("AI", tags.getString(0))
        assertEquals("知识管理", tags.getString(1))
    }

    @Test
    fun snapshotTruncatesSafelyAt512KbUtf8BoundaryWithoutBreakingMultibyteChars() {
        // 混合 3 字节中文与 4 字节 emoji，构造超出 512KB 的快照
        val chunk = "链藏离线正文测试🚀" // 8 * 3 + 4 = 28 bytes
        val repeats = (VaultLimits.MAX_RELAY_SNAPSHOT_BYTES / 28) + 200
        val oversized = chunk.repeat(repeats)
        assertTrue(oversized.toByteArray(Charsets.UTF_8).size > VaultLimits.MAX_RELAY_SNAPSHOT_BYTES)

        val truncated = RelaySync.truncateUtf8(oversized, VaultLimits.MAX_RELAY_SNAPSHOT_BYTES)
        val bytes = truncated.toByteArray(Charsets.UTF_8)
        assertTrue("截断后字节数不得超过 512KB: ${bytes.size}", bytes.size <= VaultLimits.MAX_RELAY_SNAPSHOT_BYTES)
        assertTrue("应保留接近上限的内容", bytes.size >= VaultLimits.MAX_RELAY_SNAPSHOT_BYTES - 4)
        assertFalse("不得出现非法代理对或替换符", truncated.contains('\uFFFD'))
        assertEquals("重新按 UTF-8 往返解码必须一致", truncated, String(bytes, Charsets.UTF_8))
    }

    @Test
    fun rejectsNonHttpsBaseUrlAndRedactsTokenInErrors() {
        val secret = "super-secret-relay-token-abcdef123456"
        val httpConfig = RelayConfig(enabled = true, baseUrl = "http://139.196.148.224/link-vault", token = secret)
        assertFalse(httpConfig.validBaseUrl)
        assertFalse(httpConfig.ready)

        var networkCalled = false
        RelaySync.getTransport = { _, _ -> networkCalled = true; """{"ok":true,"count":0,"latestCursor":0}""" }
        RelaySync.postTransport = { _, _, _ -> networkCalled = true; """{"ok":true,"accepted":1,"latestCursor":1}""" }

        assertThrows(IllegalArgumentException::class.java) { RelaySync.testConnection(httpConfig) }
        val sample = Bookmark(url = "https://example.org/a", canonical = "https://example.org/a")
        assertThrows(IllegalArgumentException::class.java) { RelaySync.pushBatch(httpConfig, listOf(sample to null)) }
        assertThrows(IllegalArgumentException::class.java) { Net.getAuthenticated("http://139.196.148.224/link-vault/auth-check", secret) }
        assertThrows(IllegalArgumentException::class.java) { Net.postAuthenticated("http://139.196.148.224/link-vault/push", secret, "{}") }
        assertFalse("拒绝明文 http 时不得发起任何网络请求", networkCalled)

        // 错误信息中的密钥必须脱敏
        val httpsConfig = RelayConfig(enabled = true, baseUrl = "https://139.196.148.224/link-vault", token = secret)
        RelaySync.getTransport = { _, _ -> error("HTTP 401 rejected bearer $secret") }
        val ex = assertThrows(IllegalStateException::class.java) { RelaySync.testConnection(httpsConfig) }
        assertFalse("错误提示严禁泄露明文密钥", ex.message.orEmpty().contains(secret))
        assertTrue(ex.message.orEmpty().contains("[密钥]"))
    }

    @Test
    fun syncFilterExcludesDeletedAndInvalidBookmarksAndTokenNeverEntersBackups() = runBlocking {
        val secret = "relay-token-never-in-backup-9988776655"
        val prefs = VaultPreferences(app)
        prefs.relayEnabled = true
        prefs.relayToken = secret

        val active = Bookmark(url = "https://example.org/active", canonical = "https://example.org/active", title = "正常书签")
        val deleted = Bookmark(url = "https://example.org/deleted", canonical = "https://example.org/deleted", title = "已删书签", deletedAt = 1_766_275_200_000L)
        val badScheme = Bookmark(url = "file:///etc/passwd", canonical = "file:///etc/passwd", title = "非法协议")
        val withCreds = Bookmark(url = "https://u:p@example.org/secret", canonical = "https://example.org/secret", title = "含凭据")

        assertTrue(RelaySync.isSyncable(active))
        assertFalse(RelaySync.isSyncable(deleted))
        assertFalse(RelaySync.isSyncable(badScheme))
        assertFalse(RelaySync.isSyncable(withCreds))

        // 验证 JSON 备份与完整 ZIP 归档备份绝不包含同步密钥
        val activeId = db.bookmarks().insert(active)
        val savedActive = active.copy(id = activeId)
        Snapshots.save(app, activeId, "测试正文快照")
        val plainNote = Note(text = "一条随手记", secret = false)
        val secretNote = Note(text = "", cipher = "dummy-cipher", secret = true)

        val jsonBackup = String(Backup.encode(listOf(savedActive), listOf(plainNote)), Charsets.UTF_8)
        assertFalse("JSON 备份不得包含同步密钥", jsonBackup.contains(secret))

        val zipBytes = ArchiveBackup.encode(app, listOf(savedActive), listOf(plainNote))
        val zipAsLatin1 = String(zipBytes, Charsets.ISO_8859_1)
        assertFalse("ZIP 归档备份不得包含同步密钥", zipAsLatin1.contains(secret))
        assertFalse("ZIP 归档不得包含私密笔记密文", zipAsLatin1.contains(secretNote.cipher))
    }

    @Test
    fun offlineQueueBatchesAt50RetainsFailedRemainderAndDropsDeleted() = runBlocking {
        val dao = db.bookmarks()
        val canonicals = mutableListOf<String>()
        for (i in 1..65) {
            val url = "https://example.org/item-$i"
            val id = dao.insert(Bookmark(url = url, canonical = url, title = "文章 $i"))
            if (i == 1) Snapshots.save(app, id, "第一篇离线正文")
            canonicals += url
        }
        // 额外塞入一条已删除书签与一条不存在的 canonical，应被静默丢弃而不上传
        val deletedUrl = "https://example.org/trashed"
        dao.insert(Bookmark(url = deletedUrl, canonical = deletedUrl, title = "回收站条目", deletedAt = 1_766_275_200_000L))
        canonicals += deletedUrl
        canonicals += "https://example.org/missing-gone"

        RelaySync.enqueue(app, canonicals)
        assertEquals(67, RelaySync.pendingCount(app))

        val config = RelayConfig(enabled = true, baseUrl = "https://139.196.148.224/link-vault", token = "valid-token-hex")
        val receivedBatchSizes = mutableListOf<Int>()
        val uploadedCanonicals = mutableListOf<String>()
        var failSecondBatch = true

        RelaySync.postTransport = { endpoint, token, body ->
            assertEquals("https://139.196.148.224/link-vault/push", endpoint)
            assertEquals("valid-token-hex", token)
            val arr = JSONObject(body).getJSONArray("items")
            if (failSecondBatch && receivedBatchSizes.size == 1) {
                throw IllegalStateException("模拟断网超时")
            }
            receivedBatchSizes += arr.length()
            for (idx in 0 until arr.length()) {
                val obj = arr.getJSONObject(idx)
                uploadedCanonicals += obj.getString("canonical")
                if (obj.getString("canonical") == "https://example.org/item-1") {
                    assertEquals("第一篇离线正文", obj.getString("snapshot"))
                }
            }
            """{"ok":true,"accepted":${arr.length()},"latestCursor":${uploadedCanonicals.size}}"""
        }

        // 第一次补发：第 1 批 50 条成功出队，第 2 批 15 条因断网保留在队列中；2 条无效/已删除被清掉
        val first = RelaySync.flushQueue(app, db, config)
        assertEquals(50, first.pushedCount)
        assertEquals(2, first.droppedCount)
        assertEquals(15, first.remainingCount)
        assertNotNull(first.error)
        assertEquals(15, RelaySync.pendingCount(app))

        // 网络恢复后再次补发：剩余 15 条全部成功清空
        failSecondBatch = false
        val second = RelaySync.flushQueue(app, db, config)
        assertEquals(15, second.pushedCount)
        assertEquals(0, second.remainingCount)
        assertNull(second.error)
        assertEquals(0, RelaySync.pendingCount(app))
        assertEquals(listOf(50, 15), receivedBatchSizes)
        assertEquals(65, uploadedCanonicals.size)
        assertFalse("已删除书签绝不能上传", deletedUrl in uploadedCanonicals)
    }

    @Test
    fun quickShareSilentlyPushesBookmarksButNeverUploadsNotes() = runBlocking {
        val prefs = VaultPreferences(app)
        prefs.relayEnabled = true
        prefs.relayBaseUrl = "https://139.196.148.224/link-vault"
        prefs.relayToken = "quick-share-test-token"

        val uploaded = mutableListOf<String>()
        RelaySync.postTransport = { _, _, body ->
            val arr = JSONObject(body).getJSONArray("items")
            for (i in 0 until arr.length()) {
                uploaded += arr.getJSONObject(i).getString("canonical")
            }
            """{"ok":true,"accepted":${arr.length()},"latestCursor":1}"""
        }

        // 1. 纯文字随手记：绝不入队、绝不上传
        val noteIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "这是一条纯文字随手记，不能上传到中转")
        }
        val noteOutcome = QuickShareHandler.handle(app, noteIntent, fetchMetadata = false)
        assertTrue(noteOutcome is QuickShareOutcome.SavedNote)
        delay(150)
        assertTrue("随手记绝不能上传", uploaded.isEmpty())
        assertEquals(0, RelaySync.pendingCount(app))

        // 2. 普通网页链接：后台静默入队并推送
        val linkIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "分享测试标题")
            putExtra(Intent.EXTRA_TEXT, "好文推荐 https://example.org/quick-share-article")
        }
        val linkOutcome = QuickShareHandler.handle(app, linkIntent, fetchMetadata = false)
        assertTrue(linkOutcome is QuickShareOutcome.SavedLink)
        withTimeout(5_000) {
            while (uploaded.isEmpty()) delay(20)
        }
        assertEquals(listOf("https://example.org/quick-share-article"), uploaded)
        assertEquals(0, RelaySync.pendingCount(app))
    }
}
