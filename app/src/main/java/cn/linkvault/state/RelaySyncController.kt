package cn.linkvault

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 云中转同步（LinkVault Relay v1）状态控制器：
 * - 仅同步非删除普通书签，私密笔记与随手记绝不进入本控制器；
 * - 写入/编辑/抓取后静默异步入队并在 Dispatchers.IO 推送，断网失败静默留在队列，绝不阻塞主流程；
 * - App 回到前台时自动静默补发待推队列，设置页提供「测试连接」「立即同步」「同步现有全部书签」。
 */
internal class RelaySyncController(
    private val app: Application,
    private val db: VaultDb,
    private val prefs: VaultPreferences,
    private val scope: CoroutineScope,
    private val toast: (String) -> Unit
) {
    var enabled by mutableStateOf(prefs.relayEnabled); private set
    var baseUrl by mutableStateOf(prefs.relayBaseUrl); private set
    var token by mutableStateOf(prefs.relayToken); private set
    var lastSyncAt by mutableLongStateOf(prefs.relayLastSyncAt); private set
    var lastError by mutableStateOf(prefs.relayLastError); private set
    var pendingCount by mutableIntStateOf(RelaySync.pendingCount(app)); private set
    var syncing by mutableStateOf(false); private set
    var testing by mutableStateOf(false); private set
    var testResult by mutableStateOf(""); private set

    private val flushMutex = Mutex()

    fun currentConfig(): RelayConfig = RelayConfig(enabled = enabled, baseUrl = baseUrl, token = token)

    val ready: Boolean
        get() = currentConfig().ready

    fun updateEnabled(value: Boolean) {
        enabled = value
        prefs.relayEnabled = value
        if (!value) {
            lastError = ""
            prefs.relayLastError = ""
            return
        }
        val cfg = currentConfig()
        if (cfg.ready && RelaySync.pendingCount(app) > 0) {
            launchFlush(interactive = false)
        }
    }

    fun updateBaseUrl(value: String) {
        val cleaned = value.trim().take(VaultLimits.MAX_URL_CHARS)
        baseUrl = cleaned
        prefs.relayBaseUrl = cleaned
        testResult = ""
    }

    fun updateToken(value: String) {
        val cleaned = value.trim().take(512)
        token = cleaned
        prefs.relayToken = cleaned
        testResult = ""
    }

    fun clearToken() {
        token = ""
        prefs.clearRelayToken()
        testResult = ""
        toast("已清除同步密钥")
    }

    fun testConnection() {
        if (testing || syncing) return
        val cfg = currentConfig()
        if (!cfg.validBaseUrl) {
            testResult = "中转地址必须使用合法的 https:// 地址"
            return
        }
        if (cfg.trimmedToken.isEmpty()) {
            testResult = "请先填写同步密钥"
            return
        }
        testing = true
        testResult = "正在测试…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { RelaySync.testConnection(cfg) }
                testResult = "连接正常（云端队列 ${result.count} 条）"
                lastError = ""
                prefs.relayLastError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                testResult = Secrets.redact(e.message, cfg.trimmedToken, "连接失败")
            } finally {
                testing = false
            }
        }
    }

    /** 书签新增/编辑/抓取标题或正文快照后调用：若开启同步，后台静默入队并推送。 */
    fun onBookmarksChanged(canonicals: Collection<String>) {
        if (!enabled || canonicals.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val count = RelaySync.enqueue(app, canonicals)
            withContext(Dispatchers.Main) { pendingCount = count }
            val cfg = currentConfig()
            if (cfg.enabled && cfg.ready) {
                runFlushLocked(interactive = false)
            }
        }
    }

    fun onBookmarkChanged(canonical: String) {
        if (canonical.isNotBlank()) onBookmarksChanged(listOf(canonical))
    }

    /** 应用回到前台时刷新后台队列数（兼容 QuickShare 静默入队）并在存在待补发条目时静默补发。 */
    fun syncOnForeground() {
        scope.launch(Dispatchers.IO) {
            val count = RelaySync.pendingCount(app)
            val storedLastSync = prefs.relayLastSyncAt
            val storedError = prefs.relayLastError
            withContext(Dispatchers.Main) {
                pendingCount = count
                if (storedLastSync > lastSyncAt) lastSyncAt = storedLastSync
                if (storedError != lastError && !syncing) lastError = storedError
            }
            val cfg = currentConfig()
            if (cfg.enabled && cfg.ready && count > 0) {
                runFlushLocked(interactive = false)
            }
        }
    }

    /** 设置页「立即同步」：刷新队列并手动补发所有待推书签。 */
    fun syncNow() {
        if (syncing || testing) return
        val cfg = currentConfig()
        if (!cfg.validBaseUrl) {
            lastError = "中转地址必须使用合法的 https:// 地址"
            prefs.relayLastError = lastError
            return
        }
        if (cfg.trimmedToken.isEmpty()) {
            lastError = "请先填写同步密钥"
            prefs.relayLastError = lastError
            return
        }
        launchFlush(interactive = true)
    }

    /** 设置页「同步现有全部书签」：将当前库中全部非删除普通书签一次性入队并分批推送。 */
    fun syncAllExisting() {
        if (syncing || testing) return
        val cfg = currentConfig()
        if (!cfg.validBaseUrl) {
            lastError = "中转地址必须使用合法的 https:// 地址"
            prefs.relayLastError = lastError
            return
        }
        if (cfg.trimmedToken.isEmpty()) {
            lastError = "请先填写同步密钥"
            prefs.relayLastError = lastError
            return
        }
        scope.launch {
            val allKeys = withContext(Dispatchers.IO) {
                db.bookmarks().all()
                    .filter(RelaySync::isSyncable)
                    .map { it.canonical }
            }
            if (allKeys.isEmpty()) {
                toast("当前没有可同步的书签")
                return@launch
            }
            val queued = withContext(Dispatchers.IO) { RelaySync.enqueue(app, allKeys) }
            pendingCount = queued
            runFlushLocked(interactive = true)
        }
    }

    private fun launchFlush(interactive: Boolean) {
        scope.launch {
            runFlushLocked(interactive = interactive)
        }
    }

    private suspend fun runFlushLocked(interactive: Boolean) {
        flushMutex.withLock {
            val cfg = currentConfig()
            if (!cfg.ready) {
                if (interactive) {
                    val reason = if (!cfg.validBaseUrl) "中转地址必须使用合法的 https:// 地址" else "请先填写同步密钥"
                    withContext(Dispatchers.Main) {
                        lastError = reason
                        prefs.relayLastError = reason
                    }
                }
                return
            }
            withContext(Dispatchers.Main) { syncing = true }
            try {
                val report = withContext(Dispatchers.IO) {
                    RelaySync.flushQueue(app, db, cfg)
                }
                val now = System.currentTimeMillis()
                withContext(Dispatchers.Main) {
                    pendingCount = report.remainingCount
                    if (report.error == null) {
                        lastError = ""
                        prefs.relayLastError = ""
                        if (report.pushedCount > 0 || interactive) {
                            lastSyncAt = now
                            prefs.relayLastSyncAt = now
                        }
                        if (interactive) {
                            toast(
                                if (report.pushedCount > 0) "已同步 ${report.pushedCount} 条书签"
                                else "没有待补发的书签，已是最新"
                            )
                        }
                    } else {
                        lastError = report.error
                        prefs.relayLastError = report.error
                        if (report.pushedCount > 0) {
                            lastSyncAt = now
                            prefs.relayLastSyncAt = now
                        }
                        if (interactive) {
                            toast("同步未完成：剩余 ${report.remainingCount} 条待补发")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                withContext(Dispatchers.Main) { syncing = false }
            }
        }
    }

    companion object {
        /**
         * 供 [QuickShareHandler] 在透明分享进程中静默入队并后台推送（绝不阻塞 0.2s 返回，也不抛异常）。
         */
        suspend fun enqueueAndFlushFromQuickShare(app: Application, db: VaultDb, canonical: String) {
            if (canonical.isBlank()) return
            val prefs = VaultPreferences(app)
            if (!prefs.relayEnabled) return
            RelaySync.enqueue(app, listOf(canonical))
            val cfg = RelayConfig(enabled = true, baseUrl = prefs.relayBaseUrl, token = prefs.relayToken)
            if (!cfg.ready) return
            val report = runCatching { RelaySync.flushQueue(app, db, cfg) }.getOrNull() ?: return
            if (report.error == null) {
                prefs.relayLastError = ""
                if (report.pushedCount > 0) prefs.relayLastSyncAt = System.currentTimeMillis()
            } else {
                prefs.relayLastError = report.error
            }
        }
    }
}
