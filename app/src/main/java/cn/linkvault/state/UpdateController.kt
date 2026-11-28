package cn.linkvault

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用内自更新状态机（检查节流、进度测速、SHA-256 下载校验与安装器多意图拉起）。
 *
 * 将自更新的全部状态与生命周期从 [VaultViewModel] 解耦为独立深模块，并使用原生标量 State 消除装箱开销。
 */
internal class UpdateController(
    private val app: Application,
    private val prefs: VaultPreferences,
    private val scope: CoroutineScope,
    private val installedVersionCode: Long,
    private val versionLabel: String,
    private val onMessage: (String) -> Unit
) {
    var checking by mutableStateOf(false); private set
    var downloading by mutableStateOf(false); private set
    var progress by mutableFloatStateOf(0f); private set
    var bytes by mutableLongStateOf(0L); private set
    var total by mutableLongStateOf(0L); private set
    var speed by mutableLongStateOf(0L); private set
    var available by mutableStateOf<Updater.Info?>(null); private set
    var downloaded by mutableStateOf<File?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var needInstallPermission by mutableStateOf(false); private set
    var autoCheck by mutableStateOf(prefs.autoCheckUpdates); private set
    var bannerDismissed by mutableStateOf(false); private set

    private val updateFile: File get() = File(app.cacheDir, "updates/lian-cang.apk")

    fun dismissBanner() { bannerDismissed = true }

    fun autoCheck(value: Boolean) {
        autoCheck = value
        prefs.autoCheckUpdates = value
    }

    fun clearError() { error = null }

    fun downloadedFile(): File? = downloaded?.takeIf { it.isFile && it.length() > 0L }

    fun check(manual: Boolean) {
        if (checking) return
        if (!manual) {
            if (!autoCheck) return
            if (System.currentTimeMillis() - prefs.lastUpdateCheckAt < CHECK_THROTTLE_MS) return
        }
        prefs.lastUpdateCheckAt = System.currentTimeMillis()
        checking = true
        if (manual) error = null
        scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { Updater.fetchManifest() }
                if (Updater.isNewer(info, installedVersionCode)) {
                    available = info
                    if (manual) onMessage("发现新版本 ${info.versionName}")
                } else {
                    available = null
                    if (manual) onMessage("已经是最新版本（$versionLabel）")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) error = "检查更新失败：${e.localizedMessage ?: "网络不可用"}"
            } finally {
                checking = false
            }
        }
    }

    fun download() {
        val info = available ?: return
        if (downloading) return
        downloading = true
        progress = 0f
        bytes = 0L
        total = if (info.size > 0L) info.size else 0L
        speed = 0L
        error = null
        needInstallPermission = false
        val started = System.currentTimeMillis()
        scope.launch {
            try {
                Log.i(TAG, "开始下载 ${info.versionName}")
                val file = withContext(Dispatchers.IO) {
                    Updater.download(updateFile, info.sha256) { done, declared ->
                        val elapsed = System.currentTimeMillis() - started
                        bytes = done
                        if (declared > 0L) {
                            total = declared
                            progress = (done.toFloat() / declared).coerceIn(0f, 1f)
                        }
                        if (elapsed >= 1000L) speed = done * 1000L / elapsed
                    }
                }
                check(file.isFile && file.length() > 0L) { "下载下来的文件是空的" }
                downloaded = file
                Log.i(TAG, "下载完成 ${file.length()} 字节")
                launchInstaller(file, info.versionName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "下载失败：${Updater.describe(e)}"
            } finally {
                downloading = false
            }
        }
    }

    fun installDownloaded() {
        val file = downloadedFile() ?: return
        launchInstaller(file, available?.versionName ?: "")
    }

    fun canInstallNow(): Boolean = runCatching { Updater.canInstall(app) }.getOrDefault(false)

    fun openDownloadInBrowser() {
        runCatching { app.startActivity(Updater.downloadPageIntent()) }
            .onFailure { error = "无法打开浏览器：${Updater.describe(it)}" }
    }

    fun openInstallPermission() {
        runCatching { app.startActivity(Updater.installPermissionIntent(app)) }
            .onFailure { error = "无法打开系统设置，请手动进入「安装未知应用」" }
    }

    private fun launchInstaller(file: File, versionName: String) {
        if (!Updater.canInstall(app)) {
            needInstallPermission = true
            onMessage("已下载 $versionName，还需要允许「安装未知应用」")
            Log.i(TAG, "缺少安装未知应用权限")
            return
        }
        val intents = runCatching { Updater.installIntents(app, file) }.getOrNull()
        if (intents == null) {
            error = "无法准备安装（文件访问被拒绝），可以改用下面的「用浏览器下载」。"
            return
        }
        var last: Throwable? = null
        for (intent in intents) {
            try {
                app.startActivity(intent)
                Log.i(TAG, "已发出安装意图 ${intent.action}")
                onMessage("已下载 $versionName，已请求系统安装")
                return
            } catch (e: Exception) {
                last = e
                Log.i(TAG, "安装意图失败 ${intent.action}", e)
            }
        }
        needInstallPermission = true
        error = "系统没有响应安装请求（${last?.javaClass?.simpleName ?: "无可用安装器"}）。" +
            "部分国产系统会额外限制应用自行安装软件 —— 可以点下面的「用浏览器下载」。"
    }

    companion object {
        private const val TAG = "LinkVault.Update"
        private const val CHECK_THROTTLE_MS = 12 * 3600_000L
    }
}
