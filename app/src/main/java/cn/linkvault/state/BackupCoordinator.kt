package cn.linkvault

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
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
 * 本地备份、多格式导出、SAF 备份文件夹轮转清理与导入预览合并协调器。
 *
 * 消除 [VaultViewModel] 中四套重复的 SAF 流导出模板，集中管理临时预览缓存文件生命周期。
 */
internal class BackupCoordinator(
    private val app: Application,
    private val db: VaultDb,
    private val prefs: VaultPreferences,
    private val savedState: VaultSavedState,
    private val scope: CoroutineScope,
    private val runner: BusyRunner,
    private val masterForBackup: suspend (CharArray) -> VaultMaster,
    private val onAfterImport: () -> Unit,
    private val toast: (String) -> Unit,
    private val fail: (String) -> Unit
) {
    private val dao = db.bookmarks()

    var lastBackupAt by mutableLongStateOf(prefs.lastBackupAt); private set
    var backupFolder by mutableStateOf(prefs.backupFolder); private set
    var preview by mutableStateOf<ImportPreview?>(null); private set
    private var pendingArchive: FullArchive? = null

    private val previewFile: File get() = File(app.cacheDir, "pending-import.json")
    private val securePreviewFile: File get() = File(app.cacheDir, "pending-import.lvault")

    init {
        if (savedState.importPreviewActive) restoreImport()
    }

    private fun markBackedUp() {
        val now = System.currentTimeMillis()
        lastBackupAt = now
        prefs.lastBackupAt = now
    }

    fun setBackupFolder(uri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            fail("系统没有授予长期访问权限，请重新选择文件夹。${e.localizedMessage ?: ""}")
            return
        }
        backupFolder = uri.toString()
        prefs.backupFolder = backupFolder
        toast("已设置备份文件夹")
    }

    fun clearBackupFolder() {
        backupFolder = ""
        prefs.clearBackupFolder()
        toast("已取消备份文件夹")
    }

    fun backupNow() {
        val folder = backupFolder
        if (folder.isEmpty()) { fail("还没有设置备份文件夹"); return }
        runner.launch(errorPrefix = "备份到文件夹失败", errorSuffix = "。可改用「导出收藏」手动选择位置。") {
            val name = "${Backup.BACKUP_PREFIX}${Stamp.fileNameStamp()}.json"
            val summary = withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                val rows = dao.all()
                val plainNotes = db.notes().all().filter { !it.secret }
                val target = DocumentsContract.createDocument(resolver, Uri.parse(folder), "application/json", name)
                    ?: error("无法在所选文件夹中创建文件")
                resolver.openOutputStream(target, "wt")?.use { it.write(Backup.encode(rows, plainNotes)); it.flush() }
                    ?: error("无法写入文件")
                pruneBackups(folder)
                rows.size to plainNotes.size
            }
            markBackedUp()
            toast("已备份 ${summary.first} 条收藏、${summary.second} 条普通笔记到所选文件夹")
        }
    }

    private fun pruneBackups(folder: String) {
        val root = Uri.parse(folder)
        val resolver = app.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getTreeDocumentId(root))
        val ids = HashMap<String, String>()
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                ids[name] = id
            }
        }
        Backup.staleBackups(ids.keys.toList(), VaultLimits.BACKUP_KEEP_COUNT).forEach { name ->
            val id = ids[name] ?: return@forEach
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(root, id)) }
        }
    }

    fun exportJson(uri: Uri) = exportToUri(
        uri = uri,
        errorPrefix = "导出失败",
        errorSuffix = "。目标文件可能不完整，请重新导出。"
    ) { rows ->
        val plainNotes = db.notes().all().filter { !it.secret }
        Backup.encode(rows, plainNotes) to "已导出 ${rows.size} 条收藏和 ${plainNotes.size} 条普通笔记。备份为未加密 JSON，请妥善保管。"
    }

    fun exportHtml(uri: Uri) = exportToUri(uri, errorPrefix = "导出 HTML 失败") { rows ->
        Backup.encodeHtml(rows) to "已导出 ${rows.size} 条 HTML 书签，支持导入 Chrome/Safari/Edge。"
    }

    fun exportMarkdown(uri: Uri) = exportToUri(uri, errorPrefix = "导出 Markdown 失败") { rows ->
        Backup.encodeMarkdown(rows) to "已导出 ${rows.size} 条 Markdown 知识合辑，支持导入 Obsidian/Notion。"
    }

    fun exportPortalHtml(uri: Uri) = exportToUri(uri, errorPrefix = "导出导航网页失败") { rows ->
        Backup.encodePortalHtml(rows) to "已导出独立导航网页（${rows.size} 条），内置即时检索与标签，可直接在浏览器中打开。"
    }

    fun exportFullArchive(uri: Uri) = exportToUri(
        uri = uri,
        errorPrefix = "完整归档导出失败",
        errorSuffix = "。目标文件可能不完整，请重新导出。"
    ) { rows ->
        val plainNotes = db.notes().all().filter { !it.secret }
        val snapCount = rows.count { Snapshots.has(app, it.id) }
        val aiCount = rows.count { runCatching { AnalysisStore.read(app, "b-${it.id}") }.getOrNull() != null }
        val bytes = ArchiveBackup.encode(app, rows, plainNotes)
        bytes to "已导出完整归档（${rows.size} 条收藏、${plainNotes.size} 条普通笔记、$snapCount 篇离线正文、$aiCount 份 AI 记录）。"
    }

    fun exportEncrypted(uri: Uri, password: CharArray) {
        val launched = runner.launch(
            errorPrefix = "加密导出失败",
            onBusy = {
                password.fill('\u0000')
                fail("有操作进行中，请稍后重新导出")
            },
            onFinally = { password.fill('\u0000') }
        ) {
            val summary = withContext(Dispatchers.IO) {
                requireContentScheme(uri)
                val rows = dao.all()
                val noteRows = db.notes().all()
                val master = masterForBackup(password)
                val bytes = SecureBackup.encrypt(rows, noteRows, master, password)
                writeUriBytes(uri, bytes)
                "${noteRows.count { it.secret }} 条私密笔记" to rows.size
            }
            markBackedUp()
            toast("已导出 ${summary.second} 条收藏与 ${summary.first}（加密）")
        }
        if (!launched) password.fill('\u0000')
    }

    private fun exportToUri(
        uri: Uri,
        errorPrefix: String,
        errorSuffix: String = "",
        encode: suspend (List<Bookmark>) -> Pair<ByteArray, String>
    ) {
        runner.launch(
            errorPrefix = errorPrefix,
            errorSuffix = errorSuffix,
            onBusy = { fail("有操作进行中，请稍后重新导出") }
        ) {
            val message = withContext(Dispatchers.IO) {
                requireContentScheme(uri)
                val rows = dao.all()
                val (bytes, summary) = encode(rows)
                writeUriBytes(uri, bytes)
                summary
            }
            markBackedUp()
            toast(message)
        }
    }

    private fun requireContentScheme(uri: Uri) {
        require(uri.scheme == "content") { "请选择系统文件选择器中的文件" }
    }

    private fun writeUriBytes(uri: Uri, bytes: ByteArray) {
        app.contentResolver.openOutputStream(uri, "wt")?.use {
            it.write(bytes)
            it.flush()
        } ?: error("无法写入文件")
    }

    private fun clearPreviewFilesAsync() {
        scope.launch(Dispatchers.IO) {
            previewFile.delete()
            securePreviewFile.delete()
        }
    }

    private fun restoreImport() {
        runner.launch(errorPrefix = "") {
            try {
                preview = withContext(Dispatchers.IO) {
                    val raw = previewFile.inputStream().use(ArchiveBackup::read)
                    if (ArchiveBackup.isZipArchive(raw)) {
                        val archive = ArchiveBackup.decode(raw)
                        pendingArchive = archive
                        buildPreview(archive.contents, archive.snapshots.size, archive.bookmarkAnalyses.size)
                    } else {
                        pendingArchive = null
                        val contents = Backup.decodeContents(raw)
                        buildPreview(contents)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                savedState.importPreviewActive = false
                pendingArchive = null
                withContext(Dispatchers.IO) {
                    previewFile.delete()
                    securePreviewFile.delete()
                }
                fail("导入预览已失效，请重新选择备份文件")
            }
        }
    }

    fun prepareImport(uri: Uri) {
        runner.launch(errorPrefix = "备份读取失败，没有导入任何数据") {
            val result = withContext(Dispatchers.IO) {
                requireContentScheme(uri)
                val bytes = app.contentResolver.openInputStream(uri)?.use(ArchiveBackup::read)
                    ?: error("无法读取文件")
                if (ArchiveBackup.isZipArchive(bytes)) {
                    val archive = ArchiveBackup.decode(bytes)
                    pendingArchive = archive
                    previewFile.writeBytes(bytes)
                    securePreviewFile.delete()
                    buildPreview(archive.contents, archive.snapshots.size, archive.bookmarkAnalyses.size)
                } else {
                    require(bytes.size <= Backup.MAX_BYTES) { "备份超过 10 MB 上限" }
                    val contents = Backup.decodeContents(bytes)
                    pendingArchive = null
                    previewFile.writeBytes(bytes)
                    securePreviewFile.delete()
                    buildPreview(contents)
                }
            }
            savedState.importPreviewActive = true
            preview = result
        }
    }

    fun prepareEncryptedImport(uri: Uri, password: CharArray) {
        val launched = runner.launch(
            errorPrefix = "加密备份读取失败，没有导入任何数据",
            onBusy = { password.fill('\u0000') },
            onFinally = { password.fill('\u0000') }
        ) {
            val result = withContext(Dispatchers.IO) {
                requireContentScheme(uri)
                val bytes = app.contentResolver.openInputStream(uri)?.use(SecureBackup::read)
                    ?: error("无法读取文件")
                val contents = SecureBackup.decrypt(bytes, password)
                pendingArchive = null
                securePreviewFile.writeBytes(bytes)
                buildPreview(contents)
            }
            preview = result
            toast(
                if (result.notes.isEmpty()) "加密备份已解锁，请确认导入"
                else "加密备份已解锁：含 ${result.notes.size} 条笔记，其中 ${result.secretNotes} 条私密"
            )
        }
        if (!launched) password.fill('\u0000')
    }

    fun cancelImport() {
        if (runner.busy) return
        preview = null
        pendingArchive = null
        savedState.importPreviewActive = false
        clearPreviewFilesAsync()
    }

    fun confirmImport() {
        val data = preview ?: return
        val archive = pendingArchive
        runner.launch(errorPrefix = "导入失败，事务已回滚，没有部分写入") {
            val result = Backup.mergeAll(db, data.items, data.notes, data.master)
            val extras = if (archive != null) {
                withContext(Dispatchers.IO) { ArchiveBackup.restoreExtras(app, db, archive) }
            } else null
            onAfterImport()
            preview = null
            pendingArchive = null
            savedState.importPreviewActive = false
            withContext(Dispatchers.IO) {
                previewFile.delete()
                securePreviewFile.delete()
            }
            toast(
                buildString {
                    append("导入完成：新增 ${result.bookmarks.added} 条收藏，跳过 ${result.bookmarks.skipped} 条重复。原有数据未被覆盖。")
                    if (data.notes.isNotEmpty()) append(" 笔记新增 ${result.notes.added} 条，跳过 ${result.notes.skipped} 条已有内容。")
                    if (extras != null && (extras.snapshotsRestored > 0 || extras.analysesRestored > 0)) {
                        append(" 恢复 ${extras.snapshotsRestored} 篇离线正文、${extras.analysesRestored} 份 AI 记录。")
                    }
                    if (result.notes.masterAdopted) append(" 已启用这份备份里的主密码。")
                }
            )
        }
    }

    private suspend fun buildPreview(contents: Contents, snapshotCount: Int = 0, analysisCount: Int = 0): ImportPreview =
        ImportPreview(
            items = contents.bookmarks,
            added = Backup.countNew(contents.bookmarks, dao.allIncludingDeleted()),
            notes = contents.notes,
            master = contents.master,
            snapshotCount = snapshotCount,
            analysisCount = analysisCount
        )
}
