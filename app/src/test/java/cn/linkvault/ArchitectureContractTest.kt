package cn.linkvault

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 机器可执行架构门禁（Enforceable Architecture Contracts）。
 *
 * 在每次单测执行时静态扫描主源码树与资源清单，强制保证：
 * 1. 全部主源码归属 `core`、`domain`、`data`、`state`、`ui` 五层物理目录，无未分类根文件；
 * 2. 五层遵循严格单向依赖 DAG（`ui -> state -> data -> domain -> core`），下层零反向引用上层声明；
 * 3. 各层框架依赖纯净（`core`/`domain` 纯 JVM，`data` 零 Compose，`state` 仅限 `compose.runtime`）；
 * 4. UI 层不绕过 `state/` 直接操作数据库、偏好、网络、快照、备份、自更新或系统剪贴板解析服务；
 * 5. 密码学、摘要、网络传输、偏好与会话状态键值具备唯一权威实现（Single Source of Truth）；
 * 6. Manifest 权限、`allowBackup="false"`、`FileProvider` 最小暴露路径与 Room v1..v5 Schema 契约不被破坏。
 */
class ArchitectureContractTest {

    private data class SourceUnit(
        val layer: String,
        val relativePath: String,
        val raw: String,
        val codeOnly: String,
        val imports: List<String>,
        val topLevelTypes: Set<String>,
        val topLevelCallables: Set<String>,
        val topLevelProperties: Set<String>
    )

    private val layerOrder = listOf("core", "domain", "data", "state", "ui")

    private fun appDir(): File {
        val direct = File("src/main/AndroidManifest.xml")
        if (direct.isFile) return File(".")
        val nested = File("app/src/main/AndroidManifest.xml")
        if (nested.isFile) return File("app")
        error("无法定位 app 模块目录: user.dir=${System.getProperty("user.dir")}")
    }

    private fun loadSourceUnits(): List<SourceUnit> {
        val root = File(appDir(), "src/main/java/cn/linkvault")
        assertTrue("主源码根目录不存在: $root", root.isDirectory)
        return layerOrder.flatMap { layer ->
            val dir = File(root, layer)
            assertTrue("缺少架构分层目录: $layer", dir.isDirectory)
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .map { file ->
                    val rel = file.relativeTo(root).invariantSeparatorsPath
                    val raw = file.readText()
                    val codeOnly = stripCommentsAndLiterals(raw)
                    val imports = raw.lineSequence()
                        .map { it.trim() }
                        .filter { it.startsWith("import ") }
                        .map { it.removePrefix("import ").trim() }
                        .toList()
                    val (types, callables, props) = extractTopLevelDeclarations(codeOnly)
                    SourceUnit(layer, rel, raw, codeOnly, imports, types, callables, props)
                }
                .toList()
        }
    }

    @Test
    fun physicalDirectoryLayoutFollowsFiveLayerStructure() {
        val root = File(appDir(), "src/main/java/cn/linkvault")
        val children = root.listFiles().orEmpty()
        val looseFiles = children.filter { it.isFile }.map { it.name }.sorted()
        assertEquals("主源码根目录禁止散落未分层文件", emptyList<String>(), looseFiles)

        val actualDirs = children.filter { it.isDirectory }.map { it.name }.toSet()
        assertEquals("主源码必须严格划分为五个分层目录", layerOrder.toSet(), actualDirs)

        val units = loadSourceUnits()
        assertTrue("主源码文件总数异常: ${units.size}", units.size >= 40)
        for (unit in units) {
            val pkgLine = unit.raw.lineSequence().firstOrNull { it.trim().startsWith("package ") }?.trim()
            assertEquals("${unit.relativePath} 包声明必须保持 cn.linkvault", "package cn.linkvault", pkgLine)
        }
    }

