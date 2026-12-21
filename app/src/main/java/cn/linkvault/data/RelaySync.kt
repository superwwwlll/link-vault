package cn.linkvault

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class RelayConfig(
    val enabled: Boolean,
    val baseUrl: String,
    val token: String
) {
    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/')

    val trimmedToken: String
        get() = token.trim()

    /** 仅允许合法 https:// 地址，严格拒绝明文 http://、含凭据 URL 或控制字符。 */
    val validBaseUrl: Boolean
        get() = normalizedBaseUrl.startsWith("https://", ignoreCase = true) && Links.valid(normalizedBaseUrl)

    val ready: Boolean
        get() = validBaseUrl && trimmedToken.isNotEmpty()
}

internal data class RelayAuthCheckResult(
    val count: Int,
    val latestCursor: Int
)

internal data class RelayPushResult(
    val accepted: Int,
    val latestCursor: Int
)

internal data class RelayFlushReport(
    val pushedCount: Int,
    val droppedCount: Int,
    val remainingCount: Int,
    val error: String? = null
)

/**
 * LinkVault Relay v1 单向云中转同步数据层实现。
 *
 * 安全与隐私边界：
 * - 仅同步非删除普通网页书签（`Bookmark.deletedAt == 0L` 且合法 `http/https`）；私密笔记与个人随手记绝不入队、绝不上传；
 * - 强制 `https://` 与同源重定向（委托 [Net]），拒绝明文 `http://` 外发 Bearer 密钥；
 * - 异常文案经 [Secrets.redact] 脱敏，队列文件 `relay-sync-queue.json` 仅存 canonical URL，不存密钥也不改 Room Schema。
 */
internal object RelaySync {
    const val SOURCE_ANDROID = "link-vault-android"
    private const val QUEUE_FILE_NAME = "relay-sync-queue.json"
    private val queueLock = Any()

    internal var getTransport: (endpoint: String, token: String) -> String = Net::getAuthenticated
    internal var postTransport: (endpoint: String, token: String, body: String) -> String = Net::postAuthenticated

    fun isSyncable(item: Bookmark): Boolean =
        item.deletedAt == 0L && Links.valid(item.url)

