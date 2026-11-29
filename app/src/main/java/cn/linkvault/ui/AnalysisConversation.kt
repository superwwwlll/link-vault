package cn.linkvault

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val quickFollowUps = listOf(
    "用大白话讲透核心观点",
    "有哪些局限或反例？",
    "和我关注方向怎么结合？"
)

/** 只读取本机记录；进入、展开总结、滚动历史都不会触发请求。 */
@Composable
internal fun AnalysisConversationPage(vm: VaultViewModel, key: String, onBack: () -> Unit) {
    val ai = vm.analysis
    LaunchedEffect(key) { ai.load(key) }
    val record = ai.records[key]
    val state = ai.states[key]
    val liveReply = ai.streaming[key]
    val error = ai.errors[key]
    val id = key.substringAfter('-').toLongOrNull()
    // 不读取私密笔记标题，也不把展示信息添加到请求中。
    val title = if (key.startsWith("b-")) vm.items.firstOrNull { it.id == id }?.title
        else vm.notes.rows.firstOrNull { it.id == id && !it.secret }?.heading
    val draft = vm.conversationDraft(key)
    val question = draft.question
    var summaryExpanded by rememberSaveable(key) { mutableStateOf(false) }
    val pendingQuestion = draft.pendingQuestion
    val baselineSize = draft.baselineSize
    val messages = record?.messages.orEmpty()
    val history = messages.drop(1)
    val listState = rememberLazyListState()

    fun send(text: String) {
        val sent = text.trim()
        if (sent.isEmpty() || record == null || state != null || !vm.aiVerified) return
        vm.beginConversationQuestion(key, sent, messages.size)
        ai.run(key, sent)
    }

    LaunchedEffect(key, messages, state, error) {
        val sent = pendingQuestion
        if (sent != null && analysisReplyWasSaved(messages, baselineSize, sent)) {
            vm.finishConversationQuestion(key, succeeded = true)
        } else if (sent != null && state == null) {
            // 失败/取消不自动重发，不清除草稿，也不重复插入历史。
            vm.finishConversationQuestion(key, succeeded = false)
        }
    }
    LaunchedEffect(key, history.size, pendingQuestion, liveReply != null) {
        // 定位最新答案的开头，而非长答案底部；旧消息仍可向上滚动访问。
        if (pendingQuestion != null && state != null) listState.animateScrollToItem(history.size + 1)
        else if (history.isNotEmpty()) listState.animateScrollToItem(history.size)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).imePadding()) {
        PageToolbar("AI 对话", onBack, subtitle = title?.takeIf { it.isNotBlank() } ?: "这篇内容")
        LazyColumn(
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("analysis-conversation-history"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "summary") {
                Column(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { summaryExpanded = !summaryExpanded }, enabled = record != null,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text(if (summaryExpanded) "收起原总结" else "查看原总结") }
                    if (summaryExpanded && record != null) {
                        Text("原总结 · ${record.template}", fontWeight = FontWeight.SemiBold)
                        SelectionContainer { SnapshotMarkdownViewer(messages.firstOrNull()?.text.orEmpty(), expanded = true, showImages = false) }
                        if (record.sourceChars > VaultLimits.MAX_ANALYSIS_SOURCE_CHARS) Text("材料 ${record.sourceChars} 字，仅分析前 ${VaultLimits.MAX_ANALYSIS_SOURCE_CHARS} 字。",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (history.isEmpty() && pendingQuestion == null && state == null && record != null && vm.aiVerified) {
                item(key = "quick-prompts") {
                    Column(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("快捷追问", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            quickFollowUps.forEach { preset ->
                                TagChip(
                                    text = preset,
                                    onClick = { send(preset) },
                                    contentAlignment = Alignment.CenterStart
                                )
                            }
                        }
                    }
                }
            }
            itemsIndexed(history, key = { index, _ -> "message-$index" }) { _, message ->
                Box(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth()) {
                    AnalysisConversationMessage(message)
                }
            }
            if (pendingQuestion != null && state != null) item(key = "pending") {
                Box(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth()) {
                    AnalysisConversationMessage(AnalysisMessage("user", pendingQuestion!!), pending = true)
                }
            }
            if (!liveReply.isNullOrBlank() && state != null) item(key = "streaming") {
                Box(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth()) {
                    AnalysisConversationMessage(AnalysisMessage("assistant", liveReply), pending = true)
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .testTag("analysis-conversation-composer"),
            contentAlignment = Alignment.Center
        ) {
            Column(Modifier.widthIn(max = FeedMaxWidth).fillMaxWidth()) {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(state, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { ai.cancel(key); vm.finishConversationQuestion(key, succeeded = false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("停止生成") }
                        }
                    }
                    if (error != null) Text(error, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (!vm.aiVerified) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("AI 接口未验证", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, maxLines = 2)
                        TextButton(onClick = { vm.openSettings("AI 接口") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("去设置") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextField(question, { vm.conversationQuestion(key, it) }, label = { Text("追问") },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.weight(1f).testTag("analysis-conversation-input"), minLines = 1, maxLines = 4, enabled = state == null,
                            shape = RoundedCornerShape(10.dp), colors = quietFillColors())
                        IconButton(onClick = { send(question) }, enabled = record != null && state == null && question.isNotBlank() && vm.aiVerified,
                            modifier = Modifier.size(48.dp)) { Icon(Glyph.Next, "发送追问", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }
    }
}

/** 按本次发送前的消息边界判断，旧历史里同一句问题不能误清草稿。 */
internal fun analysisReplyWasSaved(messages: List<AnalysisMessage>, baselineSize: Int, question: String): Boolean =
    baselineSize >= 1 && messages.size == baselineSize + 2 &&
        messages[baselineSize] == AnalysisMessage("user", question) &&
        messages[baselineSize + 1].role == "assistant" && messages[baselineSize + 1].text.isNotBlank()

@Composable
private fun AnalysisConversationMessage(message: AnalysisMessage, pending: Boolean = false) {
    val user = message.role == "user"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            when {
                user && pending -> "我 · 等待回答"
                user -> "我"
                pending -> "AI · 正在生成"
                else -> "AI"
            },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (user) {
            val fill = if (LocalVaultDark.current) NightFill else DayFill
            SelectionContainer {
                Text(message.text, Modifier.background(fill, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 17.sp, lineHeight = 24.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        } else {
            // 长回答采用文章宽度，不挤进狭窄气泡；Markdown 与详情总结使用同一渲染器。
            SelectionContainer { SnapshotMarkdownViewer(message.text, expanded = true, showImages = false) }
        }
    }
}