    @Test
    fun layersNeverReferenceTypesOrFunctionsDeclaredInHigherLayers() {
        val units = loadSourceUnits()
        val typesByLayer = layerOrder.associateWith { layer ->
            units.filter { it.layer == layer }.flatMap { it.topLevelTypes }.toSet()
        }
        val callablesByLayer = layerOrder.associateWith { layer ->
            units.filter { it.layer == layer }.flatMap { it.topLevelCallables }.toSet()
        }
        val propsByLayer = layerOrder.associateWith { layer ->
            units.filter { it.layer == layer }.flatMap { it.topLevelProperties }.toSet()
        }
        val allTypes = typesByLayer.values.flatten().toSet()
        val typeQualifier = if (allTypes.isEmpty()) "" else """\b(?:${allTypes.joinToString("|") { Regex.escape(it) }})\s*\.\s*|"""

        val violations = mutableListOf<String>()
        for (unit in units) {
            val rank = layerOrder.indexOf(unit.layer)
            val higherLayers = layerOrder.drop(rank + 1)
            for (higher in higherLayers) {
                val forbiddenTypes = typesByLayer.getValue(higher)
                val forbiddenCallables = callablesByLayer.getValue(higher) -
                    layerOrder.take(rank + 1).flatMap { callablesByLayer.getValue(it) }.toSet() -
                    allTypes
                val forbiddenProps = propsByLayer.getValue(higher) -
                    layerOrder.take(rank + 1).flatMap { propsByLayer.getValue(it) }.toSet() -
                    allTypes

                for (symbol in forbiddenTypes) {
                    val pattern = Regex("""(?<![.\w])${Regex.escape(symbol)}\b""")
                    if (pattern.containsMatchIn(unit.codeOnly)) {
                        violations += "${unit.relativePath} (${unit.layer}) 反向依赖上层 $higher 类型/对象 `$symbol`"
                    }
                }
                for (callable in forbiddenCallables) {
                    val pattern = Regex("""(?:$typeQualifier::\s*|(?<![.\w]))${Regex.escape(callable)}\s*\(|::\s*${Regex.escape(callable)}\b""")
                    if (pattern.containsMatchIn(unit.codeOnly)) {
                        violations += "${unit.relativePath} (${unit.layer}) 反向调用上层 $higher 函数 `$callable`"
                    }
                }
                for (prop in forbiddenProps) {
                    val pattern = Regex("""(?:$typeQualifier::\s*|(?<![.\w]))${Regex.escape(prop)}\b""")
                    if (pattern.containsMatchIn(unit.codeOnly)) {
                        violations += "${unit.relativePath} (${unit.layer}) 反向引用上层 $higher 顶层属性 `$prop`"
                    }
                }
            }
        }
        assertEquals("发现违反五层单向依赖 DAG 的反向引用:\n${violations.joinToString("\n")}", emptyList<String>(), violations)
    }

    @Test
    fun frameworkImportsRespectLayerPurity() {
        val units = loadSourceUnits()
        val violations = mutableListOf<String>()

        for (unit in units) {
            for (imp in unit.imports) {
                when (unit.layer) {
                    "core", "domain" -> {
                        val pureJvm = imp.startsWith("java.") || imp.startsWith("javax.crypto.")
                        if (!pureJvm) {
                            violations += "${unit.relativePath} (${unit.layer}) 仅允许纯 JVM 标准库依赖，禁止 import $imp"
                        }
                    }
                    "data" -> {
                        if (imp.startsWith("androidx.compose.")) {
                            violations += "${unit.relativePath} (data) 禁止依赖 Compose 框架: import $imp"
                        }
                    }
                    "state" -> {
                        if (imp.startsWith("androidx.compose.") && !imp.startsWith("androidx.compose.runtime.")) {
                            violations += "${unit.relativePath} (state) 仅允许使用 androidx.compose.runtime 状态原语，禁止 import $imp"
                        }
                    }
                }
            }
            when (unit.layer) {
                "core", "domain" -> {
                    if (Regex("""\b(?:android|androidx|kotlinx|org\.json)\.""").containsMatchIn(unit.codeOnly)) {
                        violations += "${unit.relativePath} (${unit.layer}) 发现全限定名跨层框架引用"
                    }
                }
                "data" -> {
                    if (Regex("""\bandroidx\.compose\.""").containsMatchIn(unit.codeOnly)) {
                        violations += "${unit.relativePath} (data) 发现全限定名 Compose 框架引用"
                    }
                }
                "state" -> {
                    if (Regex("""\bandroidx\.compose\.(?!runtime\b)""").containsMatchIn(unit.codeOnly)) {
                        violations += "${unit.relativePath} (state) 发现非 runtime 的全限定名 Compose UI 引用"
                    }
                }
            }
        }
        assertEquals("发现跨层框架污染:\n${violations.joinToString("\n")}", emptyList<String>(), violations)
    }

    @Test
    fun uiLayerNeverBypassesStateToAccessDataServices() {
        val units = loadSourceUnits().filter { it.layer == "ui" }
        val forbiddenDataServices = listOf(
            "VaultDb", "BookmarkDao", "NoteDao", "VaultDao",
            "Migration1To2", "Migration2To3", "Migration3To4", "Migration4To5",
            "VaultPreferences", "VaultSavedState", "SavedStateHandle",
            "Net", "Snapshots", "AnalysisStore", "Analysis", "AiClient", "Translate",
            "Backup", "SecureBackup", "Updater", "Capture"
        )

        val violations = mutableListOf<String>()
        for (unit in units) {
            for (service in forbiddenDataServices) {
                // 排除 `val Translate = ...` 属性定义与 `Glyph.Translate` 成员访问
                val pattern = Regex("""(?<!val\s)(?<![.\w])${Regex.escape(service)}\b""")
                if (pattern.containsMatchIn(unit.codeOnly)) {
                    violations += "${unit.relativePath} 绕过 state/ 直接访问数据服务 `$service`"
                }
            }
        }
        assertEquals("UI 层禁止直接触碰持久化/网络/剪贴板解析服务:\n${violations.joinToString("\n")}", emptyList<String>(), violations)
    }

