package cn.linkvault

import android.app.Application
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed class QuickShareOutcome {
    data class SavedLink(val bookmarkId: Long, val title: String, val existed: Boolean) : QuickShareOutcome()
    data class SavedNote(val noteId: Long) : QuickShareOutcome()
    data class NeedsFullApp(val intent: Intent) : QuickShareOutcome()
}

/**
 * 透明分享接收入口的状态协调器（位于 state 层，遵守 ui -> state -> data 单向依赖）：
 * - 单链接分享直接 0.2s 静默落库并按设置异步补抓标题与正文，不打断用户正在浏览的原应用；
 * - 多链接分享或无法识别的分享优雅移交主应用 [MainActivity] 完整处理。
 */
internal object QuickShareHandler {
    const val EXTRA_EDIT_BOOKMARK_ID = "cn.linkvault.extra.EDIT_BOOKMARK_ID"
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun themePreference(app: Application): String = VaultPreferences(app).theme

    suspend fun handle(app: Application, intent: Intent, fetchMetadata: Boolean = true): QuickShareOutcome {
        val shared = Capture.fromShare(intent) ?: return QuickShareOutcome.NeedsFullApp(intent)
        val urls = Links.extract(shared.text.take(VaultLimits.MAX_URL_CHARS))
        if (urls.size > 1) return QuickShareOutcome.NeedsFullApp(intent)

        val db = VaultDb.get(app)
        if (urls.isEmpty()) {
            val plain = shared.text.trim().take(NoteCrypto.MAX_TEXT)
            if (plain.isEmpty()) return QuickShareOutcome.NeedsFullApp(intent)
            val now = System.currentTimeMillis()
            val id = withContext(Dispatchers.IO) {
                db.notes().insert(Note(text = plain, createdAt = now, updatedAt = now))
            }
            return QuickShareOutcome.SavedNote(id)
        }

        val url = urls.first()
        val key = runCatching { Links.canonical(url) }.getOrNull() ?: return QuickShareOutcome.NeedsFullApp(intent)
        return withContext(Dispatchers.IO) {
            val dao = db.bookmarks()
            val existing = dao.byKey(key)
            if (existing != null) {
                return@withContext QuickShareOutcome.SavedLink(
                    bookmarkId = existing.id,
                    title = Links.displayTitle(existing.url, existing.title),
                    existed = true
                )
            }
            val now = System.currentTimeMillis()
            val rawTitle = Titles.cleanse(url, shared.title, Links.siteName(url)).ifBlank { Links.fallbackTitle(url) }
            val noteText = shared.text
                .replaceFirst(url, " ")
                .trim()
                .take(VaultLimits.MAX_BOOKMARK_NOTES_CHARS)
            val item = Bookmark(
                url = url,
                canonical = key,
                title = rawTitle,
                notes = if (noteText.equals(rawTitle, ignoreCase = true)) "" else noteText,
                createdAt = now,
                updatedAt = now
            )
            val id = dao.insert(item)
            val prefs = VaultPreferences(app)
            if (prefs.relayEnabled) {
                backgroundScope.launch {
                    RelaySyncController.enqueueAndFlushFromQuickShare(app, db, key)
                }
            }
            if (fetchMetadata && prefs.fetchEnabled && url.startsWith("https://", true)) {
                backgroundScope.launch {
                    runCatching {
                        val head = Net.fetchHead(url)
                        val fresh = dao.byId(id)
                        if (fresh != null && fresh.deletedAt == 0L && !head.isEmpty) {
                            val cleaned = Titles.cleanse(url, head.title, head.siteName)
                            val nextTitle = if (fresh.title == rawTitle && cleaned.isNotBlank()) cleaned else fresh.title
                            dao.update(fresh.copy(
                                title = nextTitle,
                                summary = fresh.summary.ifBlank { head.description },
                                siteName = fresh.siteName.ifBlank { head.siteName },
                                image = fresh.image.ifBlank { head.image },
                                fetchedAt = System.currentTimeMillis()
                            ))
                            RelaySyncController.enqueueAndFlushFromQuickShare(app, db, key)
                        }
                    }
                }
            }
            QuickShareOutcome.SavedLink(bookmarkId = id, title = rawTitle, existed = false)
        }
    }
}
