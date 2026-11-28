package cn.linkvault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.room.withTransaction
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 列表与编辑器用的一行笔记视图模型。 */
data class NoteRow(
    val id: Long,
    val text: String,
    val secret: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    /** 私密笔记且当前未解锁：正文不暴露任何字符。 */
    val locked: Boolean = false,
    /** 已解锁但无法用当前主密码解开（来自其他备份的主密码或密文损坏）。 */
    val unreadable: Boolean = false
) {
    val heading: String get() = if (locked || unreadable) "" else Titles.collapse(text.lineSequence().first())
    val summary: String get() = if (locked || unreadable) "" else text.substringAfter('\n', "").trim()
}

/**
 * 笔记区与主密码会话状态控制器。
 *
 * 会话键值统一通过 [VaultSavedState] 持久化，并发互斥统一委托 [BusyRunner]。
 */
class NotesController internal constructor(
    private val db: VaultDb,
    private val scope: CoroutineScope,
    private val savedState: VaultSavedState,
    private val toast: (String) -> Unit,
    private val fail: (String) -> Unit,
    private val onSaved: (Note) -> Unit = {},
    private val onDeleted: (Long) -> Unit = {}
) {
    constructor(
        db: VaultDb,
        scope: CoroutineScope,
        saved: SavedStateHandle,
        toast: (String) -> Unit,
        fail: (String) -> Unit,
        onSaved: (Note) -> Unit = {},
        onDeleted: (Long) -> Unit = {}
    ) : this(db, scope, VaultSavedState(saved), toast, fail, onSaved, onDeleted)

    private val notes = db.notes()
    private val vault = db.vault()
    private val runner = BusyRunner(scope, fail)

    private var raw by mutableStateOf(emptyList<Note>())
    private var session: KeySession? = null
    private var master: VaultMaster? = null
    private var collectJob: Job? = null
    private var publishToken = 0

    var rows by mutableStateOf(emptyList<NoteRow>()); private set
    var search by mutableStateOf(savedState.noteSearch); private set
    var hasMaster by mutableStateOf(false); private set
    var unlocked by mutableStateOf(false); private set
    val busy: Boolean get() = runner.busy
    var draft by mutableStateOf(savedState.restoreNoteDraft()); private set
    var unlockRequired by mutableStateOf(false); private set
    var masterSetupRequired by mutableStateOf(false); private set

    val total: Int get() = raw.size
    val secretTotal: Int get() = raw.count { it.secret }

    init {
        scope.launch {
            master = vault.master()
            hasMaster = master != null
            reload()
        }
    }

    fun afterImport() {
        scope.launch {
            master = vault.master()
            hasMaster = master != null
        }
    }

    fun reload() {
        collectJob?.cancel()
        collectJob = scope.launch {
            notes.observe()
                .catch { if (it is CancellationException) throw it; fail("读取笔记失败：${it.localizedMessage}") }
                .collect { raw = it; publish() }
        }
    }

    private fun publish() {
        val token = ++publishToken
        val snapshot = raw
        val key = session
        scope.launch {
            val next = withContext(Dispatchers.Default) { snapshot.map { render(it, key) } }
            if (token == publishToken) rows = next
        }
    }

    private fun render(note: Note, key: KeySession?): NoteRow = when {
        !note.secret -> NoteRow(note.id, note.text, false, note.createdAt, note.updatedAt)
        key == null -> NoteRow(note.id, "", true, note.createdAt, note.updatedAt, locked = true)
        else -> runCatching { NoteRow(note.id, NoteCrypto.openText(key, note.cipher), true, note.createdAt, note.updatedAt) }
            .getOrDefault(NoteRow(note.id, "", true, note.createdAt, note.updatedAt, unreadable = true))
    }

    val visible: List<NoteRow> get() {
        val query = search.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return rows
        return rows.filter { !it.locked && !it.unreadable && it.text.lowercase(Locale.ROOT).contains(query) }
    }

    val hiddenByLock: Int get() = if (search.isBlank()) 0 else rows.count { it.locked }

    fun search(value: String) {
        search = value.take(VaultLimits.MAX_SEARCH_CHARS)
        savedState.noteSearch = search
    }

    // ------------------------------------------------------------ 编辑器

    fun create(seed: String = "") {
        edit(NoteDraft(text = seed.trim().take(NoteCrypto.MAX_TEXT)))
    }

    fun open(row: NoteRow) {
        if (row.unreadable) { fail("这条笔记属于另一个主密码，先解锁原来那个才能看和改"); return }
        if (row.locked) { requireKey(); return }
        edit(NoteDraft(row.id, row.text, row.secret))
    }

    fun edit(value: NoteDraft?) {
        draft = value
        savedState.saveNoteDraft(value)
        unlockRequired = false
    }

    fun change(value: NoteDraft) {
        val next = value.copy(text = value.text.take(NoteCrypto.MAX_TEXT))
        draft = next
        savedState.saveNoteDraft(next)
    }

    fun save() {
        val current = draft ?: return
        runner.launch(errorPrefix = "保存笔记失败") {
            store(current)
        }
    }

    private suspend fun store(value: NoteDraft) {
        val body = value.text.trim()
        if (body.isEmpty()) { fail("笔记内容不能为空"); return }
        if (value.secret && session == null) { requireKey(); return }
        val existing = if (value.id > 0) notes.byId(value.id) else null
        val now = System.currentTimeMillis()
        val row = if (value.secret) {
            val salt = master?.salt?.let { NoteCrypto.decode(it) } ?: run { requireKey(); return }
            Note(
                id = existing?.id ?: 0L,
                text = "",
                cipher = NoteCrypto.sealTextWith(session!!, salt, body),
                secret = true,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
        } else {
            Note(
                id = existing?.id ?: 0L,
                text = body,
                cipher = "",
                secret = false,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
        }
        val id = if (existing == null) notes.insert(row) else { notes.update(row); row.id }
        onSaved(row.copy(id = id))
        edit(null)
        toast(if (existing == null) "已保存笔记" else "已更新笔记")
    }

    fun requireKey() {
        if (hasMaster) unlockRequired = true else masterSetupRequired = true
    }

    fun dismissKeyPrompt() {
        unlockRequired = false
        masterSetupRequired = false
    }

    fun capture(text: String) {
        val body = text.trim().take(NoteCrypto.MAX_TEXT)
        if (body.isEmpty()) { fail("剪贴板里没有文字"); return }
        runner.launch(errorPrefix = "存为笔记失败") {
            if (notes.plainTexts().any { it == body }) {
                toast("这段文字已经在笔记里了")
                return@launch
            }
            val now = System.currentTimeMillis()
            val row = Note(text = body, createdAt = now, updatedAt = now)
            onSaved(row.copy(id = notes.insert(row)))
            toast("已存为笔记 · ${body.length} 字")
        }
    }

    fun delete(id: Long) {
        runner.launch(errorPrefix = "删除失败") {
            check(notes.delete(id) == 1) { "这条笔记已不存在" }
            onDeleted(id)
            if (draft?.id == id) edit(null)
            toast("已删除笔记。笔记不进回收站，删掉就没了")
        }
    }

    fun plainText(id: Long): String? =
        rows.firstOrNull { it.id == id }?.takeIf { !it.locked && !it.unreadable }?.text

    // ------------------------------------------------------------ 主密码

    fun setupMaster(password: String, confirm: String) {
        if (busy) return
        if (hasMaster) { fail("主密码已经设置过了，要换请走「修改主密码」"); return }
        if (!NoteCrypto.validPassword(password)) { fail("主密码至少需要 ${NoteCrypto.MIN_PASSWORD} 个字符"); return }
        if (password != confirm) { fail("两次输入的主密码不一致"); return }
        runner.launch(errorPrefix = "设置主密码失败") {
            val salt = NoteCrypto.newSalt()
            val row = VaultMaster(salt = NoteCrypto.encode(salt), verifier = NoteCrypto.verifierText(password, salt))
            db.withTransaction { check(vault.insert(row) > 0L) { "主密码写入失败" } }
            val nextSession = KeySession.fromPassword(password)
            session?.lock()
            master = row
            hasMaster = true
            session = nextSession
            unlocked = true
            masterSetupRequired = false
            publish()
            toast("主密码已设置。它不记在任何地方，忘了无法找回")
            draft?.let { store(it) }
        }
    }

    suspend fun masterForBackup(password: CharArray): VaultMaster {
        val current = vault.master()
        if (current == null) {
            require(NoteCrypto.validPassword(password)) { "主密码至少需要 ${NoteCrypto.MIN_PASSWORD} 个字符" }
            val salt = NoteCrypto.newSalt()
            val row = VaultMaster(salt = NoteCrypto.encode(salt), verifier = NoteCrypto.verifierText(password, salt))
            db.withTransaction { check(vault.insert(row) > 0L) { "主密码写入失败" } }
            master = row
            hasMaster = true
            return row
        }
        val key = KeySession(password)
        val matched = try {
            runCatching { NoteCrypto.check(key, NoteCrypto.decode(current.verifier)) }.getOrDefault(false)
        } finally {
            key.lock()
        }
        require(matched) { "这个密码不是你的笔记主密码。加密备份用的就是它，忘了请走「修改主密码」" }
        return current
    }

    fun unlock(password: String) {
        val current = master ?: run { masterSetupRequired = true; return }
        runner.launch(errorPrefix = "解锁失败") {
            val key = KeySession.fromPassword(password)
            var transferred = false
            try {
                if (!NoteCrypto.check(key, NoteCrypto.decode(current.verifier))) {
                    fail("主密码不对")
                    return@launch
                }
                session?.lock()
                session = key
                transferred = true
                unlocked = true
                unlockRequired = false
                publish()
                val secret = raw.count { it.secret }
                toast(if (secret > 0) "已解锁 $secret 条私密笔记" else "已解锁")
                draft?.let { store(it) }
            } finally {
                if (!transferred) key.lock()
            }
        }
    }

    val draftLocked: Boolean get() = draft?.secret == true && !unlocked

    fun lock() {
        session?.lock()
        session = null
        unlocked = false
        masterSetupRequired = false
        if (draftLocked) unlockRequired = true
        rows = rows.map { if (it.secret) it.copy(text = "", locked = true, unreadable = false) else it }
        publish()
    }

    val canChangeMaster: Boolean get() = hasMaster

    fun changeMaster(old: String, fresh: String, confirm: String) {
        val current = master ?: run { fail("还没有设置主密码"); return }
        if (busy) return
        if (!NoteCrypto.validPassword(fresh)) { fail("新主密码至少需要 ${NoteCrypto.MIN_PASSWORD} 个字符"); return }
        if (fresh != confirm) { fail("两次输入的新主密码不一致"); return }
        runner.launch(errorPrefix = "修改主密码失败，改动已整体回滚") {
            val oldKey = KeySession.fromPassword(old)
            var newKey: KeySession? = null
            var transferred = false
            try {
                if (!NoteCrypto.check(oldKey, NoteCrypto.decode(current.verifier))) {
                    fail("旧主密码不对，没有改动任何内容")
                    return@launch
                }
                val newSalt = NoteCrypto.newSalt()
                val freshKey = KeySession.fromPassword(fresh)
                newKey = freshKey
                val next = VaultMaster(
                    id = current.id,
                    salt = NoteCrypto.encode(newSalt),
                    verifier = NoteCrypto.verifierText(fresh, newSalt),
                    createdAt = current.createdAt
                )
                val (undecryptable, rewritten) = withContext(Dispatchers.Default) {
                    db.withTransaction {
                        val bad = ArrayList<Long>()
                        val done = ArrayList<Note>()
                        notes.all().filter { it.secret }.forEach { note ->
                            val text = runCatching { NoteCrypto.openText(oldKey, note.cipher) }.getOrNull()
                            if (text == null) bad += note.id
                            else done += note.copy(cipher = NoteCrypto.sealTextWith(freshKey, newSalt, text))
                        }
                        if (bad.isEmpty()) {
                            done.forEach { check(notes.update(it) == 1) { "笔记已不存在，改动整体回滚" } }
                            check(vault.update(next) == 1) { "主密码记录已不存在，改动整体回滚" }
                        }
                        bad.size to done.size
                    }
                }
                if (undecryptable > 0) {
                    fail("$undecryptable 条私密笔记用旧主密码解不开（可能来自别人的备份），已放弃修改，一个字都没改")
                    return@launch
                }
                session?.lock()
                master = next
                session = freshKey
                transferred = true
                unlocked = true
                publish()
                toast("已用新主密码重新加密 $rewritten 条私密笔记")
            } finally {
                oldKey.lock()
                if (!transferred) newKey?.lock()
            }
        }
    }
}
