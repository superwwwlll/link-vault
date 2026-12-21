@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)
package cn.linkvault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置页（方案 A 去迷宫化整合）：
 * - 取消「抓取」「翻译」「外观」这类只有一两个开关的零碎子页，在首屏清晰分组卡片内原地切换；
 * - 将「回收站」与「主密码」提升到设置首屏直达，保留「AI 接口」「阅读助手」「备份与更新」三个重配置子页。
 */
@Composable
internal fun SettingsPage(
    vm: VaultViewModel,
    onExport: () -> Unit,
    onExportHtml: () -> Unit = {},
    onExportPortalHtml: () -> Unit = {},
    onExportMarkdown: () -> Unit = {},
    onImport: () -> Unit,
    onPickFolder: () -> Unit,
    onSecureExport: (String) -> Unit = {},
    onSecureImport: (String) -> Unit = {},
    onExportFullArchive: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null
) {
    var secureAction by rememberSaveable { mutableStateOf<String?>(null) }
    var securePassword by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableStateOf("") }
    var returnPage by rememberSaveable { mutableStateOf("") }
    var changeMaster by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(vm.settingsTarget) {
        vm.settingsTarget?.let { target ->
            page = if (target in setOf("AI 接口", "阅读助手", "备份与更新")) target else ""
            returnPage = ""
            vm.settingsTarget = null
        }
    }
    val goBack: () -> Unit = { page = returnPage; returnPage = "" }
    BackHandler(enabled = page.isNotEmpty() && secureAction == null && !changeMaster) { goBack() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (page.isEmpty()) {
            FlomoTopBar(
                title = "设置",
                onOpenDrawer = onOpenDrawer,
                trailing = {
                    Text(
                        "当前 ${vm.installedVersionName}",
                        Modifier.padding(end = 12.dp),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            )
        } else {
            PageToolbar(page, goBack)
        }

        key(page) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = FeedMaxWidth)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                if (page.isEmpty()) {
                    val provider = AiProviders.presets.firstOrNull { it.id == vm.aiProvider } ?: AiProviders.presets.last()

                    // 分组 1：显示与列表视图（原地切换，不再跳进二级页）
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("外观与列表")
                        SettingsGroup {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("主题模式", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (value, label) ->
                                        UnderlineTabItem(
                                            label = label,
                                            selected = vm.theme == value || (value == "system" && vm.theme !in setOf("light", "dark")),
                                            onClick = { vm.theme(value) },
                                            contentPadding = PaddingValues(horizontal = 10.dp)
                                        )
                                    }
                                }
                                SettingsDivider(startPadding = 0.dp)
                                Text("书架密度", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    UnderlineTabItem(
                                        label = "紧凑",
                                        selected = vm.compactCollection,
                                        onClick = { vm.compactCollection(true) },
                                        contentPadding = PaddingValues(horizontal = 12.dp)
                                    )
                                    UnderlineTabItem(
                                        label = "舒适",
                                        selected = !vm.compactCollection,
                                        onClick = { vm.compactCollection(false) },
                                        contentPadding = PaddingValues(horizontal = 12.dp)
                                    )
                                }
                            }
                        }
                    }

                    // 分组 2：联网抓取与 AI 阅读（单开关项原地拨动，复杂配置进子页）
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("联网抓取与 AI 阅读")
                        SettingsGroup {
                            Column {
                                SwitchRow(
                                    Glyph.Cloud,
                                    "页面信息抓取",
                                    if (vm.fetchEnabled) "已开启 · 保存后可补齐标题与快照" else "未开启 · 默认纯离线运行",
                                    vm.fetchEnabled,
                                    !vm.busy
                                ) { vm.fetchEnabled(it) }
                                SettingsDivider()
                                SettingRow(Glyph.Sort, "按内容整理标题", "清理网页后缀与冗余前缀", !vm.busy, vm::tidyTitles)
                                SettingsDivider()
                                SwitchRow(
                                    Glyph.Translate,
                                    "启用翻译",
                                    "${settingsTranslationStatus(vm.aiEnabled, vm.canTranslate)} · 发送正文可能计费",
                                    vm.aiEnabled,
                                    !vm.busy
                                ) { vm.aiEnabled(it) }
                                SettingsDivider()
                                SettingsValueRow(
                                    Glyph.LinkChain,
                                    "AI 接口",
                                    "${provider.name} · ${settingsAiStatus(vm.aiTesting, vm.aiVerified, vm.aiKey.isNotBlank())}"
                                ) { page = "AI 接口" }
                                SettingsDivider()
                                SettingsValueRow(
                                    Glyph.Note,
                                    "阅读助手",
                                    if (vm.analysis.auto) "自动分析已开启" else "自动分析未开启"
                                ) { page = "阅读助手" }
                            }
                        }
                    }

                    // 分组 3：云中转同步（同步至 BeanSentinel，1.8.0 扁平风格）
                    RelaySyncSettingsSection(vm)

                    // 分组 4：数据安全、回收站与备份（回收站与主密码首屏一秒直达）
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("安全、回收站与备份")
                        SettingsGroup {
                            Column {
                                SettingRow(
                                    Glyph.Delete,
                                    "回收站",
                                    if (vm.trashItems.isEmpty()) "空 · 删除后保留 30 天" else "${vm.trashItems.size} 条可恢复",
                                    !vm.busy,
                                    vm::openTrash
                                )
                                SettingsDivider()
                                SettingRow(
                                    Glyph.Shield,
                                    if (vm.notes.hasMaster) "修改主密码" else "设置主密码",
                                    if (vm.notes.hasMaster) "${vm.notes.secretTotal} 条私密笔记 · 忘记无法找回" else "为私密笔记与加密备份设定口令",
                                    !vm.notes.busy
                                ) { if (vm.notes.hasMaster) changeMaster = true else vm.notes.requireKey() }
                                SettingsDivider()
                                SettingsValueRow(
                                    Glyph.Archive,
                                    "备份与更新",
                                    "导出导入 / 加密备份 · 当前 ${vm.installedVersionName}"
                                ) { page = "备份与更新" }
                            }
                        }
                    }
                    if (changeMaster) ChangeMasterDialog(vm, onDismiss = { changeMaster = false })
                }

                if (page == "AI 接口") AiConnectionSettings(vm)
                if (page == "阅读助手") AnalysisSettings(vm)

                if (page == "备份与更新") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionLabel("应用更新", trailing = if (vm.updateChecking) "检查中…" else "")
                        SettingsGroup {
                            Column {
                                SettingRow(
                                    Glyph.Cloud,
                                    "检查更新",
                                    "当前 ${vm.installedVersionName}（build ${vm.installedVersionCode}）",
                                    !vm.busy && !vm.updateChecking,
                                    { vm.checkUpdate(true) }
                                )
                                SettingsDivider()
                                SwitchRow(Glyph.Check, "启动时自动检查", "", vm.autoCheckUpdates, true) { vm.autoCheckUpdates(it) }
                            }
                        }

                        val ready = vm.downloadedFile()
                        val info = vm.available
                        val allowed = vm.canInstallNow()
                        when {
                            ready != null -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("新版本已下载并通过校验", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                Text("${info?.versionName ?: ""} · ${size(ready.length())}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = { vm.installDownloaded() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("立即安装") }
                                TextButton(onClick = { vm.openDownloadInBrowser() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("用浏览器安装") }
                                if (!allowed) TextButton(onClick = { vm.openInstallPermission() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("开启应用安装权限") }
                            }
                            info != null -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("发现新版本 ${info.versionName}", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                Text("${size(info.size)} · ${info.releasedAt}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (vm.updateDownloading) {
                                    LinearProgressIndicator(progress = { vm.updateProgress }, modifier = Modifier.fillMaxWidth())
                                    Text(downloadLabel(vm), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    TextButton(onClick = { vm.downloadUpdate() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("下载并安装") }
                                    TextButton(onClick = { vm.openDownloadInBrowser() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("用浏览器") }
                                    if (!allowed) TextButton(onClick = { vm.openInstallPermission() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("开启应用安装权限") }
                                }
                            }
                        }

                        vm.updateError?.let { text ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { vm.clearUpdateError() }, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("关闭") }
                            }
                        }

                        SectionLabel("本地与加密备份")
                        SettingsGroup {
                            Column {
                                SettingRow(Glyph.Shield, "加密导出", "包含私密笔记与主密码", !vm.busy) { secureAction = "export" }
                                SettingsDivider()
                                SettingRow(Glyph.Shield, "导入加密备份", "恢复 .lvault 加密文件", !vm.busy) { secureAction = "import" }
                                SettingsDivider()
                                SettingRow(Glyph.Archive, "导出完整归档（含正文与 AI）", "ZIP 归档，换机可无损恢复离线正文与 AI 记录", !vm.busy && !vm.readFailed && !vm.loading, onExportFullArchive)
                                SettingsDivider()
                                SettingRow(Glyph.Export, "导出收藏", "${vm.items.size} 条（明文 JSON）", !vm.busy && !vm.readFailed && !vm.loading, onExport)
                                SettingsDivider()
                                SettingRow(Glyph.Import, "导入备份", "支持 JSON、HTML 书签与完整 ZIP 归档", !vm.busy, onImport)
                                SettingsDivider()
                                SettingRow(Glyph.LinkChain, "导出 HTML 书签", "", !vm.busy && !vm.readFailed && !vm.loading, onExportHtml)
                                SettingsDivider()
                                SettingRow(Glyph.Globe, "导出独立导航网页", "", !vm.busy && !vm.readFailed && !vm.loading, onExportPortalHtml)
                                SettingsDivider()
                                SettingRow(Glyph.Markdown, "导出 Markdown 合辑", "", !vm.busy && !vm.readFailed && !vm.loading, onExportMarkdown)
                                SettingsDivider()
                                SettingRow(Glyph.Archive, "备份文件夹", if (vm.backupFolder.isEmpty()) "" else "已设置", !vm.busy, onPickFolder)
                                if (vm.backupFolder.isNotEmpty()) {
                                    SettingsDivider()
                                    SettingRow(Glyph.Check, "立即备份到文件夹", "", !vm.busy, vm::backupNow)
                                }
                                SettingsDivider()
                                SettingRow(Glyph.Delete, "回收站", "", !vm.busy, vm::openTrash)
                                SettingsDivider()
                                SettingRow(
                                    Glyph.Shield,
                                    if (vm.notes.hasMaster) "修改主密码" else "设置主密码",
                                    "忘记无法找回",
                                    !vm.notes.busy
                                ) { if (vm.notes.hasMaster) changeMaster = true else vm.notes.requireKey() }
                            }
                        }
                        if (changeMaster) ChangeMasterDialog(vm, onDismiss = { changeMaster = false })
                        if (vm.lastBackupAt > 0L) {
                            Text("上次备份：${Stamp.ago(vm.lastBackupAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        SectionLabel("关于链藏")
                        Text(vm.versionLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    secureAction?.let { action ->
        AlertDialog(
            onDismissRequest = { if (!vm.busy) { secureAction = null; securePassword = "" } },
            icon = { Icon(Glyph.Shield, null) },
            title = { Text(if (action == "export") "设置加密备份密码" else "输入加密备份密码") },
            text = {
                TextField(
                    value = securePassword,
                    onValueChange = { securePassword = it.take(128) },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !vm.busy,
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = if (securePassword.isNotEmpty() && securePassword.length < NoteCrypto.MIN_PASSWORD) {
                        { Text("至少 ${NoteCrypto.MIN_PASSWORD} 位") }
                    } else null,
                    shape = RoundedCornerShape(10.dp),
                    colors = quietFillColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !vm.busy && securePassword.length >= NoteCrypto.MIN_PASSWORD,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    onClick = {
                        val password = securePassword
                        secureAction = null
                        securePassword = ""
                        if (action == "export") onSecureExport(password) else onSecureImport(password)
                    }
                ) { Text(if (action == "export") "选择保存位置" else "选择备份文件") }
            },
            dismissButton = { TextButton(onClick = { secureAction = null; securePassword = "" }, enabled = !vm.busy) { Text("取消") } }
        )
    }
}

internal fun settingsThemeLabel(theme: String): String = when (theme) {
    "light" -> "浅色"
    "dark" -> "深色"
    else -> "跟随系统"
}

internal fun settingsAiStatus(testing: Boolean, verified: Boolean, hasKey: Boolean): String = when {
    testing -> "验证中…"
    verified -> "已验证"
    !hasKey -> "未设密钥"
    else -> "待验证"
}

internal fun settingsTranslationStatus(enabled: Boolean, configured: Boolean): String = when {
    !enabled -> "未开启"
    configured -> "已开启"
    else -> "已开启 · 待配置"
}

@Composable
private fun RelaySyncSettingsSection(vm: VaultViewModel) {
    val relay = vm.relay
    var showToken by rememberSaveable { mutableStateOf(false) }
    val busy = relay.syncing || relay.testing
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(
            "云中转同步（同步至 BeanSentinel）",
            trailing = if (relay.syncing) "同步中…" else if (relay.pendingCount > 0) "待补发 ${relay.pendingCount}" else ""
        )
        SettingsGroup {
            Column {
                SwitchRow(
                    Glyph.Cloud,
                    "开启云中转同步",
                    if (relay.enabled) "已开启 · 自动单向推送网页书签" else "未开启 · 仅本机离线保存",
                    relay.enabled,
                    !busy
                ) { relay.updateEnabled(it) }
                SettingsDivider(startPadding = 0.dp)
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = relay.baseUrl,
                        onValueChange = relay::updateBaseUrl,
                        label = { Text("中转地址（https://）") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = quietFillColors()
                    )
                    TextField(
                        value = relay.token,
                        onValueChange = relay::updateToken,
                        label = { Text("同步密钥") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        shape = RoundedCornerShape(10.dp),
                        colors = quietFillColors(),
                        trailingIcon = {
                            TextButton(
                                onClick = { showToken = !showToken },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(if (showToken) "隐藏" else "显示")
                            }
                        }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = relay::testConnection,
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (relay.testing) "测试中…" else "测试连接")
                        }
                        TextButton(
                            onClick = relay::syncNow,
                            enabled = !busy && relay.ready,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (relay.syncing) "同步中…" else "立即同步")
                        }
                        TextButton(
                            onClick = relay::syncAllExisting,
                            enabled = !busy && relay.ready && vm.items.isNotEmpty(),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("同步现有全部书签")
                        }
                    }
                    Text(
                        "上次同步：${Stamp.syncAgo(relay.lastSyncAt)} · 待补发 ${relay.pendingCount} 条",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (relay.testResult.isNotEmpty()) {
                        Text(
                            relay.testResult,
                            fontSize = 12.sp,
                            color = if (relay.testResult.startsWith("连接正常")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                    if (relay.lastError.isNotEmpty()) {
                        Text(
                            "最近失败：${relay.lastError}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        "仅同步非删除网页书签，私密笔记与随手记绝不上传；密钥不写入备份。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun SettingsDivider(startPadding: androidx.compose.ui.unit.Dp = 44.dp) {
    HorizontalDivider(Modifier.padding(start = startPadding), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun SettingsValueRow(icon: ImageVector, title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(value, fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Glyph.Next, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun size(bytes: Long): String = when {
    bytes >= 1048576L -> "%.1f MB".format(bytes / 1048576.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun downloadLabel(vm: VaultViewModel): String {
    val parts = mutableListOf<String>()
    parts += if (vm.updateTotal > 0L) "已下载 ${size(vm.updateBytes)} / ${size(vm.updateTotal)}"
    else "已下载 ${size(vm.updateBytes)}"
    if (vm.updateSpeed > 0L) parts += "${vm.updateSpeed / 1024} KB/s"
    parts += "${(vm.updateProgress * 100).toInt()}%"
    return parts.joinToString(" · ")
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Glyph.Next, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}
