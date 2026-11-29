@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)
package cn.linkvault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 书架主页（方案 A · 浮墨卡片流）：
 * - 极简浅灰画布 + 固定最大宽度的纯白圆角浮卡；
 * - 顶部仅留「≡ 左侧栏 + 当前视图 ▾」与「🔍 搜索」，全部视图、标签与设置收进左侧抽屉；
 * - 每张浮卡首行「时间在左 + 统一标签单行在后 + 右侧 ···」，正文含清晰标题、备注与一键直开蓝字链接。
 */
@Composable
internal fun CollectionPage(
    vm: VaultViewModel,
    onShare: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
    onCopy: (Bookmark) -> Unit,
    onCopyMarkdown: (Bookmark) -> Unit = {},
    onOpen: ((Bookmark) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    onSelectionChange: (Boolean) -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null
) {
    val visible = remember(vm.items, vm.search, vm.filter, vm.scope, vm.sortOrder, vm.fullTextMatches) { vm.visible() }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectionMode = selectedIds.isNotEmpty()
    var confirmBulkDelete by remember { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val selectionCallback by rememberUpdatedState(onSelectionChange)
    LaunchedEffect(selectionMode) { selectionCallback(selectionMode) }
    DisposableEffect(Unit) { onDispose { selectionCallback(false) } }
    BackHandler(enabled = selectionMode || searchExpanded || vm.search.isNotEmpty()) {
        when {
            selectionMode -> selectedIds = emptySet()
            else -> { vm.search(""); searchExpanded = false }
        }
    }
    LaunchedEffect(visible) { selectedIds = selectedIds.intersect(visible.map { it.id }.toSet()) }

    val barTitle = when {
        vm.filter.isNotBlank() -> "# ${vm.filter}"
        vm.scope == 1 -> "未读"
        vm.scope == 2 -> "已读"
        vm.scope == 3 -> "已归档"
        else -> "链藏"
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxWidth().testTag("collection-toolbar")) {
            when {
                selectionMode -> {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        FlowRow(
                            Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                "已选择 ${selectedIds.size} 条",
                                Modifier.align(Alignment.CenterVertically),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            TextButton(onClick = { vm.bulkMarkRead(selectedIds); selectedIds = emptySet() }, enabled = !vm.busy, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("标已读") }
                            TextButton(onClick = { vm.bulkArchive(selectedIds); selectedIds = emptySet() }, enabled = !vm.busy, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("归档") }
                            TextButton(onClick = { confirmBulkDelete = true }, enabled = !vm.busy, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("删除", color = MaterialTheme.colorScheme.error) }
                            IconButton(onClick = { selectedIds = emptySet() }, modifier = Modifier.size(48.dp)) { Icon(Glyph.Close, "取消多选", Modifier.size(16.dp)) }
                        }
                    }
                }
                searchExpanded || vm.search.isNotEmpty() -> {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                        CollectionSearch(
                            value = vm.search,
                            onChange = vm::search,
                            onClose = { vm.search(""); searchExpanded = false },
                            modifier = Modifier.widthIn(max = FeedMaxWidth)
                        )
                    }
                }
                else -> {
                    FlomoTopBar(
                        title = barTitle,
                        onOpenDrawer = onOpenDrawer,
                        titleSuffix = if (vm.filter.isNotBlank()) {
                            {
                                IconButton(
                                    onClick = { vm.filter("") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Glyph.Close, "清除标签筛选", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else null,
                        trailing = {
                            IconButton(
                                onClick = { searchExpanded = true },
                                modifier = Modifier.size(48.dp).testTag("collection-search-toggle")
                            ) {
                                Icon(Glyph.Search, "展开搜索", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onBackground)
                            }
                        }
                    )
                }
            }

            if (vm.search.isNotBlank() || vm.filter.isNotBlank()) {
                val heading = if (vm.search.isNotBlank()) "搜索结果" else "# ${vm.filter}"
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "$heading · ${visible.size} 条",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .widthIn(max = FeedMaxWidth)
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 18.dp, bottom = 6.dp)
                            .testTag("collection-result-count")
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("collection-list"),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (vm.loading) item(contentType = "progress") {
                LinearProgressIndicator(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth().padding(horizontal = 8.dp))
            }
            if (vm.readFailed) item(contentType = "retry") {
                TextButton(onClick = vm::reload, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) {
                    Text("读取失败，点击重试")
                }
            }

            if (visible.isEmpty() && !vm.loading) {
                item(contentType = "empty") {
                    EmptyState(
                        Glyph.Bookmark,
                        when {
                            vm.items.isEmpty() -> "暂无收藏"
                            vm.scope == 3 -> "归档为空"
                            vm.scope == 2 -> "暂无已读收藏"
                            vm.scope == 1 -> "已全部读完"
                            else -> "未找到匹配收藏"
                        },
                        subtitle = if (vm.items.isEmpty()) "点底部悬浮栏粘贴链接，或从浏览器分享到链藏" else ""
                    )
                }
            } else {
                items(
                    items = visible,
                    key = { it.id },
                    contentType = { "bookmark" }
                ) { item ->
                    SwipeableBookmarkCard(
                        vm = vm,
                        item = item,
                        selected = item.id in selectedIds,
                        selectionMode = selectionMode,
                        onToggleSelection = { selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id },
                        onClick = { vm.show(item) },
                        onOpenExternal = onOpen?.let { open ->
                            {
                                if (!item.read) vm.toggleRead(item)
                                open(item)
                            }
                        },
                        onShare = { onShare(item) },
                        onDelete = { onDelete(item) },
                        onCopy = { onCopy(item) },
                        onCopyMarkdown = { onCopyMarkdown(item) },
                        onTag = vm::tag,
                        modifier = Modifier
                            .widthIn(max = FeedMaxWidth)
                            .fillMaxWidth()
                            .animateItem(fadeInSpec = null, fadeOutSpec = null)
                    )
                }
            }
        }
    }

    if (confirmBulkDelete) {
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            title = { Text("移入回收站？") },
            text = { Text("已选择 ${selectedIds.size} 条收藏，删除后 30 天内可以恢复。") },
            confirmButton = {
                TextButton(onClick = { confirmBulkDelete = false; vm.bulkDelete(selectedIds); selectedIds = emptySet() }, enabled = !vm.busy) {
                    Text("移入回收站", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun CollectionSearch(value: String, onChange: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = value,
        onValueChange = { onChange(it.replace("\n", "").replace("\r", "")) },
        singleLine = true,
        maxLines = 1,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        placeholder = { Text("搜标题、网址、标签或笔记", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        leadingIcon = { Icon(Glyph.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }, modifier = Modifier.size(48.dp)) {
                        Icon(Glyph.Close, "清空搜索", Modifier.size(16.dp))
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(Glyph.Back, "关闭搜索", Modifier.size(16.dp))
                }
            }
        },
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.colors(
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            cursorColor = MaterialTheme.colorScheme.primary,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .focusRequester(focus)
            .testTag("collection-search")
    )
}

/** 首条 assistant 消息才是总结；追问答案不能冒充摘要。 */
internal fun collectionAiExcerpt(summary: String): String = summary.lineSequence()
    .map { it.trim() }
    .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("```") && !it.startsWith("![") }
    .map {
        it.replace(Regex("^[-*>\\s]+|^\\d+[.)、]\\s*"), "")
            .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
            .replace("**", "").replace("`", "")
    }
    .filter { it.isNotBlank() && it.trimEnd('：', ':') !in listOf("一句话概括", "内容概要", "核心观点", "总结") }
    .firstOrNull().orEmpty().take(160)

internal fun collectionAiStatus(item: Bookmark, record: AnalysisRecord?, state: String?, error: String?): String = when {
    !state.isNullOrBlank() -> "AI · $state"
    !error.isNullOrBlank() -> "AI · 失败，打开详情重试"
    record == null -> "AI · 未分析"
    (record.suggestedTitle.isNotBlank() && record.suggestedTitle != item.title) ||
        record.suggestedTags.any { suggestion -> parseTags(item.tags).none { Links.tagKey(it) == Links.tagKey(suggestion) } } -> "AI · 标题 / 标签建议待确认"
    else -> "AI · 已总结"
}

/** 只展示首条 AI 总结；原始标题、摘要和追问内容都不被改写。 */
internal fun collectionSummary(item: Bookmark, record: AnalysisRecord?): String {
    val excerpt = collectionAiExcerpt(record?.messages?.firstOrNull { it.role == "assistant" }?.text.orEmpty())
    return if (excerpt.isNotBlank()) "AI 摘要 · $excerpt" else item.summary
}

/** 预留隐藏计数的实际宽度，任何字号下都只排一行。 */
internal fun collectionVisibleTagCount(widths: List<Int>, available: Int, gap: Int, overflowWidth: (Int) -> Int): Int {
    var used = 0
    var count = 0
    for (width in widths) {
        val next = used + (if (count > 0) gap else 0) + width
        val hidden = widths.size - count - 1
        val total = next + if (hidden > 0) gap + overflowWidth(hidden) else 0
        if (total > available) break
        used = next
        count++
    }
    return count
}

/**
 * 卡片顶部单行元信息：时间（含置顶）固定在左，统一标签（来源 + 自定义标签）紧随其后排成严格一行，
 * 超宽时收敛为可点的 `+N`。
 */
@Composable
private fun CollectionMetaRow(
    stamp: String,
    source: String,
    tags: List<String>,
    modifier: Modifier = Modifier,
    onTag: (String) -> Unit
) {
    var showAll by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val stampStyle = MaterialTheme.typography.bodySmall
    val showSource = source.isNotEmpty() && tags.none { Links.tagKey(it) == Links.tagKey(source) }

    BoxWithConstraints(modifier.testTag("collection-card-tags")) {
        val padding = with(density) { (TagChipPadH * 2 + TagChipBorder * 2).roundToPx() }
        val minimum = with(density) { 48.dp.roundToPx() }
        val gap = with(density) { 4.dp.roundToPx() }
        val stampGap = with(density) { 8.dp.roundToPx() }
        fun chipWidth(text: String) = measurer.measure(text, TagLabelStyle, maxLines = 1, softWrap = false).size.width + padding

        val stampWidth = measurer.measure(stamp, stampStyle, maxLines = 1, softWrap = false).size.width
        val available = constraints.maxWidth
        val afterStamp = (available - stampWidth - stampGap).coerceAtLeast(0)

        val minReadableChip = chipWidth("字…")
        val rawSourceWidth = if (showSource) chipWidth(source) else 0
        val maxSourceWidth = if (tags.isEmpty()) afterStamp else (afterStamp - minimum - gap).coerceAtLeast(0)
        val canShowSource = showSource && maxSourceWidth >= minOf(rawSourceWidth, minReadableChip)
        val sourceWidth = if (canShowSource) rawSourceWidth.coerceAtMost(maxSourceWidth) else 0
        val sourceCap = if (canShowSource && rawSourceWidth > maxSourceWidth) maxSourceWidth else null
        val remainingForTags = if (canShowSource) (afterStamp - sourceWidth - gap).coerceAtLeast(0) else afterStamp

        val widths = tags.map { chipWidth(it) }
        val count = collectionVisibleTagCount(widths, remainingForTags, gap) { hidden -> chipWidth("+$hidden").coerceAtLeast(minimum) }
        val hidden = tags.size - count
        val overflowWidth = if (hidden > 0) chipWidth("+$hidden").coerceAtLeast(minimum) else 0
        val previewCap = if (count == 0 && tags.isNotEmpty()) {
            val room = remainingForTags - overflowWidth - gap
            if (room >= minReadableChip) room else 0
        } else 0
        val previewCount = when {
            count > 0 -> count
            previewCap > 0 -> 1
            else -> 0
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stamp,
                style = stampStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
            if ((showSource && sourceWidth > 0) || tags.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showSource && sourceWidth > 0) {
                        TagChip(
                            source,
                            modifier = if (sourceCap == null) Modifier else Modifier.widthIn(max = with(density) { sourceCap.toDp() })
                        )
                    }
                    tags.take(previewCount).forEach { tag ->
                        val cap = if (count == 0) previewCap else null
                        TagChip(tag, modifier = if (cap == null) Modifier else Modifier.widthIn(max = with(density) { cap.toDp() }))
                    }
                    if (hidden > 0) TagChip(
                        "+$hidden",
                        onClick = { showAll = true },
                        description = "查看全部 ${tags.size} 个标签",
                        contentAlignment = Alignment.CenterStart
                    )
                }
            }
        }
    }
    if (showAll) AlertDialog(
        onDismissRequest = { showAll = false },
        title = { Text("全部标签（${tags.size}）") },
        text = {
            FlowRow(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                tags.forEach { tag ->
                    TagChip(tag, onClick = { showAll = false; onTag(tag) }, maxLines = Int.MAX_VALUE, contentAlignment = Alignment.CenterStart, modifier = Modifier.testTag("collection-tag-choice-$tag"))
                }
            }
        },
        confirmButton = { TextButton(onClick = { showAll = false }) { Text("关闭") } }
    )
}

@Composable
private fun SwipeableBookmarkCard(
    vm: VaultViewModel,
    item: Bookmark,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
    onClick: () -> Unit,
    onOpenExternal: (() -> Unit)?,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onCopyMarkdown: () -> Unit,
    onTag: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.toggleRead(item)
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.toggleArchived(item)
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = !selectionMode && !vm.busy,
        enableDismissFromEndToStart = !selectionMode && !vm.busy,
        backgroundContent = {
            if (dismissState.targetValue != SwipeToDismissBoxValue.Settled || dismissState.progress > 0.05f) {
                val direction = dismissState.dismissDirection
                val isReadAction = direction == SwipeToDismissBoxValue.StartToEnd
                val bgColor = if (isReadAction) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                val tintColor = if (isReadAction) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                val alignment = if (isReadAction) Alignment.CenterStart else Alignment.CenterEnd
                val icon = if (isReadAction) {
                    if (item.read) Glyph.Bookmark else Glyph.Check
                } else Glyph.Archive
                val label = if (isReadAction) {
                    if (item.read) "标未读" else "标已读"
                } else {
                    if (item.archived) "移出归档" else "归档"
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(bgColor)
                        .padding(horizontal = 20.dp),
                    contentAlignment = alignment
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(icon, null, Modifier.size(18.dp), tint = tintColor)
                        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tintColor)
                    }
                }
            }
        },
        modifier = modifier
    ) {
        BookmarkCard(
            vm = vm,
            item = item,
            selected = selected,
            selectionMode = selectionMode,
            onToggleSelection = onToggleSelection,
            onClick = onClick,
            onOpenExternal = onOpenExternal,
            onShare = onShare,
            onDelete = onDelete,
            onCopy = onCopy,
            onCopyMarkdown = onCopyMarkdown,
            onTag = onTag
        )
    }
}

@Composable
private fun BookmarkCard(
    vm: VaultViewModel,
    item: Bookmark,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
    onClick: () -> Unit,
    onOpenExternal: (() -> Unit)?,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onCopy: () -> Unit,
    onCopyMarkdown: () -> Unit,
    onTag: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val isDark = LocalVaultDark.current

    var menu by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(menu) {
        if (!menu) { pendingAction?.invoke(); pendingAction = null }
    }
    val compact = vm.compactCollection
    val displayTitle = remember(item.url, item.title) { Links.displayTitle(item.url, item.title) }
    val source = remember(item.url, item.title) { Links.listSource(item.url, item.title) }
    val stamp = remember(item.createdAt, item.pinned) {
        val date = Stamp.date(item.createdAt)
        if (item.pinned) "置顶 · $date" else date
    }
    val shortUrl = remember(item.url) {
        item.url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    }
    val tags = remember(item.tags, item.archived, vm.search, vm.scope) {
        val base = parseTags(item.tags)
        if (vm.search.isNotBlank() && vm.scope == 0 && item.archived) listOf("已归档") + base else base
    }
    val hitFullText = vm.search.isNotBlank() && item.id in vm.fullTextMatches && !matches(item, vm.search, "")
    val aiKey = "b-${item.id}"
    LaunchedEffect(aiKey) { vm.analysis.load(aiKey) }
    val record = vm.analysis.records[aiKey]
    val aiStatus = collectionAiStatus(item, record, vm.analysis.states[aiKey], vm.analysis.errors[aiKey])
    val summary = remember(item.summary, record) { collectionSummary(item, record) }
    val showAiLine = vm.analysis.states[aiKey] != null || vm.analysis.errors[aiKey] != null ||
        aiStatus.startsWith("AI · 标题") || (aiStatus == "AI · 已总结" && !summary.startsWith("AI 摘要"))
    val showSummary = summary.isNotBlank() && (!compact || summary.startsWith("AI 摘要"))

    val cardShape = RoundedCornerShape(14.dp)
    val cardBg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface

    Surface(
        shape = cardShape,
        color = cardBg,
        shadowElevation = if (isDark) 0.dp else 0.75.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, cardShape)
            .clip(cardShape)
            .testTag("collection-bookmark-${item.id}")
            .semantics { this.selected = selected }
            .combinedClickable(
                onClick = if (selectionMode) onToggleSelection else onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggleSelection()
                }
            )
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 顶部单行元信息：时间在左 + 统一标签单行在后 + 右侧 ···
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectionMode) {
                    Icon(
                        if (selected) Glyph.Check else Glyph.Bookmark,
                        if (selected) "已选择" else "未选择",
                        Modifier.padding(end = 8.dp).size(17.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                CollectionMetaRow(
                    stamp = stamp,
                    source = source,
                    tags = tags,
                    modifier = Modifier.weight(1f),
                    onTag = { if (selectionMode) onToggleSelection() else onTag(it) }
                )
                if (!selectionMode) {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp).testTag("collection-item-menu-${item.id}")) {
                        Icon(Glyph.More, "收藏操作", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Spacer(Modifier.height(44.dp))
                }
            }

            // 卡片主体：标题 + 笔记/摘要 + 蓝字直开链接
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = if (shortUrl.isNotBlank() && !showAiLine) 2.dp else 14.dp
                    )
            ) {
                Text(
                    displayTitle,
                    fontSize = 15.5.sp,
                    lineHeight = 23.sp,
                    fontWeight = if (item.read) FontWeight.Normal else FontWeight.Medium,
                    color = if (item.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = if (compact) 2 else 3,
                    overflow = TextOverflow.Ellipsis
                )

                if (item.notes.isNotBlank()) {
                    Text(
                        item.notes,
                        Modifier.padding(top = 6.dp),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (compact) 2 else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (showSummary) {
                    Text(
                        summary,
                        Modifier.padding(top = 6.dp),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (shortUrl.isNotBlank()) {
                    Row(
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .then(
                                if (!selectionMode && onOpenExternal != null) {
                                    Modifier.clickable(onClick = onOpenExternal)
                                } else Modifier
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            shortUrl,
                            Modifier.weight(1f, fill = false),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (onOpenExternal != null) {
                            Icon(Glyph.External, "直接打开原文", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }

                if (hitFullText) {
                    Text(
                        "命中离线正文或 AI 总结",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                if (showAiLine) {
                    Text(
                        aiStatus,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (vm.analysis.errors[aiKey] != null && vm.analysis.states[aiKey] == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp).testTag("collection-ai-status-${item.id}")
                    )
                }
            }
        }
    }

    if (menu) {
        ModalBottomSheet(onDismissRequest = { menu = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp).testTag("collection-item-actions")) {
                Text(displayTitle, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                fun dismissThen(action: () -> Unit) { pendingAction = action; menu = false }
                if (onOpenExternal != null) {
                    CollectionAction("打开原文", Glyph.External) { dismissThen(onOpenExternal) }
                }
                if (source.isNotEmpty()) {
                    CollectionAction("筛选「$source」的收藏", Glyph.Search) { dismissThen { vm.search(source) } }
                }
                CollectionAction("分享", Glyph.Share) { dismissThen(onShare) }
                CollectionAction("复制链接", Glyph.Copy) { dismissThen(onCopy) }
                CollectionAction("复制为 Markdown", Glyph.Markdown) { dismissThen(onCopyMarkdown) }
                CollectionAction("编辑", Glyph.Edit) { dismissThen { vm.open(item) } }
                CollectionAction(if (item.pinned) "取消置顶" else "置顶", Glyph.Pin) { dismissThen { vm.togglePin(item) } }
                CollectionAction(if (item.read) "标为未读" else "标为已读", Glyph.Check) { dismissThen { vm.toggleRead(item) } }
                CollectionAction(if (item.archived) "移出归档" else "归档", Glyph.Archive) { dismissThen { vm.toggleArchived(item) } }
                CollectionAction("删除", Glyph.Delete, destructive = true) { dismissThen(onDelete) }
            }
        }
    }
}

@Composable
private fun CollectionAction(label: String, icon: ImageVector, destructive: Boolean = false, onClick: () -> Unit) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Text(label, fontSize = 16.sp, color = tint)
    }
}