    /** 按 UTF-8 字节上限安全截断离线正文，不拆断多字节汉字或 emoji 代理对。 */
    fun truncateUtf8(text: String, maxBytes: Int = VaultLimits.MAX_RELAY_SNAPSHOT_BYTES): String {
        if (maxBytes <= 0 || text.isEmpty()) return ""
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        val out = StringBuilder(minOf(text.length, maxBytes))
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val cpBytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (bytes + cpBytes > maxBytes) break
            out.appendCodePoint(cp)
            bytes += cpBytes
            i += Character.charCount(cp)
        }
        return out.toString()
    }

    fun buildItemJson(item: Bookmark, snapshot: String?): JSONObject {
        val canonical = item.canonical.trim().ifEmpty { Links.canonical(item.url) }
        val tags = JSONArray().apply {
            TagRules.parse(item.tags).forEach { put(it) }
        }
        val cleanSnapshot = snapshot?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { truncateUtf8(it, VaultLimits.MAX_RELAY_SNAPSHOT_BYTES) }
            .orEmpty()
        return JSONObject()
            .put("url", item.url.trim())
            .put("canonical", canonical)
            .put("title", item.title)
            .put("notes", item.notes)
            .put("tags", tags)
            .put("summary", item.summary)
            .put("siteName", item.siteName.ifBlank { Links.siteName(item.url) })
            .put("snapshot", cleanSnapshot)
            .put("createdAt", item.createdAt)
            .put("updatedAt", item.updatedAt)
            .put("source", SOURCE_ANDROID)
    }

    fun buildPushPayload(entries: List<Pair<Bookmark, String?>>): String {
        val arr = JSONArray()
        entries.forEach { (bookmark, snapshot) ->
            arr.put(buildItemJson(bookmark, snapshot))
        }
        return JSONObject().put("items", arr).toString()
    }

    fun testConnection(config: RelayConfig): RelayAuthCheckResult {
        require(config.validBaseUrl) { "中转地址必须使用合法的 https:// 地址" }
        require(config.trimmedToken.isNotEmpty()) { "请先填写同步密钥" }
        val endpoint = "${config.normalizedBaseUrl}/auth-check"
        val raw = try {
            getTransport(endpoint, config.trimmedToken)
        } catch (e: Exception) {
            throw IllegalStateException(Secrets.redact(e.message, config.trimmedToken, "连接中转服务失败"))
        }
        val json = runCatching { JSONObject(raw) }.getOrElse { error("中转服务返回了无法解析的响应") }
        require(json.optBoolean("ok", false)) {
            val err = json.optString("error").trim()
            if (err.isNotEmpty()) "连接失败：$err" else "中转服务鉴权未通过"
        }
        return RelayAuthCheckResult(
            count = json.optInt("count", 0),
            latestCursor = json.optInt("latestCursor", 0)
        )
    }

    fun pushBatch(config: RelayConfig, entries: List<Pair<Bookmark, String?>>): RelayPushResult {
        require(config.validBaseUrl) { "中转地址必须使用合法的 https:// 地址" }
        require(config.trimmedToken.isNotEmpty()) { "请先填写同步密钥" }
        val syncable = entries.filter { isSyncable(it.first) }
        if (syncable.isEmpty()) return RelayPushResult(accepted = 0, latestCursor = 0)
        require(syncable.size <= VaultLimits.RELAY_BATCH_SIZE) {
            "单批最多推送 ${VaultLimits.RELAY_BATCH_SIZE} 条书签"
        }
        val endpoint = "${config.normalizedBaseUrl}/push"
        val payload = buildPushPayload(syncable)
        val raw = try {
            postTransport(endpoint, config.trimmedToken, payload)
        } catch (e: Exception) {
            throw IllegalStateException(Secrets.redact(e.message, config.trimmedToken, "推送到中转服务失败"))
        }
        val json = runCatching { JSONObject(raw) }.getOrElse { error("中转服务返回了无法解析的响应") }
        require(json.optBoolean("ok", false)) {
            val err = json.optString("error").trim()
            if (err.isNotEmpty()) "推送失败：$err" else "中转服务拒绝了本次推送"
        }
        return RelayPushResult(
            accepted = json.optInt("accepted", syncable.size),
            latestCursor = json.optInt("latestCursor", 0)
        )
    }

    // ---------------------------------------------------------------- 应用私有待同步队列（不改 Room Schema）

    private fun queueFile(context: Context): File = File(context.applicationContext.filesDir, QUEUE_FILE_NAME)

    fun loadQueue(context: Context): List<String> = synchronized(queueLock) {
        readQueueLocked(context)
    }

    fun pendingCount(context: Context): Int = synchronized(queueLock) {
        readQueueLocked(context).size
    }

    fun enqueue(context: Context, canonicals: Collection<String>): Int = synchronized(queueLock) {
        val existing = LinkedHashSet(readQueueLocked(context))
        var changed = false
        canonicals.forEach { raw ->
            val key = raw.trim()
            if (key.isNotEmpty() && existing.add(key)) changed = true
        }
        if (changed) writeQueueLocked(context, existing)
        existing.size
    }

    fun remove(context: Context, canonicals: Collection<String>): Int = synchronized(queueLock) {
        if (canonicals.isEmpty()) return@synchronized readQueueLocked(context).size
        val existing = LinkedHashSet(readQueueLocked(context))
        val changed = existing.removeAll(canonicals.toSet())
        if (changed) writeQueueLocked(context, existing)
        existing.size
    }

    fun clearQueue(context: Context) = synchronized(queueLock) {
        val file = queueFile(context)
        if (file.exists()) file.delete()
    }

    private fun readQueueLocked(context: Context): List<String> {
        val file = queueFile(context)
        if (!file.exists() || !file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeQueueLocked(context: Context, keys: Collection<String>) {
        val file = queueFile(context)
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val encoded = JSONArray().apply { keys.forEach { put(it) } }.toString()
        val tmp = File(file.parentFile, "$QUEUE_FILE_NAME.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /**
     * 按每批 ≤50 条将待同步队列推至云中转；已删除或非法书签直接清出队列且绝不上传。
     * 某批网络失败时保留剩余条目在队列中等待下次补发。
     */
    suspend fun flushQueue(context: Context, db: VaultDb, config: RelayConfig): RelayFlushReport {
        val appContext = context.applicationContext
        val pending = loadQueue(appContext)
        if (pending.isEmpty()) {
            return RelayFlushReport(pushedCount = 0, droppedCount = 0, remainingCount = 0)
        }
        val dao = db.bookmarks()
        val toDrop = mutableListOf<String>()
        val toSend = mutableListOf<Pair<Bookmark, String?>>()
        for (key in pending) {
            val item = dao.byKey(key)
            if (item == null || !isSyncable(item)) {
                toDrop += key
            } else {
                val snapshot = Snapshots.get(appContext, item.id)
                toSend += item to snapshot
            }
        }
        if (toDrop.isNotEmpty()) remove(appContext, toDrop)
        if (toSend.isEmpty()) {
            return RelayFlushReport(
                pushedCount = 0,
                droppedCount = toDrop.size,
                remainingCount = pendingCount(appContext)
            )
        }
        if (!config.ready) {
            val reason = if (!config.validBaseUrl) "中转地址必须使用合法的 https:// 地址" else "请先填写同步密钥"
            return RelayFlushReport(
                pushedCount = 0,
                droppedCount = toDrop.size,
                remainingCount = pendingCount(appContext),
                error = reason
            )
        }
        var pushed = 0
        for (batch in toSend.chunked(VaultLimits.RELAY_BATCH_SIZE)) {
            try {
                pushBatch(config, batch)
                val sentKeys = batch.map { it.first.canonical }
                remove(appContext, sentKeys)
                pushed += batch.size
            } catch (e: Exception) {
                val redacted = Secrets.redact(e.message, config.trimmedToken, "同步失败，已保留待补发队列")
                return RelayFlushReport(
                    pushedCount = pushed,
                    droppedCount = toDrop.size,
                    remainingCount = pendingCount(appContext),
                    error = redacted
                )
            }
        }
        return RelayFlushReport(
            pushedCount = pushed,
            droppedCount = toDrop.size,
            remainingCount = pendingCount(appContext)
        )
    }
}
