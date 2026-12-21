package cn.linkvault

/**
 * 全仓业务字段与容量的唯一权威规格（Single Source of Truth）。
 *
 * 修改任意业务上限只需调整此处，采集、编辑器、数据库清洗与备份编解码自动同步。
 */
internal object VaultLimits {
    const val MAX_URL_CHARS = 16_000
    const val MAX_HTML_CHARS = 100_000
    const val MAX_PENDING_HTML_CHARS = 64_000
    const val MAX_TITLE_CHARS = 200
    const val MAX_BOOKMARK_NOTES_CHARS = 8_000
    const val MAX_SUMMARY_CHARS = 8_000
    const val MAX_SITE_NAME_CHARS = 200
    const val MAX_IMAGE_URL_CHARS = 500
    const val MAX_TAGS_CHARS = 1_000
    const val MAX_TAGS_PER_ITEM = 500
    const val MAX_NOTE_TEXT_CHARS = 16_000
    const val MAX_ANALYSIS_SOURCE_CHARS = 24_000
    const val MAX_SEARCH_CHARS = 500

    const val DAY_MS = 86_400_000L
    const val TRASH_RETENTION_DAYS = 30L
    const val TRASH_RETENTION_MS = TRASH_RETENTION_DAYS * DAY_MS
    const val BACKUP_KEEP_COUNT = 12

    const val MAX_RELAY_SNAPSHOT_BYTES = 512 * 1024
    const val RELAY_BATCH_SIZE = 50
    const val DEFAULT_RELAY_BASE_URL = "https://139.196.148.224/link-vault"
}
