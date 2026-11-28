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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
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

private val scopeLabels = listOf("未归档", "未读", "已读", "归档")

/**
 * 书架主页（方案 A 拇指效率流）：
 * - 紧凑头部：将标签筛选开关、回收站入口与更多排序收进顶栏，消除原本 4~5 层纵向堆叠；
 * - 清晰视觉层级：未读带朱砂圆点与加粗无衬线标题，已读自动降对比度弱化，时间居左 + 统一标签单行紧随其后；
 * - 双触点直达：点条目进离线阅读详情，点右侧 `↗` 直接打开原网页。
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
    onSelectionChange: (Boolean) -> Unit = {}
) {
    val visible = remember(vm.items, vm.search, vm.filter, vm.scope, vm.sortOrder) { vm.visible() }
    val tagTotals = remember(vm.items) { Links.tagTotals(vm.items) }
    val tagNames = remember(tagTotals, vm.filter) {
        (tagTotals.map { it.first } + listOf(vm.filter).filter { it.isNotEmpty() && tagTotals.none { t -> t.first == it } }).distinct()
    }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectionMode = selectedIds.isNotEmpty()
    var confirmBulkDelete by remember { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var filtersExpanded by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val selectionCallback by rememberUpdatedState(onSelectionChange)
    LaunchedEffect(selectionMode) { selectionCallback(selectionMode) }
    DisposableEffect(Unit) { onDispose { selectionCallback(false) } }
    BackHandler(enabled = selectionMode || searchExpanded || vm.search.isNotEmpty() || filtersExpanded) {
        when {
            selectionMode -> selectedIds = emptySet()
            searchExpanded || vm.search.isNotEmpty() -> { vm.search(""); searchExpanded = false }
            else -> filtersExpanded = false
        }
    }
    LaunchedEffect(visible) { selectedIds = selectedIds.intersect(visible.map { it.id }.toSet()) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.testTag("collection-toolbar")) {
            if (selectionMode) {
                FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalArrangement = Arrangement.Center) {
                    Text(
                        "已选择 ${selectedIds.size} 条",
                        Modifier.align(Alignment.CenterVertically),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(onClick = { vm.bulkMarkRead(selectedIds); selectedIds = emptySet() }, enabled = !vm.busy, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("标已读") }
                    TextButton(onClick = { vm.bulkArchive(selectedIds); selectedIds = emptySet() }, enabled = !vm.busy, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("归档") }
                    TextButton(onClick = { confirmBulkDelete = true }, enabled = !vm.busy, modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) { Text("删除", color = MaterialTheme.colorScheme.error) }
                    IconButton(onClick = { selectedIds = emptySet() }, modifier = Modifier.size(48.dp)) { Icon(Glyph.Close, "取消多选", Modifier.size(16.dp)) }
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "书架",
                        Modifier.weight(1f).padding(start = 16.dp),
                        fontSize = 20.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = {
                            if (searchExpanded || vm.search.isNotEmpty()) { vm.search(""); searchExpanded = false }
                            else searchExpanded = true
                        },
                        modifier = Modifier.size(48.dp).testTag("collection-search-toggle")
                    ) {
                        Icon(
                            if (searchExpanded || vm.search.isNotEmpty()) Glyph.Close else Glyph.Search,
                            if (searchExpanded || vm.search.isNotEmpty()) "收起搜索" else "展开搜索",
                            Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { filtersExpanded = !filtersExpanded },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Glyph.Tag,
                            if (filtersExpanded) "收起标签筛选" else "展开标签筛选",
                            Modifier.size(19.dp),
                            tint = if (vm.filter.isNotBlank() || filtersExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = vm::openTrash,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Glyph.Delete,
                            "回收站",
                            Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    CollectionMoreMenu(
                        sortOrder = vm.sortOrder,
                        onSelectSort = vm::setSort,
                        hasResults = visible.isNotEmpty(),
                        busy = vm.busy,
                        onRandom = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.randomRead()
                        },
                        onSelectAll = { selectedIds = visible.map { it.id }.toSet() },
                        onClearFilter = if (vm.filter.isNotBlank()) ({ vm.filter("") }) else null
                    )
                }
            }

            if (searchExpanded || vm.search.isNotEmpty()) {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
                    CollectionSearch(vm.search, vm::search, onClose = { vm.search(""); searchExpanded = false })
                }
            }

            CollectionScopes(vm.scope, vm::scope)

            if (filtersExpanded || vm.filter.isNotEmpty()) {
                HorizontalScrollWithEdgeFade(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (vm.filter.isNotBlank() && !filtersExpanded) {
                        TagChip(
                            text = "# ${vm.filter}",
                            selected = true,
                            toggle = true,
                            trailing = "×",
                            onClick = { vm.filter("") },
                            modifier = Modifier.testTag("collection-filter-${vm.filter}")
                        )
                    } else {
                        TextButton(
                            onClick = { vm.tab(2) },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("manage-tags"),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text("管理标签", fontSize = 13.sp)
                        }
                        tagNames.forEach { tag ->
                            val selected = vm.filter == tag
                            TagChip(
                                tag,
                                selected = selected,
                                toggle = true,
                                onClick = { vm.filter(if (selected) "" else tag) },
                                modifier = Modifier.testTag("collection-filter-$tag")
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }

            val heading = when {
                vm.search.isNotBlank() -> "搜索结果"
                vm.filter.isNotBlank() -> "# ${vm.filter}"
                vm.scope == 3 -> "归档"
                else -> "最近收藏"
            }
            Text(
                "$heading · ${visible.size} 条",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(horizontal = 16.dp, vertical = 5.dp)
                    .testTag("collection-result-count")
            )
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("collection-list"),
            contentPadding = PaddingValues(bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            if (vm.loading) item(contentType = "progress") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) }
            if (vm.readFailed) item(contentType = "retry") {
                TextButton(onClick = vm::reload, modifier = Modifier.padding(horizontal = 16.dp).defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)) {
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
                        subtitle = if (vm.items.isEmpty()) "点右下角「+ 收录」或在浏览器分享到链藏即可保存" else ""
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
                        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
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

/** 仅在内容右侧仍有可滚余量时叠加同底色柔和渐隐（兼容深浅色与软件渲染画布）。 */
@Composable
private fun HorizontalScrollWithEdgeFade(
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: @Composable RowScope.() -> Unit
) {
    val scrollState = rememberScrollState()
    val surfaceColor = MaterialTheme.colorScheme.surface
    Box(
        Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                if (scrollState.canScrollForward) {
                    val fadeWidth = 24.dp.toPx().coerceAtMost(size.width)
                    val startX = size.width - fadeWidth
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, surfaceColor),
                            startX = startX,
                            endX = size.width
                        ),
                        topLeft = Offset(startX, 0f),
                        size = Size(fadeWidth, size.height)
                    )
                }
            }
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(start = 12.dp, end = 16.dp),
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

