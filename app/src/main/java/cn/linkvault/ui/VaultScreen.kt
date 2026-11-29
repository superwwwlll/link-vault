@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package cn.linkvault

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun VaultScreen(vm: VaultViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val isDark = resolveDarkTheme(vm.theme, isSystemInDarkTheme())
    var deleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var cancelConfirm by rememberSaveable { mutableStateOf(false) }
    var noteCancelConfirm by rememberSaveable { mutableStateOf(false) }
    var pendingBackupPassword by remember { mutableStateOf<CharArray?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            pendingBackupPassword?.fill('\u0000')
            pendingBackupPassword = null
        }
    }
    fun consumeBackupPassword(): CharArray? = pendingBackupPassword.also { pendingBackupPassword = null }
    val d = vm.draft
    val nd = vm.notes.draft
    val conversationKey = vm.analysisConversationKey
    val editing = d != null || nd != null
    val detail = vm.items.firstOrNull { it.id == vm.detailId }
    val collectionListState = rememberLazyListState()
    val notesListState = rememberLazyListState()
    val fabShown = rememberFabShown(collectionListState)
    val notesFabShown = rememberFabShown(notesListState)
    var collectionSelection by remember { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }
    val undo = vm.deletionUndo
    LaunchedEffect(undo?.token) {
        if (undo != null) {
            val result = snackbarHost.showSnackbar("已移入回收站", actionLabel = "撤销", withDismissAction = true, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) vm.undoDeletion(undo)
            else vm.dismissDeletionUndo(undo)
        }
    }
    LaunchedEffect(vm.tab, vm.detailId, editing, conversationKey) {
        if (vm.tab != 0 || vm.detailId != null || editing || conversationKey != null) collectionSelection = false
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::export) }
    val exportHtml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri -> uri?.let(vm::exportHtml) }
    val exportPortalHtml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri -> uri?.let(vm::exportPortalHtml) }
    val exportMarkdown = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri -> uri?.let(vm::exportMarkdown) }
    val exportFullArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(vm::exportFullArchive) }
    val secureExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pwd = consumeBackupPassword()
        if (uri != null && pwd != null) vm.exportEncrypted(uri, pwd) else pwd?.fill('\u0000')
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::prepareImport) }
    val secureImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pwd = consumeBackupPassword()
        if (uri != null && pwd != null) vm.prepareEncryptedImport(uri, pwd) else pwd?.fill('\u0000')
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::setBackupFolder) }

    // 启动时静默查一次更新（受设置开关与 12 小时节流控制，失败不打扰）
    LaunchedEffect(Unit) { vm.checkUpdate(manual = false) }

    fun guarded(onFailure: () -> Unit = {}, action: () -> Unit) {
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            onFailure()
            vm.fail("系统没有可用的文件选择器")
        }
    }
    fun launchExport() = guarded { export.launch("链藏备份-${Stamp.fileNameStamp()}.json") }
    fun launchExportHtml() = guarded { exportHtml.launch("链藏书签-${Stamp.fileNameStamp()}.html") }
    fun launchExportPortalHtml() = guarded { exportPortalHtml.launch("链藏导航页-${Stamp.fileNameStamp()}.html") }
    fun launchExportMarkdown() = guarded { exportMarkdown.launch("链藏知识库-${Stamp.fileNameStamp()}.md") }
    fun launchExportFullArchive() = guarded { exportFullArchive.launch("链藏完整归档-${Stamp.fileNameStamp()}.zip") }
    fun launchImport() = guarded { import.launch(arrayOf("application/json", "text/html", "text/plain", "application/zip", "application/octet-stream")) }
    fun launchSecureExport(password: String) {
        pendingBackupPassword?.fill('\u0000')
        pendingBackupPassword = password.toCharArray()
        guarded(onFailure = { consumeBackupPassword()?.fill('\u0000') }) {
            secureExport.launch("链藏加密备份-${Stamp.fileNameStamp()}.lvault")
        }
    }
    fun launchSecureImport(password: String) {
        pendingBackupPassword?.fill('\u0000')
        pendingBackupPassword = password.toCharArray()
        guarded(onFailure = { consumeBackupPassword()?.fill('\u0000') }) {
            secureImport.launch(arrayOf("application/octet-stream", "application/*", "*/*"))
        }
    }
    fun launchFolder() = guarded { if (vm.backupFolder.isEmpty()) folder.launch(null) else vm.clearBackupFolder() }

    fun openLink(item: Bookmark) {
        if (!Links.valid(item.url)) { vm.fail("链接无效，无法安全打开"); return }
        try {
            val uri = Uri.parse(item.url).normalizeScheme()
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setColorScheme(if (isDark) CustomTabsIntent.COLOR_SCHEME_DARK else CustomTabsIntent.COLOR_SCHEME_LIGHT)
                .setDefaultColorSchemeParams(
                    CustomTabColorSchemeParams.Builder()
                        .setToolbarColor(browserToolbarArgb(isDark))
                        .build()
                )
                .build()
            customTabsIntent.launchUrl(context, uri)
        } catch (_: Exception) {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)) }
            catch (_: ActivityNotFoundException) { vm.fail("没有能打开此链接的应用，请安装浏览器") }
            catch (_: SecurityException) { vm.fail("系统阻止了链接打开") }
        }
    }
    fun share(item: Bookmark) {
        val title = Links.displayTitle(item.url, item.title)
        val body = if (item.title.isBlank()) item.url else "$title\n${item.url}"
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body).putExtra(Intent.EXTRA_SUBJECT, title)
        try { context.startActivity(Intent.createChooser(intent, "分享链接")) }
        catch (_: ActivityNotFoundException) { vm.fail("没有可以分享的应用") }
    }
    fun copyLink(item: Bookmark) { clipboard.setText(AnnotatedString(item.url)); vm.toast("已复制链接") }
    fun copyMarkdown(item: Bookmark) {
        val title = Links.displayTitle(item.url, item.title)
        val text = if (item.notes.isNotBlank()) {
            "[$title](${item.url})\n\n> ${item.notes.replace("\n", "\n> ")}"
        } else {
            "[$title](${item.url})"
        }
        clipboard.setText(AnnotatedString(text))
        vm.toast("已复制 Markdown 链接")
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val drawerAllowed = conversationKey == null && !editing && vm.detailId == null && !vm.trashOpen
    fun openDrawer() { drawerScope.launch { drawerState.open() } }
    fun closeDrawer() { drawerScope.launch { drawerState.close() } }

    BackHandler(enabled = vm.quickCaptureOpen || drawerState.isOpen || conversationKey != null || editing || vm.detailId != null || vm.trashOpen || vm.tab != 0) {
        if (vm.quickCaptureOpen) vm.closeQuickCapture()
        else if (drawerState.isOpen) closeDrawer()
        else if (conversationKey != null) vm.closeAnalysisConversation()
        else if (!vm.busy) {
            if (nd != null) noteCancelConfirm = true
            else if (d != null) cancelConfirm = true
            else if (vm.detailId != null) vm.closeDetail()
            else if (vm.trashOpen) vm.closeTrash()
            else if (vm.tab == 3) vm.closeSettings()
            else vm.tab(0)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerAllowed,
        drawerContent = {
            if (drawerState.currentValue != DrawerValue.Closed || drawerState.targetValue != DrawerValue.Closed) {
                VaultDrawerSheet(
                    vm = vm,
                    isDark = isDark,
                    onClose = ::closeDrawer,
                    onRandom = {
                        closeDrawer()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.randomRead()
                    }
                )
            }
        }
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHost) }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                Column(Modifier.fillMaxSize()) {
                    if (vm.busy || vm.notes.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (vm.pending != null) Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = vm::importPending, enabled = !editing && conversationKey == null && !vm.busy && vm.preview == null) { Text(if (!editing && conversationKey == null) "有一条待收分享 · 点击处理" else "新分享已暂存，当前内容不受影响") }
                    }
                    vm.message?.let { text ->
                        Banner(text, action = { IconButton(onClick = vm::clearMessage, modifier = Modifier.size(48.dp)) { Icon(Glyph.Close, "关闭提示", Modifier.size(15.dp)) } })
                    }
                    if (d == null && vm.detailId == null && vm.tab == 0 && !vm.updateBannerDismissed) {
                        vm.available?.let { info ->
                            Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp)) {
                                        Text("发现新版本 ${info.versionName}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                    TextButton(onClick = { vm.downloadUpdate() }, enabled = !vm.updateDownloading, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text(if (vm.updateDownloading) "${(vm.updateProgress * 100).toInt()}%" else "更新", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    IconButton(onClick = vm::dismissUpdateBanner, modifier = Modifier.size(48.dp)) { Icon(Glyph.Close, "忽略这次更新", Modifier.size(15.dp)) }
                                }
                            }
                        }
                    }
                    if (!editing && vm.detailId == null && (vm.tab == 0 || vm.tab == 1) && !vm.trashOpen) {
                        val url = vm.clipboardCandidate
                        val text = vm.clipboardText
                        if (url != null || text != null) ClipboardSuggestion(
                            url = url,
                            text = text,
                            onSaveUrl = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.quickSaveClipboard()
                            },
                            onSaveNote = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.saveClipboardAsNote()
                            },
                            onDismiss = vm::dismissClipboard
                        )
                    }
                    when {
                        conversationKey != null -> AnalysisConversationPage(vm, conversationKey, vm::closeAnalysisConversation)
                        nd != null && vm.notes.draftLocked -> LockedDraftPage(vm, onBack = { noteCancelConfirm = true })
                        nd != null -> NotesEditorPage(vm, nd, onBack = { noteCancelConfirm = true })
                        d != null -> EditorPage(vm, d, onBack = { cancelConfirm = true })
                        vm.detailId != null -> {
                            if (detail != null) DetailPage(vm, detail, onBack = vm::closeDetail, onEdit = { vm.open(detail) }, onOpen = { openLink(detail) }, onShare = { share(detail) }, onDelete = { deleteId = detail.id }, onCopyMarkdown = { copyMarkdown(detail) })
                            else { PageToolbar("收藏详情", vm::closeDetail); EmptyState(Glyph.Bookmark, if (vm.loading) "正在载入" else "这条收藏已不存在") }
                        }
                        vm.trashOpen -> TrashPage(vm, onBack = vm::closeTrash)
                        vm.tab == 1 -> NotesPage(vm, listState = notesListState, onOpenDrawer = ::openDrawer)
                        vm.tab == 2 -> TagsPage(vm, onOpenDrawer = ::openDrawer)
                        vm.tab == 3 -> SettingsPage(vm, ::launchExport, ::launchExportHtml, ::launchExportPortalHtml, ::launchExportMarkdown, ::launchImport, ::launchFolder, ::launchSecureExport, ::launchSecureImport, ::launchExportFullArchive, onOpenDrawer = ::openDrawer)
                        else -> CollectionPage(
                            vm = vm,
                            onShare = ::share,
                            onDelete = { deleteId = it.id },
                            onCopy = ::copyLink,
                            onCopyMarkdown = ::copyMarkdown,
                            onOpen = ::openLink,
                            listState = collectionListState,
                            onSelectionChange = { collectionSelection = it },
                            onOpenDrawer = ::openDrawer
                        )
                    }
                }

                // 方案 A 底部悬浮录入胶囊（点击弹起 flomo 式单框极速录入，零底栏、单手拇指直达）
                if (drawerAllowed && !vm.quickCaptureOpen) {
                    when {
                        vm.tab == 0 && fabShown && !collectionSelection -> {
                            FlomoCaptureDock(
                                placeholder = "粘贴链接或随手记一笔…",
                                contentDescription = "收藏链接",
                                onPrimaryClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.openQuickCapture()
                                },
                                trailingIcon = Glyph.Note,
                                trailingDescription = "新建笔记",
                                onTrailingClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.notes.create()
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                            )
                        }
                        vm.tab == 1 && notesFabShown -> {
                            FlomoCaptureDock(
                                placeholder = "写一条随手笔记…",
                                contentDescription = "新建笔记",
                                onPrimaryClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.notes.create()
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                            )
                        }
                    }
                }

                if (vm.quickCaptureOpen && drawerAllowed) {
                    QuickCaptureOverlay(
                        vm = vm,
                        onDismiss = vm::closeQuickCapture,
                        onPasteText = { clipboard.getText()?.text.orEmpty() }
                    )
                }
            }
        }
    }

    vm.error?.let { text -> AlertDialog(onDismissRequest = vm::clearError, icon = { Icon(Glyph.Bookmark, null) }, title = { Text("链藏") }, text = { Text(text) }, confirmButton = { TextButton(onClick = vm::clearError) { Text("知道了") } }) }
    deleteId?.let { id -> AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("移入回收站？") }, text = { Text("删除后 30 天内可以从回收站恢复。") }, confirmButton = { TextButton(onClick = { deleteId = null; vm.delete(id) }, enabled = !vm.busy) { Text("移入回收站", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onClick = { deleteId = null }) { Text("保留收藏") } }) }
    if (vm.notes.masterSetupRequired) MasterPasswordDialog(vm, setup = true, onDismiss = vm.notes::dismissKeyPrompt)
    else if (vm.notes.unlockRequired) MasterPasswordDialog(vm, setup = false, onDismiss = vm.notes::dismissKeyPrompt)
    if (noteCancelConfirm) AlertDialog(onDismissRequest = { noteCancelConfirm = false }, title = { Text("放弃这条笔记？") }, text = { Text("这条笔记还没保存，放弃之后内容会丢失。") },
        confirmButton = { TextButton(onClick = { noteCancelConfirm = false; vm.notes.edit(null) }) { Text("放弃编辑") } },
        dismissButton = { TextButton(onClick = { noteCancelConfirm = false }) { Text("继续编辑") } })
    if (cancelConfirm) AlertDialog(onDismissRequest = { cancelConfirm = false }, title = { Text("放弃本次编辑？") }, text = { Text("尚未保存的改动将会丢失。") }, confirmButton = { TextButton(onClick = { cancelConfirm = false; vm.cancel() }) { Text("放弃编辑") } }, dismissButton = { TextButton(onClick = { cancelConfirm = false }) { Text("继续编辑") } })
    vm.preview?.let { preview -> AlertDialog(onDismissRequest = { if (!vm.busy) vm.cancelImport() }, icon = { Icon(Glyph.Import, null) }, title = { Text("确认导入备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("共 ${preview.items.size} 条收藏")
                Text("预计新增 ${preview.added} 条 · 跳过 ${preview.skipped} 条重复", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                if (preview.snapshotCount > 0 || preview.analysisCount > 0) {
                    Text("另含 ${preview.snapshotCount} 篇离线正文、${preview.analysisCount} 份 AI 记录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                preview.items.take(3).forEach { Text("• ${Links.displayTitle(it.url, it.title)}", maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }, confirmButton = { Button(onClick = vm::confirmImport, enabled = !vm.busy) { Text(if (vm.busy) "导入中…" else "确认合并") } }, dismissButton = { TextButton(onClick = vm::cancelImport, enabled = !vm.busy) { Text("取消") } }) }
}

/**
 * flomo 式底部单框极速录入面板：
 * - 粘贴含链接内容自动识别为收藏，纯文字自动识别为随手笔记，支持行内 `#标签`；
 * - 留驻主窗口内随键盘抬升，不触发弹窗焦点问题，也支持一键展开到完整编辑页。
 */
@Composable
private fun QuickCaptureOverlay(
    vm: VaultViewModel,
    onDismiss: () -> Unit,
    onPasteText: () -> String
) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val topTags = remember(vm.items) { Links.tagTotals(vm.items).take(6).map { it.first } }
    val hasLink = remember(input) { Links.extract(input.take(VaultLimits.MAX_URL_CHARS)).isNotEmpty() }

    LaunchedEffect(Unit) { focus.requestFocus() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
            modifier = Modifier
                .widthIn(max = FeedMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .clickable(enabled = false) {}
                .testTag("quick-capture-sheet")
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hasLink) "快速收录链接" else "快速收录或记一笔",
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        onClick = {
                            val clip = onPasteText().trim()
                            if (clip.isNotEmpty()) input = if (input.isBlank()) clip else "$input\n$clip"
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("粘贴", fontSize = 13.5.sp) }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Glyph.Close, "关闭快速录入", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                TextField(
                    value = input,
                    onValueChange = { input = it.take(NoteCrypto.MAX_TEXT) },
                    placeholder = {
                        Text(
                            "粘贴链接，或直接输入想法… 支持 #标签",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(12.dp),
                    colors = quietFillColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .focusRequester(focus)
                        .testTag("quick-capture-input")
                )

                if (topTags.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        topTags.forEach { tag ->
                            TagChip(
                                text = "#$tag",
                                onClick = {
                                    val sep = if (input.isBlank() || input.endsWith(" ") || input.endsWith("\n")) "" else " "
                                    input = "$input$sep#$tag "
                                },
                                contentAlignment = Alignment.CenterStart
                            )
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { vm.expandQuickCaptureToEditor(input) },
                        enabled = !vm.busy,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("展开完整编辑", fontSize = 13.5.sp) }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { vm.submitQuickCapture(input) },
                        enabled = !vm.busy && input.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 96.dp, minHeight = 48.dp)
                    ) {
                        Text(if (hasLink) "保存收录" else "存为笔记", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * 剪贴板提示条：链接走「收录」，纯文本走「存为笔记」。
 *
 * 只提示、不监听：Android 13 起读剪贴板会弹系统提示，主动进页面才查一次，
 * 免得后台监听把用户每一次复制都变成一次系统弹窗。
 * 纯文本按明文存。加密与丢密码的提醒留在笔记的「私密」开关上。
 */
@Composable
private fun ClipboardSuggestion(
    url: String?,
    text: String?,
    onSaveUrl: () -> Unit,
    onSaveNote: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(if (url != null) "检测到剪贴板链接" else "检测到剪贴板文字", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Text((url ?: text.orEmpty()).take(80), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = if (url != null) onSaveUrl else onSaveNote, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(if (url != null) "收录" else "存为笔记", style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Glyph.Close, "忽略", Modifier.size(16.dp))
            }
        }
    }
}

/**
 * 方案 A 左侧抽屉：收纳全部视图、标签目录、排序/随机翻一篇、回收站、AI、备份与设置，
 * 让首页保持 flomo 式的绝对清净。
 */
@Composable
private fun VaultDrawerSheet(
    vm: VaultViewModel,
    isDark: Boolean,
    onClose: () -> Unit,
    onRandom: () -> Unit
) {
    val unarchivedCount = remember(vm.items) { vm.items.count { !it.archived } }
    val unreadCount = remember(vm.items) { vm.items.count { !it.archived && !it.read } }
    val readCount = remember(vm.items) { vm.items.count { !it.archived && it.read } }
    val archivedCount = remember(vm.items) { vm.items.count { it.archived } }
    val tagTotals = remember(vm.items) { Links.tagTotals(vm.items) }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerContentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.widthIn(min = 264.dp, max = 300.dp).testTag("vault-drawer")
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("链藏", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "$unarchivedCount 收藏 · $unreadCount 未读 · ${tagTotals.size} 标签",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(Glyph.Close, "关闭左侧栏", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DrawerNavRow(
                    label = "全部收藏",
                    count = unarchivedCount,
                    selected = vm.tab == 0 && vm.scope == 0 && vm.filter.isEmpty(),
                    tag = "drawer-scope-0"
                ) { vm.tab(0); vm.scope(0); vm.filter(""); onClose() }
                DrawerNavRow(
                    label = "未读",
                    count = unreadCount,
                    selected = vm.tab == 0 && vm.scope == 1 && vm.filter.isEmpty(),
                    tag = "drawer-scope-1"
                ) { vm.tab(0); vm.scope(1); vm.filter(""); onClose() }
                DrawerNavRow(
                    label = "已读",
                    count = readCount,
                    selected = vm.tab == 0 && vm.scope == 2 && vm.filter.isEmpty(),
                    tag = "drawer-scope-2"
                ) { vm.tab(0); vm.scope(2); vm.filter(""); onClose() }
                DrawerNavRow(
                    label = "已归档",
                    count = archivedCount,
                    selected = vm.tab == 0 && vm.scope == 3 && vm.filter.isEmpty(),
                    tag = "drawer-scope-3"
                ) { vm.tab(0); vm.scope(3); vm.filter(""); onClose() }
                DrawerNavRow(
                    label = "随手笔记",
                    count = vm.notes.total,
                    selected = vm.tab == 1,
                    tag = "drawer-notes"
                ) { vm.tab(1); onClose() }

                HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 8.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("全部标签", Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = { vm.tab(2); onClose() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("drawer-manage-tags"),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("管理标签", fontSize = 12.sp) }
                }
                if (tagTotals.isEmpty()) {
                    Text("暂无标签", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    tagTotals.forEach { (tag, count) ->
                        val active = vm.tab == 0 && vm.filter == tag
                        DrawerNavRow(
                            label = "# $tag",
                            count = count,
                            selected = active,
                            tag = "drawer-tag-$tag"
                        ) {
                            vm.tab(0)
                            vm.filter(if (active) "" else tag)
                            onClose()
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val sortLabel = when (vm.sortOrder) {
                        1 -> "排序：最早收藏"
                        2 -> "排序：按标题"
                        3 -> "排序：按站点"
                        else -> "排序：最新收藏"
                    }
                    TextButton(
                        onClick = { vm.setSort((vm.sortOrder + 1) % 4) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(sortLabel, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (unarchivedCount > 0) {
                        TextButton(
                            onClick = onRandom,
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("随机翻一篇", fontSize = 12.sp) }
                    }
                }
                DrawerActionRow("回收站", Glyph.Delete, trailing = if (vm.trashItems.isNotEmpty()) "${vm.trashItems.size}" else "", tag = "drawer-trash") {
                    vm.openTrash(); onClose()
                }
                DrawerActionRow("AI 助手与翻译", Glyph.Globe, tag = "drawer-ai") {
                    vm.openSettings("AI 接口"); onClose()
                }
                DrawerActionRow("备份与同步", Glyph.Cloud, tag = "drawer-backup") {
                    vm.openSettings("备份与更新"); onClose()
                }
                DrawerActionRow(
                    "设置",
                    Glyph.Settings,
                    trailing = if (isDark) "深色" else "浅色",
                    selected = vm.tab == 3,
                    tag = "drawer-settings"
                ) {
                    vm.tab(3); onClose()
                }
            }
        }
    }
}

@Composable
private fun DrawerNavRow(
    label: String,
    count: Int,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val countColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .testTag(tag)
            .semantics { this.selected = selected }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            Modifier.weight(1f),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = countColor
        )
    }
}

@Composable
private fun DrawerActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    trailing: String = "",
    selected: Boolean = false,
    tag: String,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = fg)
        Text(label, Modifier.weight(1f), fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing.isNotEmpty()) {
            Text(trailing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 向下滚动时收起底部悬浮录入条，回到列表顶部或上滑时恢复显示。
 */
@Composable
private fun rememberFabShown(listState: LazyListState): Boolean {
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val down = index > lastIndex || (index == lastIndex && offset > lastOffset)
                val up = index < lastIndex || (index == lastIndex && offset < lastOffset)
                when {
                    index == 0 && offset == 0 -> shown = true
                    down -> shown = false
                    up -> shown = true
                }
                lastIndex = index
                lastOffset = offset
            }
    }
    return shown
}
