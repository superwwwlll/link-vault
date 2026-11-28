package cn.linkvault

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/**
 * 应用内自更新清单解析、SHA-256 边下边验与系统安装器意图构造。
 *
 * 底层 HTTP 连接统一委托 [Net.streamGet]，限长流读取委托 [Streams.readAtMost]，摘要编码委托 [Hashes]。
 */
object Updater {
    const val BASE = "https://github.com/superwwwlll/link-vault/releases/latest/download"
    const val MANIFEST_URL = "$BASE/latest.json"
    const val APK_URL = "$BASE/lian-cang-debug.apk"
    const val PACKAGE = "cn.linkvault"
    private const val TAG = "LinkVault.Update"
    private const val ACCEPT_HEADER = "application/octet-stream, application/json"
    private const val USER_AGENT = "LinkVault-Android"

    const val CONNECT_TIMEOUT_MS = 20_000
    const val READ_TIMEOUT_MS = 45_000
    const val MAX_APK = 60L * 1024 * 1024
    const val MAX_MANIFEST = 64 * 1024
    const val AUTHORITY_SUFFIX = ".updates"

    data class Info(
        val versionName: String,
        val versionCode: Long,
        val size: Long,
        val sha256: String,
        val releasedAt: String
    )

    fun parseManifest(text: String): Info {
        val root = JSONObject(text)
        require(root.optString("package") == PACKAGE) { "版本清单不属于本应用" }
        val code = root.optLong("versionCode", 0L)
        require(code > 0L) { "版本清单缺少有效的 versionCode" }
        val name = root.optString("versionName").trim()
        require(name.isNotEmpty()) { "版本清单缺少 versionName" }
        val sha = root.optString("sha256").trim().lowercase()
        require(Hashes.isSha256Hex(sha)) { "版本清单的 sha256 不合法" }
        val size = root.optLong("size", 0L)
        require(size in 0..MAX_APK) { "版本清单的体积不合法" }
        return Info(name.take(40), code, size, sha, root.optString("releasedAt").trim().take(40))
    }

    fun isNewer(remote: Info, installedVersionCode: Long): Boolean = remote.versionCode > installedVersionCode

    fun fetchManifest(): Info = fetchManifest(MANIFEST_URL)

    fun fetchManifest(url: String): Info {
        val bytes = Net.streamGet(url, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, ACCEPT_HEADER, USER_AGENT) { _, input ->
            Streams.readAtMost(input, MAX_MANIFEST)
        }
        return parseManifest(String(bytes, Charsets.UTF_8))
    }

    fun download(target: File, expectedSha256: String, onProgress: (Long, Long) -> Unit): File =
        download(APK_URL, target, expectedSha256, onProgress)

    fun download(url: String, target: File, expectedSha256: String, onProgress: (Long, Long) -> Unit): File {
        target.parentFile?.mkdirs()
        try {
            Net.streamGet(url, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, ACCEPT_HEADER, USER_AGENT) { declared, input ->
                require(declared <= MAX_APK) { "安装包体积异常" }
                val digest = MessageDigest.getInstance("SHA-256")
                var read = 0L
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        read += count
                        require(read <= MAX_APK) { "安装包超过大小上限" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        onProgress(read, declared)
                    }
                }
                val actual = Hashes.toHex(digest.digest())
                require(actual == expectedSha256.lowercase()) { "下载内容与版本清单不符，已丢弃" }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return target
    }

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun installIntents(context: Context, file: File): List<Intent> {
        val uri: Uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        val preferred = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(flags)
        preferred.clipData = ClipData.newRawUri("apk", uri)
        // 兼容部分国产 ROM 安装器不响应 ACTION_VIEW 归档类型的后备路径
        @Suppress("DEPRECATION")
        val legacy = Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri).addFlags(flags)
        return listOf(preferred, legacy)
    }

    fun downloadPageIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun describe(error: Throwable): String {
        Log.i(TAG, "更新失败", error)
        return when (error) {
            is java.net.SocketTimeoutException -> "网络太慢或连接中断（下载被卡住超过 ${READ_TIMEOUT_MS / 1000} 秒）。可以改用下面的「用浏览器下载」。"
            is java.net.UnknownHostException -> "连不上 GitHub，当前网络可能访问不了。可以改用下面的「用浏览器下载」。"
            is java.net.ConnectException -> "连接被拒绝或网络不可用。可以改用下面的「用浏览器下载」。"
            is javax.net.ssl.SSLException -> "安全连接建立失败，网络可能被干扰。可以改用下面的「用浏览器下载」。"
            else -> error.localizedMessage ?: error.javaClass.simpleName
        }
    }
}