@Composable
private fun CollectionScopes(scope: Int, onScope: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalScrollWithEdgeFade {
            scopeLabels.forEachIndexed { index, label ->
                UnderlineTabItem(
                    label = label,
                    selected = scope == index,
                    onClick = { onScope(index) },
                    modifier = Modifier.testTag("collection-scope-$index"),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    selectedWeight = FontWeight.SemiBold
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun CollectionSearch(value: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = value,
        onValueChange = { onChange(it.replace("\n", "").replace("\r", "")) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        placeholder = { Text("搜索标题、域名、备注或标签", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Glyph.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = {
            Row {
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }, modifier = Modifier.size(48.dp)) {
                        Icon(Glyph.Close, "清空搜索", Modifier.size(16.dp))
                    }
                }
                IconButton(onClick = { onChange(""); onClose() }, modifier = Modifier.size(48.dp)) {
                    Icon(Glyph.Back, "关闭搜索", Modifier.size(16.dp))
                }
            }
        },
        shape = RoundedCornerShape(10.dp),
        colors = quietFillColors(),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .focusRequester(focus)
            .testTag("collection-search")
    )
}

@Composable
private fun CollectionMoreMenu(
    sortOrder: Int,
    onSelectSort: (Int) -> Unit,
    hasResults: Boolean,
    busy: Boolean,
    onRandom: () -> Unit,
    onSelectAll: () -> Unit,
    onClearFilter: (() -> Unit)?
) {
    var expanded by remember { mutableStateOf(false) }
    val labels = listOf("最新添加", "最早添加", "标题 A-Z", "站点聚合")
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp).testTag("collection-more")) {
            Icon(Glyph.More, "更多收藏操作与排序", Modifier.size(20.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("随机翻一篇") },
                leadingIcon = { Icon(Glyph.Shuffle, null) },
                enabled = hasResults && !busy,
                onClick = { expanded = false; onRandom() }
            )
            DropdownMenuItem(
                text = { Text("多选当前结果") },
                leadingIcon = { Icon(Glyph.Check, null) },
                enabled = hasResults && !busy,
                onClick = { expanded = false; onSelectAll() }
            )
            if (onClearFilter != null) {
                DropdownMenuItem(
                    text = { Text("清除标签筛选") },
                    onClick = { expanded = false; onClearFilter() }
                )
            }
            HorizontalDivider()
            labels.forEachIndexed { index, label ->
                DropdownMenuItem(
                    text = {
                        Text(
                            label,
                            fontWeight = if (sortOrder == index) FontWeight.Bold else FontWeight.Normal,
                            color = if (sortOrder == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    leadingIcon = if (sortOrder == index) {
                        { Icon(Glyph.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelectSort(index)
                    }
                )
            }
        }
    }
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
 * 单行卡片元信息：时间固定在左侧，来源与自定义标签以统一 TagChip 样式紧随其后排成一行，
 * 超出当前行宽时自动收敛为可点的 `+N`（点击弹窗展示全部标签）。
 */
@Composable
private fun CollectionMetaRow(
    stamp: String,
    source: String,
    tags: List<String>,
    modifier: Modifier = Modifier,
    hasFollowingLine: Boolean = false,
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

        val rawSourceWidth = if (showSource) chipWidth(source) else 0
        val maxSourceWidth = if (tags.isEmpty()) afterStamp else (afterStamp - minimum - gap).coerceAtLeast(0)
        val sourceWidth = if (showSource) rawSourceWidth.coerceAtMost(maxSourceWidth) else 0
        val sourceCap = if (showSource && rawSourceWidth > maxSourceWidth && maxSourceWidth > 0) maxSourceWidth else null
        val remainingForTags = if (showSource && sourceWidth > 0) (afterStamp - sourceWidth - gap).coerceAtLeast(0) else afterStamp

        val widths = tags.map { chipWidth(it) }
        val count = collectionVisibleTagCount(widths, remainingForTags, gap) { hidden -> chipWidth("+$hidden").coerceAtLeast(minimum) }
        val hidden = tags.size - count
        val overflowWidth = if (hidden > 0) chipWidth("+$hidden").coerceAtLeast(minimum) else 0
        val previewCap = if (count == 0 && tags.isNotEmpty()) {
            val room = remainingForTags - overflowWidth - gap
            if (!showSource || sourceWidth == 0) room.coerceAtLeast(1) else if (room >= minimum) room else 0
        } else 0
        val previewCount = when {
            count > 0 -> count
            previewCap > 0 -> 1
            else -> 0
        }

        val topPad = if (hidden > 0) 0.dp else 8.dp
        val bottomPad = when {
            hidden > 0 -> 0.dp
            hasFollowingLine -> 6.dp
            else -> 12.dp
        }

        Row(
            Modifier.fillMaxWidth().padding(top = topPad, bottom = bottomPad),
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
                    TagChip(tag, onClick = { showAll = false; onTag(tag) }, maxLines = Int.MAX_VALUE, modifier = Modifier.testTag("collection-tag-choice-$tag"))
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
    val isDark = LocalVaultDark.current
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
                val (bgColor, tintColor) = if (isReadAction) {
                    MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    if (isDark) Color(0xFF27272A) to Color(0xFFD4D4D8)
                    else Color(0xFFF4F4F5) to Color(0xFF52525B)
                }
                val alignment = if (isReadAction) Alignment.CenterStart else Alignment.CenterEnd
                val icon = if (isReadAction) {
                    if (item.read) Glyph.Bookmark else Glyph.Check
                } else {
                    Glyph.Archive
                }
                val label = if (isReadAction) {
                    if (item.read) "标为未读" else "标为已读"
                } else {
                    if (item.archived) "移出归档" else "归档"
                }

                Box(
                    modifier = Modifier.fillMaxSize().background(bgColor).padding(horizontal = 20.dp),
                    contentAlignment = alignment
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isReadAction) {
                            Icon(icon, null, Modifier.size(18.dp), tint = tintColor)
                            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = tintColor)
                        } else {
                            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = tintColor)
                            Icon(icon, null, Modifier.size(18.dp), tint = tintColor)
                        }
                    }
                }
            }
        },
        modifier = modifier.fillMaxWidth()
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
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val fontScale = LocalDensity.current.fontScale
    val showQuickOpenButton = onOpenExternal != null && !selectionMode && screenWidthDp >= 360 && fontScale < 1.6f

    var menu by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(menu) {
        if (!menu) { pendingAction?.invoke(); pendingAction = null }
    }
    val compact = vm.compactCollection
    val displayTitle = remember(item.url, item.title) { Links.displayTitle(item.url, item.title) }
    val source = remember(item.url, item.title) { Links.listSource(item.url, item.title) }
    val stamp = remember(item.createdAt) { Stamp.date(item.createdAt) }
    val tags = remember(item.tags) { parseTags(item.tags) }
    val aiKey = "b-${item.id}"
    LaunchedEffect(aiKey) { vm.analysis.load(aiKey) }
    val record = vm.analysis.records[aiKey]
    val aiStatus = collectionAiStatus(item, record, vm.analysis.states[aiKey], vm.analysis.errors[aiKey])
    val summary = remember(item.summary, record) { collectionSummary(item, record) }
    val showAiLine = vm.analysis.states[aiKey] != null || vm.analysis.errors[aiKey] != null ||
        aiStatus.startsWith("AI · 标题") || (aiStatus == "AI · 已总结" && !summary.startsWith("AI 摘要"))
    val showSummary = summary.isNotBlank() && (!compact || summary.startsWith("AI 摘要"))
    val contentStart = if (selectionMode) 46.dp else 28.dp

    Column(Modifier.fillMaxWidth().background(if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)) {
        Column(
            Modifier
                .fillMaxWidth()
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                if (selectionMode) {
                    Icon(
                        if (selected) Glyph.Check else Glyph.Bookmark,
                        if (selected) "已选择" else "未选择",
                        Modifier.padding(start = 16.dp, top = 16.dp).size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                } else {
                    // 未读圆点 / 置顶锚点（保持统一对齐基线，一眼区分未读与已读）
                    Box(Modifier.padding(start = 12.dp, top = 19.dp).width(10.dp), contentAlignment = Alignment.Center) {
                        when {
                            item.pinned -> Icon(Glyph.Pin, "已置顶", Modifier.size(11.dp), tint = MaterialTheme.colorScheme.primary)
                            !item.read -> Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        }
                    }
                }

                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = if (selectionMode) 12.dp else 6.dp, top = 12.dp, end = 2.dp)
                ) {
                    Text(
                        displayTitle,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                        fontWeight = if (item.read) FontWeight.Normal else FontWeight.SemiBold,
                        color = if (item.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = if (compact) 2 else 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (item.notes.isNotBlank()) {
                        Text(
                            item.notes,
                            Modifier.padding(top = 4.dp),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if (showSummary) {
                        Text(
                            summary,
                            Modifier.padding(top = 4.dp),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (!selectionMode) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showQuickOpenButton) {
                            IconButton(onClick = onOpenExternal!!, modifier = Modifier.size(48.dp)) {
                                Icon(Glyph.External, "直接打开原文", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp).testTag("collection-item-menu-${item.id}")) {
                            Icon(Glyph.More, "收藏操作", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            CollectionMetaRow(
                stamp = stamp,
                source = source,
                tags = tags,
                hasFollowingLine = showAiLine,
                modifier = Modifier.fillMaxWidth().padding(start = contentStart, end = 16.dp),
                onTag = { if (selectionMode) onToggleSelection() else onTag(it) }
            )

            if (showAiLine) {
                Text(
                    aiStatus,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (vm.analysis.errors[aiKey] != null && vm.analysis.states[aiKey] == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = contentStart, end = 16.dp, bottom = 12.dp).testTag("collection-ai-status-${item.id}")
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        if (menu) {
            ModalBottomSheet(onDismissRequest = { menu = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp).testTag("collection-item-actions")) {
                    Text(displayTitle, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    fun dismissThen(action: () -> Unit) { pendingAction = action; menu = false }
                    if (onOpenExternal != null) {
                        CollectionAction("打开原文", Glyph.External) { dismissThen(onOpenExternal) }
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
}

@Composable
private fun CollectionAction(label: String, glyph: ImageVector, destructive: Boolean = false, onClick: () -> Unit) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Icon(glyph, null, Modifier.size(20.dp), tint = color)
        Text(label, color = color)
    }
}
