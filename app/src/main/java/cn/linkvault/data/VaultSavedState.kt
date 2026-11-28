package cn.linkvault

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle

/**
 * 全仓唯一的 [SavedStateHandle] 会话键值门面（Single Source of Truth）。
 *
 * 严格保持既有键名与 Bundle 结构兼容，收敛散落在 ViewModel 与 Controller 中的裸字符串键。
 */
internal class VaultSavedState(private val saved: SavedStateHandle) {

    var tab: Int
        get() = saved.get<Int>(KEY_TAB) ?: 0
        set(value) { saved[KEY_TAB] = value }

    var detailId: Long?
        get() = saved.get<Long>(KEY_DETAIL)
        set(value) { saved[KEY_DETAIL] = value }

    var scope: Int
        get() = saved.get<Int>(KEY_SCOPE) ?: 0
        set(value) { saved[KEY_SCOPE] = value }

    fun readSortOrder(fallback: Int): Int = saved.get<Int>(KEY_SORT) ?: fallback
    fun writeSortOrder(value: Int) { saved[KEY_SORT] = value }

    var trashOpen: Boolean
        get() = saved.get<Boolean>(KEY_TRASH_OPEN) ?: false
        set(value) { saved[KEY_TRASH_OPEN] = value }

    var search: String
        get() = saved.get<String>(KEY_SEARCH) ?: ""
        set(value) { saved[KEY_SEARCH] = value }

    var filter: String
        get() = saved.get<String>(KEY_FILTER) ?: ""
        set(value) { saved[KEY_FILTER] = value }

    var pending: String?
        get() = saved.get<String>(KEY_PENDING)
        set(value) { saved[KEY_PENDING] = value }

    var pendingTitle: String?
        get() = saved.get<String>(KEY_PENDING_TITLE)
        set(value) { saved[KEY_PENDING_TITLE] = value }

    var pendingHtml: String?
        get() = saved.get<String>(KEY_PENDING_HTML)
        set(value) { saved[KEY_PENDING_HTML] = value }

    var detected: List<String>
        get() = saved.get<ArrayList<String>>(KEY_DETECTED)?.toList() ?: emptyList()
        set(value) { saved[KEY_DETECTED] = if (value.isEmpty()) null else ArrayList(value) }

    var importPreviewActive: Boolean
        get() = saved.get<Boolean>(KEY_IMPORT_PREVIEW) == true
        set(value) { saved[KEY_IMPORT_PREVIEW] = value }

    fun saveBookmarkDraft(value: Draft?) {
        saved[KEY_DRAFT] = value?.let { d ->
            Bundle().apply {
                putLong("id", d.id)
                putString("url", d.url)
                putString("title", d.title)
                putString("notes", d.notes)
                putString("tags", d.tags)
            }
        }
    }

    fun restoreBookmarkDraft(): Draft? = saved.get<Bundle>(KEY_DRAFT)?.let {
        Draft(
            id = it.getLong("id"),
            url = it.getString("url", ""),
            title = it.getString("title", ""),
            notes = it.getString("notes", ""),
            tags = it.getString("tags", "")
        )
    }

    var noteSearch: String
        get() = saved.get<String>(KEY_NOTE_SEARCH) ?: ""
        set(value) { saved[KEY_NOTE_SEARCH] = value }

    fun saveNoteDraft(value: NoteDraft?) {
        if (value == null) {
            saved[KEY_NOTE_DRAFT_ID] = null
            saved[KEY_NOTE_DRAFT_TEXT] = null
            saved[KEY_NOTE_DRAFT_SECRET] = null
        } else {
            saved[KEY_NOTE_DRAFT_ID] = value.id
            saved[KEY_NOTE_DRAFT_TEXT] = value.text
            saved[KEY_NOTE_DRAFT_SECRET] = value.secret
        }
    }

    /** 标记缺失时按私密恢复（fail-closed），防止私密草稿在进程重建后意外落入明文列。 */
    fun restoreNoteDraft(): NoteDraft? {
        val text = saved.get<String>(KEY_NOTE_DRAFT_TEXT) ?: return null
        val secret = saved.get<Boolean>(KEY_NOTE_DRAFT_SECRET) ?: true
        return NoteDraft(
            id = saved.get<Long>(KEY_NOTE_DRAFT_ID) ?: 0L,
            text = text,
            secret = secret
        )
    }

    companion object {
        private const val KEY_TAB = "tab"
        private const val KEY_DETAIL = "detail"
        private const val KEY_SCOPE = "scope"
        private const val KEY_SORT = "sort"
        private const val KEY_TRASH_OPEN = "trashOpen"
        private const val KEY_SEARCH = "search"
        private const val KEY_FILTER = "filter"
        private const val KEY_PENDING = "pending"
        private const val KEY_PENDING_TITLE = "pendingTitle"
        private const val KEY_PENDING_HTML = "pendingHtml"
        private const val KEY_DETECTED = "detected"
        private const val KEY_DRAFT = "draft"
        private const val KEY_IMPORT_PREVIEW = "importPreview"

        private const val KEY_NOTE_SEARCH = "noteSearch"
        private const val KEY_NOTE_DRAFT_ID = "noteDraftId"
        private const val KEY_NOTE_DRAFT_TEXT = "noteDraftText"
        private const val KEY_NOTE_DRAFT_SECRET = "noteDraftSecret"
    }
}
