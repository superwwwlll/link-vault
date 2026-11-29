@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package cn.linkvault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun TagsPage(vm: VaultViewModel, onOpenDrawer: (() -> Unit)? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(TagSort.COUNT) }
    var sortMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var mergeSource by remember { mutableStateOf<String?>(null) }
    var mergeDestination by remember { mutableStateOf<String?>(null) }
    var mergeQuery by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    val totals = Links.tagTotals(vm.items)
    val visible = visibleTags(totals, query, sort)

    BackHandler(enabled = renameTarget != null || mergeSource != null) {
        if (!vm.busy) { renameTarget = null; mergeSource = null }
    }
    renameTarget?.let { tag ->
        val existing = totals.firstOrNull { Links.tagKey(it.first) == Links.tagKey(renameValue) && Links.tagKey(it.first) != Links.tagKey(tag) }?.first
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            PageToolbar(if (existing == null) "重命名标签" else "合并到已有标签", { if (!vm.busy) renameTarget = null }) {
                TextButton(
                    onClick = { vm.renameTag(tag, existing ?: renameValue); renameTarget = null },
                    enabled = !vm.busy && validTagRename(tag, renameValue),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text(if (existing == null) "重命名" else "确认合并", fontSize = 17.sp) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("原标签：$tag", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                if (existing != null) Text("不删除收藏。", fontSize = 15.sp, lineHeight = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextField(renameValue, { renameValue = it.take(VaultLimits.MAX_TAGS_CHARS) }, label = { Text("新标签名") },
                    enabled = !vm.busy, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 4,
                    shape = RoundedCornerShape(10.dp), colors = quietFillColors())
                TextButton(onClick = { renameTarget = null }, enabled = !vm.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("取消", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
                }
            }
        }
        return
    }
    mergeSource?.let { source ->
        val candidates = visibleTags(totals.filterNot { Links.tagKey(it.first) == Links.tagKey(source) }, mergeQuery, TagSort.NAME)
        val destination = mergeDestination?.takeIf { chosen -> totals.any { Links.tagKey(it.first) == Links.tagKey(chosen) } }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            PageToolbar("合并标签", { if (!vm.busy) mergeSource = null }) {
                TextButton(
                    onClick = { destination?.let { vm.renameTag(source, it); mergeSource = null } },
                    enabled = !vm.busy && destination != null,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("确认合并", fontSize = 17.sp) }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("原标签：$source", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    TextField(mergeQuery, { mergeQuery = it.take(VaultLimits.MAX_TAGS_CHARS) }, label = { Text("查找目标标签") }, singleLine = true,
                        enabled = !vm.busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), colors = quietFillColors())
                }
                if (candidates.isEmpty()) item { Text("没有匹配的标签", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(candidates, key = { Links.tagKey(it.first) }) { (target, count) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !vm.busy) { mergeDestination = target },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(target, Modifier.weight(1f), fontSize = 17.sp, fontWeight = if (destination == target) FontWeight.SemiBold else FontWeight.Normal, color = if (destination == target) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("$count 条", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    Text(if (destination == null) "尚未选择" else "将「$source」合并到「$destination」", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    TextButton(onClick = { mergeSource = null }, enabled = !vm.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("取消", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
                    }
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    if (searchExpanded) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth()) {
                SearchBox(
                    query, { query = it.take(VaultLimits.MAX_TAGS_CHARS) }, "查找标签",
                    Modifier.fillMaxWidth(),
                    onExpandedChange = { searchExpanded = it }, initiallyExpanded = true
                )
            }
        }
    } else {
        FlomoTopBar(
            title = "标签",
            onOpenDrawer = onOpenDrawer,
            trailing = {
                IconButton(onClick = { searchExpanded = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Glyph.Search, "展开搜索", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onBackground)
                }
            }
        )
    }
    val tagCount = if (query.isEmpty()) "${totals.size} 个标签" else "${visible.size} / ${totals.size} 个标签"
    val stackSort = LocalDensity.current.fontScale >= 1.7f
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (stackSort) Column(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth().padding(start = 16.dp, end = 8.dp)) {
            Text(tagCount, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.align(Alignment.End)) {
                TextButton(onClick = { sortMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("排序：${sort.label}", color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    TagSort.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = { sort = option; sortMenu = false })
                    }
                }
            }
        } else Row(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tagCount, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box {
                TextButton(onClick = { sortMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("排序：${sort.label}", color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    TagSort.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = { sort = option; sortMenu = false })
                    }
                }
            }
        }
    }

    if (visible.isEmpty()) {
        EmptyState(Glyph.Tag, if (totals.isEmpty()) "暂无标签" else "没有匹配的标签")
    } else LazyColumn(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.weight(1f).fillMaxWidth().testTag("tags-list"),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(visible, key = { Links.tagKey(it.first) }) { (tag, count) ->
            var menu by remember { mutableStateOf(false) }
            val shape = RoundedCornerShape(14.dp)
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .widthIn(max = FeedMaxWidth)
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { vm.tag(tag) }.padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        tag,
                        Modifier.weight(1f).padding(top = 14.dp, bottom = 10.dp, end = 8.dp),
                        fontWeight = FontWeight.Medium,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("$count 条", Modifier.padding(top = 16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp), enabled = !vm.busy) {
                            Icon(Glyph.More, "标签操作：$tag", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("重命名") }, leadingIcon = { Icon(Glyph.Edit, null, Modifier.size(18.dp)) },
                                onClick = { menu = false; renameValue = tag; renameTarget = tag }
                            )
                            DropdownMenuItem(
                                text = { Text("合并到…") }, enabled = totals.size > 1,
                                onClick = { menu = false; mergeDestination = null; mergeQuery = ""; mergeSource = tag }
                            )
                            DropdownMenuItem(
                                text = { Text("删除标签", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Glyph.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; deleteTarget = tag }
                            )
                        }
                    }
                }
            }
        }
    }
    }

    deleteTarget?.let { tag ->
        AlertDialog(
            onDismissRequest = { if (!vm.busy) deleteTarget = null },
            icon = { Icon(Glyph.Tag, null) },
            title = { Text("删除标签「$tag」？") },
            text = { Text("不删除收藏。", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { vm.deleteTag(tag); deleteTarget = null }, enabled = !vm.busy) { Text("删除标签", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }, enabled = !vm.busy) { Text("取消") } }
        )
    }
}
