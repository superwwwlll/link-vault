package cn.linkvault

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 覆盖 data/ 层（偏好/会话状态唯一入口、AI 协议归一、翻译报错密钥脱敏）的契约与防回归测试。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DataLayerContractTest {

    @Test fun preferencesPreserveLegacyXmlNamesKeysAndProcessDraftIsolation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        listOf("appearance", "settings", "draft").forEach {
            app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        val prefs = VaultPreferences(app)
        prefs.theme = "dark"
        prefs.compactCollection = false
        prefs.sortOrder = 2
        prefs.fetchEnabled = true
        prefs.aiEnabled = true
        prefs.aiKey = "sk-secret"
        prefs.analysisAuto = true
        prefs.analysisProfile = "分布式系统"

        // 验证底层 XML 存储键名与历史版本 100% 兼容
        val appearanceRaw = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        assertEquals("dark", appearanceRaw.getString("theme", null))
        assertFalse(appearanceRaw.getBoolean("compactCollection", true))
        assertEquals(2, appearanceRaw.getInt("sort", -1))

        val settingsRaw = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        assertTrue(settingsRaw.getBoolean("fetch", false))
        assertTrue(settingsRaw.getBoolean("aiOn", false))
        assertEquals("sk-secret", settingsRaw.getString("aiKey", null))
        assertTrue(settingsRaw.getBoolean("analysisAuto", false))
        assertEquals("分布式系统", settingsRaw.getString("analysisProfile", null))

        // 同进程 token 不恢复草稿；跨进程 token 恢复草稿
        val sample = Draft(id = 7L, url = "https://example.com", title = "草稿标题", notes = "草稿备注", tags = "A,B")
        prefs.saveProcessDraft(sample, "proc-1")
        assertNull(prefs.restoreProcessDraft("proc-1"))
        assertEquals(sample, prefs.restoreProcessDraft("proc-2"))
        prefs.saveProcessDraft(null, "proc-2")
        assertNull(prefs.restoreProcessDraft("proc-3"))
    }

    @Test fun savedStateFailsClosedOnMissingNoteSecretFlag() {
        val handle = SavedStateHandle(mapOf("noteDraftText" to "未标明私密性的口令草稿"))
        val state = VaultSavedState(handle)
        val restored = state.restoreNoteDraft()
        assertNotNull(restored)
        assertTrue("缺少 noteDraftSecret 时必须按私密处理（fail-closed）", restored!!.secret)
        assertEquals("未标明私密性的口令草稿", restored.text)
    }

    @Test fun aiProviderAdaptHandlesMixedCaseHostnames() {
        val mixedCaseDeepSeek = AiConfig("HTTPS://API.DEEPSEEK.COM/chat/completions", "sk-1", "deepseek-flash")
        val body = AiProviders.adapt(mixedCaseDeepSeek, JSONObject())
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
    }

    @Test fun translateErrorRedactsApiKeyBeforeSurfacingToUi() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val realTransport = Translate.transport
        val store = ViewModelStore()
        try {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val secretKey = "sk-top-secret-translate-key-999"
            val id = 88001L
            Snapshots.save(app, id, "需要翻译的英文正文")
            Translate.transport = { _, _, _ -> error("Upstream rejected token $secretKey with 401") }

            val vm = VaultViewModel(app, SavedStateHandle())
            store.put("translate-redact", vm)
            val item = Bookmark(id = id, url = "https://example.com/translate-redact", canonical = "https://example.com/translate-redact")
            vm.show(item)
            runBlocking {
                withTimeout(10_000) { while (vm.currentSnapshot == null) delay(10) }
            }
            vm.aiEnabled(true)
            vm.aiEndpoint("https://api.openai.com/v1/chat/completions")
            vm.aiKey(secretKey)
            vm.translate(item)
            runBlocking {
                withTimeout(10_000) { while (vm.translating) delay(10) }
            }
            assertNotNull(vm.error)
            assertFalse("翻译错误提示绝不能泄露原始 API Key：${vm.error}", vm.error!!.contains(secretKey))
            assertTrue(vm.error!!.contains("[密钥]"))
            Snapshots.delete(app, id)
        } finally {
            store.clear()
            Translate.transport = realTransport
            Dispatchers.resetMain()
        }
    }

    @Test fun legacyTabOrCarriageReturnTagsRoundTripSafelyInBackup() {
        val legacyRow = Bookmark(
            url = "https://example.com/a",
            canonical = "https://example.com/a",
            title = "示例",
            tags = "AI\t阅读, 设计",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L
        )
        val encoded = Backup.encode(listOf(legacyRow), emptyList())
        val decoded = Backup.decode(encoded)
        assertEquals("AI 阅读,设计", decoded.single().tags)

        val v1JsonWithTabTag = """{"format":"${Backup.FORMAT}","version":1,"exportedAt":1700000000000,"bookmarks":[{"url":"https://example.com/b","title":"B","notes":"","tags":["Legacy\tTag"],"updatedAt":1700000000000}]}"""
        assertEquals("Legacy Tag", Backup.decode(v1JsonWithTabTag.toByteArray(Charsets.UTF_8)).single().tags)
    }
}
