@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)
package cn.linkvault

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 阅读详情页（吸收方案 B「沉浸书刊室」）：
 * - 顶部清净：仅留返回、站点/阅读时长副标、编辑与低频菜单；
 * - 正文沉浸：朱雀仿宋文章大标题 + 离线快照优先阅读 + 结构化批注/AI 卡片，消除散装蓝字堆叠；
 * - 沉底单手操作栏：将最高频「标已读 / 归档 / 打开原文」沉入屏幕底部拇指区。
 */
@Composable
internal fun DetailPage(
    vm: VaultViewModel,
    item: Bookmark,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onCopyMarkdown: () -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    var showCover by rememberSaveable(item.id) { mutableStateOf(false) }
    val fetching = vm.fetchingId == item.id
    val canFetch = vm.fetchEnabled && item.url.startsWith("https://", true)
    val snapshot = vm.currentSnapshot
    val translation = vm.currentTranslation
    val fetchingSnapshot = vm.fetchingSnapshot
    val source = Links.listSource(item.url, item.title)

    val subtitle = remember(source, snapshot) {
        buildString {
            if (source.isNotEmpty()) append(source)
            if (!snapshot.isNullOrBlank()) {
                if (isNotEmpty()) append(" · ")
                append("约 ${(snapshot.length / 400).coerceAtLeast(1)} 分钟阅读")
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        PageToolbar("", onBack, subtitle = subtitle) {
            IconButton(onClick = onEdit, enabled = !vm.busy, modifier = Modifier.size(48.dp)) {
                Icon(Glyph.Edit, "编辑收藏", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
            Box {
                IconButton(onClick = { menu = true }, enabled = !vm.busy, modifier = Modifier.size(48.dp)) {
                    Icon(Glyph.More, "更多操作", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("分享链接") },
                        leadingIcon = { Icon(Glyph.Share, null, Modifier.size(18.dp)) },
                        onClick = { menu = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text("复制原链接") },
                        leadingIcon = { Icon(Glyph.Copy, null, Modifier.size(18.dp)) },
                        onClick = { menu = false; clipboard.setText(AnnotatedString(item.url)); vm.toast("已复制原链接") }
                    )
                    DropdownMenuItem(
                        text = { Text("复制为 Markdown") },
                        leadingIcon = { Icon(Glyph.Markdown, null, Modifier.size(18.dp)) },
                        onClick = { menu = false; onCopyMarkdown() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.read) "标为未读" else "标为已读") },
                        leadingIcon = { Icon(Glyph.Check, null, Modifier.size(18.dp)) },
                        onClick = {
                            menu = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleRead(item)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.pinned) "取消置顶" else "置顶") },
                        leadingIcon = { Icon(Glyph.Pin, null, Modifier.size(18.dp)) },
                        onClick = {
                            menu = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.togglePin(item)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.archived) "移出归档" else "归档") },
                        leadingIcon = { Icon(Glyph.Archive, null, Modifier.size(18.dp)) },
                        onClick = {
                            menu = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleArchived(item)
                        }
                    )
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = FeedMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 18.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. 文章标题与来源/原链接快捷栏（保证复制原链接首屏触手可及）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer {
                    Text(
                        Links.displayTitle(item.url, item.title),
                        fontFamily = ReadingSerif,
                        fontSize = 24.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val stamp = buildString {
                        append(Stamp.date(item.createdAt))
                        if (item.updatedAt / 60_000L > item.createdAt / 60_000L) append(" · 更新 ").append(Stamp.date(item.updatedAt))
                    }
                    val detailTags = parseTags(item.tags)
                    val showDetailSource = source.isNotEmpty() && detailTags.none { Links.tagKey(it) == Links.tagKey(source) }
                    FlowRow(
                        Modifier.weight(1f).padding(top = if (detailTags.isEmpty()) 14.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        Text(
                            stamp,
                            Modifier.align(Alignment.CenterVertically),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (showDetailSource) {
                            TagChip(source, modifier = Modifier.align(Alignment.CenterVertically))
                        }
                        detailTags.forEach { tag ->
                            TagChip(
                                tag,
                                modifier = Modifier.align(Alignment.CenterVertically),
                                onClick = { vm.tag(tag) },
                                maxLines = Int.MAX_VALUE,
                                contentAlignment = Alignment.CenterStart
                            )
                        }
                    }
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(item.url)); vm.toast("已复制原链接") },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Glyph.Copy, "复制原链接", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // 2. 离线正文与译文阅读区（主阅读面优先呈现）
            var expandedReader by remember { mutableStateOf(false) }
            var showTranslated by rememberSaveable { mutableStateOf(false) }
            if (snapshot != null) {
                val readerText = if (showTranslated && translation != null) translation else snapshot
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (translation != null) {
                        QuietChoice(
                            items = listOf("原文", "译文"),
                            selected = if (showTranslated) "译文" else "原文",
                            onSelect = { showTranslated = it == "译文" }
                        )
                    }
                    SelectionContainer {
                        SnapshotMarkdownViewer(
                            markdown = readerText,
                            expanded = expandedReader,
                            showImages = expandedReader && canFetch && !(showTranslated && translation != null)
                        )
                    }
                    Text(
                        buildString {
                            append(if (showTranslated && translation != null) "正文译文" else "离线正文快照")
                            append("  ·  ")
                            append(
                                when {
                                    showTranslated && translation != null -> "译文 ${translation.length} 字"
                                    else -> "已缓存 Markdown · ${snapshot.length} 字"
                                }
                            )
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (snapshot.length > 200) {
                            DetailCompactAction(if (expandedReader) "收起阅读模式" else "展开全文阅读") {
                                expandedReader = !expandedReader
                            }
                        }
                        DetailCompactAction("复制正文") {
                            clipboard.setText(AnnotatedString(snapshot))
                            vm.toast("已复制 Markdown 正文")
                        }
                        val translateLabel = when {
                            vm.translating -> {
                                val (done, total) = vm.translateStep
                                if (total > 0) "翻译中 $done/$total 段" else "翻译中…"
                            }
                            translation == null -> "译成中文"
                            else -> "看译文"
                        }
                        DetailCompactAction(translateLabel, busy = vm.translating, enabled = !vm.busy && !vm.translating) {
                            if (translation == null) vm.translate(item) else showTranslated = true
                        }
                        if (canFetch) {
                            DetailCompactAction(if (fetchingSnapshot) "抓取中…" else "更新快照", busy = fetchingSnapshot, enabled = !vm.busy && !fetchingSnapshot) {
                                vm.captureSnapshot(item)
                            }
                        }
                        DetailCompactAction("删除快照", destructive = true) { vm.removeSnapshot(item.id) }
                    }
                }
            }

            // 3. 个人批注引用卡（左侧朱砂竖线 + 柔和浅底，不再裸排）
            if (item.notes.isNotBlank()) {
                val accent = MaterialTheme.colorScheme.primary
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .drawBehind {
                            val stroke = 3.dp.toPx()
                            drawLine(accent, Offset(stroke / 2f, 8.dp.toPx()), Offset(stroke / 2f, size.height - 8.dp.toPx()), stroke)
                        }
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("我的一句", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    SelectionContainer {
                        Text(
                            item.notes,
                            Modifier.fillMaxWidth().defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clickable(onClick = onEdit),
                            fontFamily = ReadingSerif,
                            fontSize = 16.sp,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            } else {
                DetailCompactAction("添加备注", onClick = onEdit)
            }

            // 4. 封面与页面描述
            val cover = rememberLoadedImage(item.image, enabled = showCover && canFetch)
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = "封面图",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio((cover.width.toFloat() / cover.height).coerceIn(0.8f, 2.2f))
                        .clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop
                )
            }

            if (item.summary.isNotBlank()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        if (item.fetchedAt > 0) "页面描述 · 抓取于 ${Stamp.date(item.fetchedAt)}" else "页面描述",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Text(item.summary, fontFamily = ReadingSerif, fontSize = 16.sp, lineHeight = 28.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                    if (canFetch) {
                        DetailCompactAction(if (fetching) "抓取中…" else if (item.fetchedAt > 0) "重新抓取" else "抓取页面信息", busy = fetching) {
                            showCover = true
                            vm.fetch(item)
                        }
                    }
                }
            } else if (canFetch) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DetailCompactAction(if (fetching) "抓取中…" else "抓取页面信息", busy = fetching) {
                        showCover = true
                        vm.fetch(item)
                    }
                    if (snapshot == null) {
                        DetailCompactAction(if (fetchingSnapshot) "正文提取与重排中…" else "提取正文快照", busy = fetchingSnapshot) {
                            vm.captureSnapshot(item)
                        }
                    }
                }
            }

            if (snapshot == null && canFetch && item.summary.isNotBlank()) {
                DetailCompactAction(if (fetchingSnapshot) "正文提取与重排中…" else "提取正文快照", busy = fetchingSnapshot) {
                    vm.captureSnapshot(item)
                }
            }

            // 5. AI 阅读提要与对话面板（独立清晰卡片容器）
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            ) {
                Box(Modifier.padding(14.dp)) {
                    AnalysisPanel(vm, "b-${item.id}")
                }
            }

            // 6. 原网址与危险删除入口置于最末
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.url,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                DetailCompactAction("删除这条收藏", destructive = true, enabled = !vm.busy, onClick = onDelete)
            }
        }
        }

        // 7. 沉底单手阅读操作栏（方案 B 核心：大拇指一键标已读、归档、打开原文；窄屏大字号自动收敛左侧次要动作保证主按钮完整）
        val compactBottomBar = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.5f
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .navigationBarsPadding()
        ) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (compactBottomBar) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleRead(item)
                        },
                        enabled = !vm.busy,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Glyph.Check,
                            if (item.read) "标为未读" else "标为已读",
                            Modifier.size(20.dp),
                            tint = if (item.read) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleArchived(item)
                        },
                        enabled = !vm.busy,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Glyph.Archive,
                            if (item.archived) "移出归档" else "收进归档",
                            Modifier.size(20.dp),
                            tint = if (item.archived) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onOpen,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text("打开原文", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp))
                        Icon(Glyph.External, null, Modifier.size(15.dp))
                    }
                } else {
                    TextButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleRead(item)
                        },
                        enabled = !vm.busy,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Glyph.Check, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (item.read) "已读" else "标已读", fontSize = 13.sp, maxLines = 1)
                    }

                    TextButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleArchived(item)
                        },
                        enabled = !vm.busy,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Glyph.Archive, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (item.archived) "已归档" else "收进归档", fontSize = 13.sp, maxLines = 1)
                    }

                    Spacer(Modifier.weight(1f))

                    Button(
                        onClick = onOpen,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text("打开原文", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Icon(Glyph.External, null, Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailCompactAction(
    text: String,
    busy: Boolean = false,
    enabled: Boolean = !busy,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = tint)
    }
}

@Composable
private fun QuietChoice(items: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { label ->
            UnderlineTabItem(
                label = label,
                selected = label == selected,
                onClick = { onSelect(label) },
                modifier = Modifier.padding(end = 12.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                selectedWeight = FontWeight.SemiBold
            )
        }
    }
}

/** 快照里独立成行的图片：`![alt](https://…)`。混在句子里的图片链接仍按原文显示。 */
private val snapshotImageLine = Regex("^!\\[(.*?)]\\((https?://[^)\\s]+)\\)$")

@Composable
internal fun SnapshotMarkdownViewer(
    markdown: String,
    expanded: Boolean,
    showImages: Boolean
) {
    if (!expanded) {
        Text(
            text = markdown.lineSequence().filterNot { snapshotImageLine.matches(it.trim()) }.joinToString("\n"),
            fontFamily = ReadingSerif,
            fontSize = 16.sp,
            lineHeight = 28.sp,
            maxLines = 8,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val lines = markdown.lines()
            var inCode = false
            val codeLines = mutableListOf<String>()

            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("```")) {
                    if (inCode) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = codeLines.joinToString("\n"),
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(10.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        codeLines.clear()
                        inCode = false
                    } else {
                        inCode = true
                    }
                    continue
                }
                if (inCode) {
                    codeLines.add(line)
                    continue
                }
                if (trimmed.isBlank()) {
                    Spacer(Modifier.height(4.dp))
                    continue
                }
                val imageLine = snapshotImageLine.matchEntire(trimmed)
                if (imageLine != null) {
                    if (showImages) {
                        val loaded = rememberLoadedImage(imageLine.groupValues[2])
                        if (loaded != null) {
                            Image(
                                bitmap = loaded,
                                contentDescription = imageLine.groupValues[1].ifBlank { "正文图片" },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio((loaded.width.toFloat() / loaded.height).coerceIn(0.5f, 3f))
                                    .clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                    continue
                }

                when {
                    trimmed.startsWith("# ") -> {
                        Text(
                            text = trimmed.removePrefix("# ").trim(),
                            fontFamily = ReadingSerif,
                            fontSize = 20.sp,
                            lineHeight = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    trimmed.startsWith("## ") -> {
                        Text(
                            text = trimmed.removePrefix("## ").trim(),
                            fontFamily = ReadingSerif,
                            fontSize = 18.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    trimmed.startsWith("### ") || trimmed.startsWith("#### ") -> {
                        val header = trimmed.replace(Regex("^#{3,4}\\s*"), "")
                        Text(
                            text = header,
                            fontFamily = ReadingSerif,
                            fontSize = 17.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    trimmed.startsWith("> ") -> {
                        Row(Modifier.fillMaxWidth()) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(22.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(1.dp))
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = trimmed.removePrefix("> ").trim(),
                                fontFamily = ReadingSerif,
                                fontSize = 16.sp,
                                lineHeight = 27.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                "•",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = trimmed.drop(2).trim(),
                                fontFamily = ReadingSerif,
                                fontSize = 16.sp,
                                lineHeight = 27.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = trimmed,
                            fontFamily = ReadingSerif,
                            fontSize = 16.sp,
                            lineHeight = 28.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
