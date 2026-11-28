@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package cn.linkvault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun EditorPage(vm: VaultViewModel, draft: Draft, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        PageToolbar(if (draft.id == 0L) "新建收藏" else "编辑收藏", onBack)

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            vm.notice?.let { noticeText ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        noticeText,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    EditorCaption("链接地址")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { vm.pasteFromClipboard(context) },
                            enabled = !vm.busy,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("粘贴并提取", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }
                        if (draft.url.isNotBlank()) {
                            TextButton(
                                onClick = { vm.extractText(draft.url) },
                                enabled = !vm.busy,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) { Text("从输入中提取", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }
                        }
                    }
                }
                EditorField(
                    value = draft.url,
                    onChange = { vm.edit(draft.copy(url = it.take(VaultLimits.MAX_URL_CHARS))) },
                    placeholder = "https://example.com/article（支持直接粘贴整段分享文字）",
                    enabled = !vm.busy,
                    minLines = 2,
                    maxLines = 4
                )
            }

            if (vm.detected.size > 1) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "检测到共 ${vm.detected.size} 条链接",
                            Modifier.weight(1f),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        TextButton(
                            onClick = vm::saveAllDetected,
                            enabled = !vm.busy,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text("把 ${vm.detected.size} 条全部收藏", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val autoHint = if (draft.title.isBlank() && draft.url.isNotBlank()) {
                    Links.readable(draft.url).takeIf { it.isNotEmpty() }?.let { "留空自动用：$it" }.orEmpty()
                } else ""
                EditorCaption("标题", trailing = autoHint)
                EditorField(
                    value = draft.title,
                    onChange = { vm.edit(draft.copy(title = it.take(VaultLimits.MAX_TITLE_CHARS))) },
                    placeholder = "可选，留空将自动从链接或网页补齐",
                    enabled = !vm.busy,
                    minLines = 1,
                    maxLines = 3
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorCaption("备注")
                EditorField(
                    value = draft.notes,
                    onChange = { vm.edit(draft.copy(notes = it.take(VaultLimits.MAX_BOOKMARK_NOTES_CHARS))) },
                    placeholder = "记一句为什么值得留（可选）",
                    enabled = !vm.busy,
                    minLines = 3,
                    maxLines = 7
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorCaption("标签")
                TagInput(vm, draft)
            }
        }

        // 底部随输入法抬升的单手拇指保存栏（全屏唯一实心主按钮）
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .imePadding()
                .navigationBarsPadding()
        ) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = !vm.busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 84.dp, minHeight = 48.dp)
                ) {
                    Text("取消", fontSize = 15.sp)
                }
                Button(
                    onClick = vm::save,
                    enabled = !vm.busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                ) {
                    Text(if (vm.busy) "保存中…" else "保存收藏", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun EditorCaption(text: String, trailing: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (trailing.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                trailing,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EditorField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    minLines: Int = 1,
    maxLines: Int = 3
) {
    TextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else null,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
        minLines = minLines,
        maxLines = maxLines,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 22.sp),
        shape = RoundedCornerShape(10.dp),
        colors = quietFillColors()
    )
}