    @Test
    fun singleSourceOfTruthPrimitivesLiveInCanonicalFilesOnly() {
        val units = loadSourceUnits()

        fun filesContainingRaw(needle: String): Set<String> =
            units.filter { it.raw.contains(needle) }.map { it.relativePath }.toSet()

        fun filesMatchingCode(regex: Regex): Set<String> =
            units.filter { regex.containsMatchIn(it.codeOnly) }.map { it.relativePath }.toSet()

        assertEquals(
            "getSharedPreferences 只能出现在 data/VaultPreferences.kt",
            setOf("data/VaultPreferences.kt"),
            filesMatchingCode(Regex("""\bgetSharedPreferences\s*\("""))
        )
        assertEquals(
            "SavedStateHandle 类型引用只能出现在 VaultSavedState 与 ViewModel/NotesController 构造入口",
            setOf("data/VaultSavedState.kt", "state/NotesController.kt", "state/VaultViewModel.kt"),
            filesMatchingCode(Regex("""\bSavedStateHandle\b"""))
        )
        for (unit in units.filter { it.relativePath != "data/VaultSavedState.kt" && it.codeOnly.contains("SavedStateHandle") }) {
            val handleNames = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*:\s*SavedStateHandle\b""")
                .findAll(unit.codeOnly)
                .map { it.groupValues[1] }
                .toSet()
            for (name in handleNames) {
                assertFalse(
                    "${unit.relativePath} 严禁直接读写 SavedStateHandle 参数 `$name`（必须委托 VaultSavedState）",
                    Regex("""\b${Regex.escape(name)}\s*(?:\[|\.)""").containsMatchIn(unit.codeOnly)
                )
            }
        }
        assertEquals(
            "HttpURLConnection 只能出现在 data/Net.kt",
            setOf("data/Net.kt"),
            filesMatchingCode(Regex("""\bHttpURLConnection\b|\.openConnection\s*\("""))
        )
        assertEquals(
            "PBKDF2WithHmacSHA256 只能出现在 core/VaultCrypto.kt",
            setOf("core/VaultCrypto.kt"),
            filesContainingRaw("PBKDF2WithHmacSHA256")
        )
        assertEquals(
            "AES/GCM/NoPadding 只能出现在 core/VaultCrypto.kt",
            setOf("core/VaultCrypto.kt"),
            filesContainingRaw("AES/GCM/NoPadding")
        )
        assertEquals(
            "MessageDigest.getInstance 只能出现在 core/Hashes.kt",
            setOf("core/Hashes.kt"),
            filesMatchingCode(Regex("""\bMessageDigest\.getInstance\s*\("""))
        )
        assertEquals(
            "主源码禁止使用非线程安全的 SimpleDateFormat",
            emptySet<String>(),
            filesMatchingCode(Regex("""\bSimpleDateFormat\b"""))
        )
    }

    @Test
    fun manifestFileProviderAndRoomSchemasPreserveSecurityAndUpgradeContracts() {
        val app = appDir()
        val manifest = File(app, "src/main/AndroidManifest.xml").readText()
        val permissions = Regex("""<uses-permission\s+android:name="([^"]+)"""")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toSet()
        assertEquals(
            "Manifest 权限集合严禁静默扩张",
            setOf("android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES"),
            permissions
        )
        assertTrue("必须保持 android:allowBackup=\"false\"", manifest.contains("""android:allowBackup="false""""))
        assertTrue("必须保持 android:fullBackupContent=\"false\"", manifest.contains("""android:fullBackupContent="false""""))
        assertTrue("FileProvider 必须保持 android:exported=\"false\"", manifest.contains("""android:exported="false""""))

        val filePaths = File(app, "src/main/res/xml/file_paths.xml").readText()
        val cleanFilePaths = filePaths.replace(Regex("""<!--[\s\S]*?-->"""), "")
        assertTrue(
            "file_paths.xml 必须包含受限的 updates/ 缓存目录",
            cleanFilePaths.contains("""<cache-path name="updates" path="updates/" />""")
        )
        for (forbiddenTag in listOf("root-path", "external-path", "external-files-path", "external-cache-path", "files-path")) {
            assertFalse("file_paths.xml 严禁暴露 $forbiddenTag", cleanFilePaths.contains(forbiddenTag))
        }
        assertFalse("file_paths.xml 严禁暴露根目录 '.'", Regex("""path\s*=\s*"\.?/?"""").containsMatchIn(cleanFilePaths))

        val schemaDir = File(app, "schemas/cn.linkvault.VaultDb")
        for (version in 1..5) {
            val schema = File(schemaDir, "$version.json")
            assertTrue("Room Schema v$version 必须保留以守护历史升级链: $schema", schema.isFile && schema.length() > 100)
        }
    }

    /**
     * 剥离注释与字符串/字符字面量（保留换行与大括号结构），避免注释文案或 UI 文本触发误报。
     */
    private fun stripCommentsAndLiterals(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        val n = src.length
        while (i < n) {
            when {
                src.startsWith("//", i) -> {
                    while (i < n && src[i] != '\n') {
                        out.append(' ')
                        i++
                    }
                }
                src.startsWith("/*", i) -> {
                    out.append("  ")
                    i += 2
                    while (i < n && !src.startsWith("*/", i)) {
                        out.append(if (src[i] == '\n') '\n' else ' ')
                        i++
                    }
                    if (i < n) {
                        out.append("  ")
                        i += 2
                    }
                }
                src.startsWith("\"\"\"", i) -> {
                    out.append("   ")
                    i += 3
                    while (i < n && !src.startsWith("\"\"\"", i)) {
                        out.append(if (src[i] == '\n') '\n' else ' ')
                        i++
                    }
                    if (i < n) {
                        out.append("   ")
                        i += 3
                    }
                }
                src[i] == '"' -> {
                    out.append('"')
                    i++
                    while (i < n && src[i] != '"') {
                        if (src[i] == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else {
                            out.append(if (src[i] == '\n') '\n' else ' ')
                            i++
                        }
                    }
                    if (i < n) {
                        out.append('"')
                        i++
                    }
                }
                src[i] == '\'' -> {
                    out.append('\'')
                    i++
                    while (i < n && src[i] != '\'' && src[i] != '\n') {
                        if (src[i] == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else {
                            out.append(' ')
                            i++
                        }
                    }
                    if (i < n && src[i] == '\'') {
                        out.append('\'')
                        i++
                    }
                }
                else -> {
                    out.append(src[i])
                    i++
                }
            }
        }
        return out.toString()
    }

    /**
     * 在大括号深度为 0 处提取文件顶层类型/对象声明与顶层函数声明。
     */
    private fun extractTopLevelDeclarations(codeOnly: String): Triple<Set<String>, Set<String>, Set<String>> {
        val surface = StringBuilder(codeOnly.length)
        var braceDepth = 0
        var parenDepth = 0
        for (ch in codeOnly) {
            when (ch) {
                '{' -> {
                    if (braceDepth == 0 && parenDepth == 0) surface.append('{') else surface.append(' ')
                    braceDepth++
                }
                '}' -> {
                    braceDepth = (braceDepth - 1).coerceAtLeast(0)
                    if (braceDepth == 0 && parenDepth == 0) surface.append('}') else surface.append(' ')
                }
                '(' -> {
                    if (braceDepth == 0 && parenDepth == 0) surface.append('(') else surface.append(' ')
                    parenDepth++
                }
                ')' -> {
                    parenDepth = (parenDepth - 1).coerceAtLeast(0)
                    if (braceDepth == 0 && parenDepth == 0) surface.append(')') else surface.append(' ')
                }
                '\n' -> surface.append('\n')
                else -> surface.append(if (braceDepth == 0 && parenDepth == 0) ch else ' ')
            }
        }

        val types = linkedSetOf<String>()
        val callables = linkedSetOf<String>()
        val props = linkedSetOf<String>()
        val typeRegex = Regex("""\b(?:class|object|interface|typealias)\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
        val funRegex = Regex("""\bfun\s+(?:<[^>]+>\s*)?(?:[A-Za-z_][A-Za-z0-9_<>?.,\s]*\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
        val propRegex = Regex("""\b(?:const\s+)?(?:val|var)\s+(?:<[^>]+>\s*)?(?:[A-Za-z_][A-Za-z0-9_<>?.,\s]*\.)?([A-Za-z_][A-Za-z0-9_]*)\b""")

        for (line in surface.toString().lineSequence()) {
            if (!line.contains("private ")) {
                for (m in typeRegex.findAll(line)) types += m.groupValues[1]
                for (m in funRegex.findAll(line)) callables += m.groupValues[1]
                for (m in propRegex.findAll(line)) props += m.groupValues[1]
            }
        }
        return Triple(types, callables, props)
    }
}
