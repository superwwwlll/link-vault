package cn.linkvault

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

internal data class FullArchive(
    val contents: Contents,
    val canonicalByOldId: Map<Long, String>,
    val snapshots: Map<Long, String>,
    val translations: Map<Long, String>,
    val bookmarkAnalyses: Map<Long, String>
)

internal data class ArchiveRestoreStats(
    val snapshotsRestored: Int,
    val translationsRestored: Int,
    val analysesRestored: Int
)

/**
 * 完整归档备份（ZIP）：打包书签与普通笔记 + 离线正文快照 + 译文 + AI 总结/对话。
 *
 * - 换机后按书签 `canonical` 链接重新绑定到新库 ID，保证离线正文与 AI 记录无损迁回；
 * - 解压严格限制总字节数与安全路径，防止 zip-slip 或内存溢出；
 * - 私密笔记密文仍仅走 `.lvault` 加密备份，不写入明文归档包。
 */
internal object ArchiveBackup {
    const val MAX_ARCHIVE_BYTES = 64 * 1024 * 1024
    private const val MAX_ENTRIES = 10_000
    private val snapshotEntry = Regex("""^snapshots/([1-9][0-9]*)\.txt$""")
    private val translationEntry = Regex("""^snapshots/([1-9][0-9]*)\.zh\.txt$""")
    private val bookmarkAnalysisEntry = Regex("""^analysis/b-([1-9][0-9]*)\.json$""")

    fun isZipArchive(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

    fun read(input: InputStream): ByteArray = Streams.readAtMost(input, MAX_ARCHIVE_BYTES)

    fun encode(context: Context, bookmarks: List<Bookmark>, plainNotes: List<Note>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun putBytes(name: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
            putBytes("backup.json", Backup.encode(bookmarks, plainNotes))
            val manifest = JSONArray()
            bookmarks.forEach { item ->
                manifest.put(JSONObject().put("id", item.id).put("canonical", item.canonical))
                Snapshots.get(context, item.id)?.let { putBytes("snapshots/${item.id}.txt", it.toByteArray(Charsets.UTF_8)) }
                Snapshots.getTranslation(context, item.id)?.let { putBytes("snapshots/${item.id}.zh.txt", it.toByteArray(Charsets.UTF_8)) }
                runCatching { AnalysisStore.read(context, "b-${item.id}") }.getOrNull()?.let { record ->
                    putBytes("analysis/b-${item.id}.json", AnalysisStore.encode(record).toByteArray(Charsets.UTF_8))
                }
            }
            putBytes("manifest.json", JSONObject().put("version", 1).put("bookmarks", manifest).toString().toByteArray(Charsets.UTF_8))
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): FullArchive {
        require(isZipArchive(bytes)) { "文件不是有效的完整归档 ZIP 包" }
        var backupBytes: ByteArray? = null
        val canonicalByOldId = HashMap<Long, String>()
        val snapshots = HashMap<Long, String>()
        val translations = HashMap<Long, String>()
        val bookmarkAnalyses = HashMap<Long, String>()
        var totalUncompressed = 0L
        var count = 0

        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= MAX_ENTRIES) { "归档包内文件数量超出安全上限" }
                val name = entry.name.replace('\\', '/')
                require(!name.startsWith("/") && !name.contains("..")) { "归档包包含非法路径：$name" }
                if (!entry.isDirectory) {
                    val remaining = (MAX_ARCHIVE_BYTES - totalUncompressed).coerceAtLeast(1L).toInt()
                    val data = Streams.readAtMost(zip, remaining)
                    totalUncompressed += data.size
                    require(totalUncompressed <= MAX_ARCHIVE_BYTES) { "归档包解压体积超出安全上限" }
                    when {
                        name == "backup.json" -> backupBytes = data
                        name == "manifest.json" -> {
                            val root = JSONObject(String(data, Charsets.UTF_8))
                            val arr = root.optJSONArray("bookmarks")
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val obj = arr.optJSONObject(i) ?: continue
                                    val oldId = obj.optLong("id", 0L)
                                    val canonical = obj.optString("canonical").trim()
                                    if (oldId > 0L && canonical.isNotEmpty()) canonicalByOldId[oldId] = canonical
                                }
                            }
                        }
                        snapshotEntry.matches(name) -> {
                            val id = snapshotEntry.matchEntire(name)!!.groupValues[1].toLong()
                            snapshots[id] = String(data, Charsets.UTF_8)
                        }
                        translationEntry.matches(name) -> {
                            val id = translationEntry.matchEntire(name)!!.groupValues[1].toLong()
                            translations[id] = String(data, Charsets.UTF_8)
                        }
                        bookmarkAnalysisEntry.matches(name) -> {
                            val id = bookmarkAnalysisEntry.matchEntire(name)!!.groupValues[1].toLong()
                            val raw = String(data, Charsets.UTF_8)
                            // 解包时即校验 JSON 结构，阻断损坏记录写入本机。
                            AnalysisStore.decode(raw)
                            bookmarkAnalyses[id] = raw
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        val main = backupBytes ?: error("归档包缺少 backup.json")
        return FullArchive(
            contents = Backup.decodeContents(main),
            canonicalByOldId = canonicalByOldId,
            snapshots = snapshots,
            translations = translations,
            bookmarkAnalyses = bookmarkAnalyses
        )
    }

    suspend fun restoreExtras(context: Context, db: VaultDb, archive: FullArchive): ArchiveRestoreStats {
        var snapCount = 0
        var transCount = 0
        var aiCount = 0
        val dao = db.bookmarks()
        val idMap = HashMap<Long, Long>()
        for ((oldId, canonical) in archive.canonicalByOldId) {
            dao.byKey(canonical)?.id?.let { idMap[oldId] = it }
        }
        for ((oldId, text) in archive.snapshots) {
            val newId = idMap[oldId] ?: continue
            if (!Snapshots.has(context, newId) && text.isNotBlank()) {
                Snapshots.save(context, newId, text)
                FullTextIndex.invalidate(newId)
                snapCount++
            }
        }
        for ((oldId, text) in archive.translations) {
            val newId = idMap[oldId] ?: continue
            if (Snapshots.getTranslation(context, newId).isNullOrBlank() && text.isNotBlank()) {
                Snapshots.saveTranslation(context, newId, text)
                FullTextIndex.invalidate(newId)
                transCount++
            }
        }
        for ((oldId, raw) in archive.bookmarkAnalyses) {
            val newId = idMap[oldId] ?: continue
            val key = "b-$newId"
            if (runCatching { AnalysisStore.read(context, key) }.getOrNull() == null) {
                AnalysisStore.save(context, key, AnalysisStore.decode(raw))
                FullTextIndex.invalidate(newId)
                aiCount++
            }
        }
        return ArchiveRestoreStats(snapCount, transCount, aiCount)
    }
}
