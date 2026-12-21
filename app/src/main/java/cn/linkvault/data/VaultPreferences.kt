package cn.linkvault

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 全仓唯一的 SharedPreferences 访问门面（Single Source of Truth）。
 *
 * 严格保持既有 XML 文件名（`appearance`、`settings`、`draft`）与全部键值名称、类型不变，
 * 确保已安装用户覆盖升级零数据迁移风险。
 */
internal class VaultPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val appearance = appContext.getSharedPreferences(PREFS_APPEARANCE, Context.MODE_PRIVATE)
    private val settings = appContext.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
    private val draftStore = appContext.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- 外观与列表偏好

    var theme: String
        get() = appearance.getString(KEY_THEME, "system") ?: "system"
        set(value) = appearance.edit().putString(KEY_THEME, value).apply()

    var compactCollection: Boolean
        get() = appearance.getBoolean(KEY_COMPACT_COLLECTION, true)
        set(value) = appearance.edit().putBoolean(KEY_COMPACT_COLLECTION, value).apply()

    var sortOrder: Int
        get() = appearance.getInt(KEY_SORT, 0)
        set(value) = appearance.edit().putInt(KEY_SORT, value).apply()

    // ---------------------------------------------------------------- 联网抓取

    var fetchEnabled: Boolean
        get() = settings.getBoolean(KEY_FETCH, false)
        set(value) = settings.edit().putBoolean(KEY_FETCH, value).apply()

    // ---------------------------------------------------------------- AI 接口与翻译

    var aiEnabled: Boolean
        get() = settings.getBoolean(KEY_AI_ON, false)
        set(value) = settings.edit().putBoolean(KEY_AI_ON, value).apply()

    var aiEndpoint: String
        get() = settings.getString(KEY_AI_ENDPOINT, AiProviders.default.endpoint).orEmpty()
        set(value) = settings.edit().putString(KEY_AI_ENDPOINT, value).apply()

    var aiModel: String
        get() = settings.getString(KEY_AI_MODEL, AiProviders.default.model).orEmpty()
        set(value) = settings.edit().putString(KEY_AI_MODEL, value).apply()

    var aiKey: String
        get() = settings.getString(KEY_AI_KEY, "").orEmpty()
        set(value) = settings.edit().putString(KEY_AI_KEY, value).apply()

    fun clearAiKey() {
        settings.edit().remove(KEY_AI_KEY).apply()
    }

    var aiVerifiedHash: String
        get() = settings.getString(KEY_AI_VERIFIED_HASH, "").orEmpty()
        set(value) = settings.edit().putString(KEY_AI_VERIFIED_HASH, value).apply()

    fun clearAiVerifiedHash() {
        settings.edit().remove(KEY_AI_VERIFIED_HASH).apply()
    }

    fun readAiProvider(currentEndpoint: String): String =
        settings.getString(KEY_AI_PROVIDER, AiProviders.detect(currentEndpoint).id).orEmpty()

    fun writeAiProvider(id: String) {
        settings.edit().putString(KEY_AI_PROVIDER, id).apply()
    }

    // ---------------------------------------------------------------- AI 阅读助手

    var analysisAuto: Boolean
        get() = settings.getBoolean(KEY_ANALYSIS_AUTO, false)
        set(value) = settings.edit().putBoolean(KEY_ANALYSIS_AUTO, value).apply()

    var analysisProfile: String
        get() = settings.getString(KEY_ANALYSIS_PROFILE, "").orEmpty()
        set(value) = settings.edit().putString(KEY_ANALYSIS_PROFILE, value).apply()

    var analysisTemplateId: String
        get() = settings.getString(KEY_ANALYSIS_TEMPLATE, "quick").orEmpty()
        set(value) = settings.edit().putString(KEY_ANALYSIS_TEMPLATE, value).apply()

    fun loadAnalysisTemplates(): List<AnalysisTemplate> = runCatching {
        val array = JSONArray(settings.getString(KEY_ANALYSIS_TEMPLATES, "[]"))
        (0 until array.length()).map { index ->
            val obj = array.getJSONObject(index)
            AnalysisTemplate(obj.getString("id"), obj.getString("name"), obj.getString("prompt"))
        }
    }.getOrDefault(emptyList()).ifEmpty { Analysis.defaults }

    fun saveAnalysisTemplates(templates: List<AnalysisTemplate>) {
        val encoded = JSONArray().apply {
            templates.forEach {
                put(JSONObject().put("id", it.id).put("name", it.name).put("prompt", it.prompt))
            }
        }.toString()
        settings.edit().putString(KEY_ANALYSIS_TEMPLATES, encoded).apply()
    }

    // ---------------------------------------------------------------- 备份与自更新

    var lastBackupAt: Long
        get() = settings.getLong(KEY_LAST_BACKUP, 0L)
        set(value) = settings.edit().putLong(KEY_LAST_BACKUP, value).apply()

    var backupFolder: String
        get() = settings.getString(KEY_BACKUP_FOLDER, "").orEmpty()
        set(value) = settings.edit().putString(KEY_BACKUP_FOLDER, value).apply()

    fun clearBackupFolder() {
        settings.edit().remove(KEY_BACKUP_FOLDER).apply()
    }

    var autoCheckUpdates: Boolean
        get() = settings.getBoolean(KEY_AUTO_CHECK, true)
        set(value) = settings.edit().putBoolean(KEY_AUTO_CHECK, value).apply()

    var lastUpdateCheckAt: Long
        get() = settings.getLong(KEY_LAST_CHECK, 0L)
        set(value) = settings.edit().putLong(KEY_LAST_CHECK, value).apply()

    // ---------------------------------------------------------------- 云中转同步（LinkVault Relay v1）

    var relayEnabled: Boolean
        get() = settings.getBoolean(KEY_RELAY_ENABLED, false)
        set(value) = settings.edit().putBoolean(KEY_RELAY_ENABLED, value).apply()

    var relayBaseUrl: String
        get() = settings.getString(KEY_RELAY_BASE_URL, VaultLimits.DEFAULT_RELAY_BASE_URL)
            ?.ifBlank { VaultLimits.DEFAULT_RELAY_BASE_URL }
            ?: VaultLimits.DEFAULT_RELAY_BASE_URL
        set(value) = settings.edit().putString(KEY_RELAY_BASE_URL, value).apply()

    var relayToken: String
        get() = settings.getString(KEY_RELAY_TOKEN, "").orEmpty()
        set(value) = settings.edit().putString(KEY_RELAY_TOKEN, value).apply()

    fun clearRelayToken() {
        settings.edit().remove(KEY_RELAY_TOKEN).apply()
    }

    var relayLastSyncAt: Long
        get() = settings.getLong(KEY_RELAY_LAST_SYNC, 0L)
        set(value) = settings.edit().putLong(KEY_RELAY_LAST_SYNC, value).apply()

    var relayLastError: String
        get() = settings.getString(KEY_RELAY_LAST_ERROR, "").orEmpty()
        set(value) = settings.edit().putString(KEY_RELAY_LAST_ERROR, value).apply()

    // ---------------------------------------------------------------- 跨进程草稿持久化

    fun saveProcessDraft(value: Draft?, processToken: String) {
        draftStore.edit().apply {
            if (value == null) {
                clear()
            } else {
                putBoolean(KEY_DRAFT_ACTIVE, true)
                putLong(KEY_DRAFT_ID, value.id)
                putString(KEY_DRAFT_URL, value.url)
                putString(KEY_DRAFT_TITLE, value.title)
                putString(KEY_DRAFT_NOTES, value.notes)
                putString(KEY_DRAFT_TAGS, value.tags)
                putString(KEY_DRAFT_PROCESS, processToken)
            }
        }.apply()
    }

    /** 仅当真正重启过进程（processToken 不同）时恢复落盘草稿，避免同进程多实例串味。 */
    fun restoreProcessDraft(currentProcessToken: String): Draft? {
        if (!draftStore.getBoolean(KEY_DRAFT_ACTIVE, false)) return null
        if (draftStore.getString(KEY_DRAFT_PROCESS, "") == currentProcessToken) return null
        return Draft(
            id = draftStore.getLong(KEY_DRAFT_ID, 0L),
            url = draftStore.getString(KEY_DRAFT_URL, "").orEmpty(),
            title = draftStore.getString(KEY_DRAFT_TITLE, "").orEmpty(),
            notes = draftStore.getString(KEY_DRAFT_NOTES, "").orEmpty(),
            tags = draftStore.getString(KEY_DRAFT_TAGS, "").orEmpty()
        )
    }

    companion object {
        const val PREFS_APPEARANCE = "appearance"
        const val PREFS_SETTINGS = "settings"
        const val PREFS_DRAFT = "draft"

        private const val KEY_THEME = "theme"
        private const val KEY_COMPACT_COLLECTION = "compactCollection"
        private const val KEY_SORT = "sort"

        private const val KEY_FETCH = "fetch"
        private const val KEY_AI_ON = "aiOn"
        private const val KEY_AI_ENDPOINT = "aiEndpoint"
        private const val KEY_AI_MODEL = "aiModel"
        private const val KEY_AI_KEY = "aiKey"
        private const val KEY_AI_VERIFIED_HASH = "aiVerifiedHash"
        private const val KEY_AI_PROVIDER = "aiProvider"

        private const val KEY_ANALYSIS_AUTO = "analysisAuto"
        private const val KEY_ANALYSIS_PROFILE = "analysisProfile"
        private const val KEY_ANALYSIS_TEMPLATE = "analysisTemplate"
        private const val KEY_ANALYSIS_TEMPLATES = "analysisTemplates"

        private const val KEY_LAST_BACKUP = "lastBackup"
        private const val KEY_BACKUP_FOLDER = "backupFolder"
        private const val KEY_AUTO_CHECK = "autoCheck"
        private const val KEY_LAST_CHECK = "lastCheck"

        private const val KEY_RELAY_ENABLED = "relayEnabled"
        private const val KEY_RELAY_BASE_URL = "relayBaseUrl"
        private const val KEY_RELAY_TOKEN = "relayToken"
        private const val KEY_RELAY_LAST_SYNC = "relayLastSyncAt"
        private const val KEY_RELAY_LAST_ERROR = "relayLastError"

        private const val KEY_DRAFT_ACTIVE = "active"
        private const val KEY_DRAFT_ID = "id"
        private const val KEY_DRAFT_URL = "url"
        private const val KEY_DRAFT_TITLE = "title"
        private const val KEY_DRAFT_NOTES = "notes"
        private const val KEY_DRAFT_TAGS = "tags"
        private const val KEY_DRAFT_PROCESS = "process"
    }
}
