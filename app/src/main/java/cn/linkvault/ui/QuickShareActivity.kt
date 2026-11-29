package cn.linkvault

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 零打断透明分享接收入口：
 * 从微信 / X / 浏览器点「分享 → 链藏」后静默入库，仅在屏幕底部浮出轻量提示条（2.6 秒自动退回原应用），
 * 点击「补标签」才跳转主应用编辑页。
 */
class QuickShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        if (incoming == null) {
            finish()
            return
        }
        setContent {
            val dark = resolveDarkTheme(QuickShareHandler.themePreference(application), isSystemInDarkTheme())
            var outcome by remember { mutableStateOf<QuickShareOutcome?>(null) }

            LaunchedEffect(Unit) {
                val result = QuickShareHandler.handle(application, incoming)
                if (result is QuickShareOutcome.NeedsFullApp) {
                    val forward = Intent(this@QuickShareActivity, MainActivity::class.java).apply {
                        action = incoming.action
                        type = incoming.type
                        putExtras(incoming)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    startActivity(forward)
                    finish()
                    return@LaunchedEffect
                }
                outcome = result
                delay(2_600)
                if (!isFinishing) finish()
            }

            VaultTheme(dark) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(onClick = { finish() })
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val current = outcome
                    if (current != null) {
                        val shape = RoundedCornerShape(16.dp)
                        Surface(
                            shape = shape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 8.dp,
                            modifier = Modifier
                                .widthIn(max = FeedMaxWidth)
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Glyph.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    val headline = when (current) {
                                        is QuickShareOutcome.SavedLink -> if (current.existed) "已在链藏中" else "已收录到链藏"
                                        is QuickShareOutcome.SavedNote -> "已存为随手笔记"
                                        is QuickShareOutcome.NeedsFullApp -> ""
                                    }
                                    Text(headline, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                    if (current is QuickShareOutcome.SavedLink && current.title.isNotBlank()) {
                                        Text(
                                            current.title,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (current is QuickShareOutcome.SavedLink) {
                                    TextButton(
                                        onClick = {
                                            val editIntent = Intent(this@QuickShareActivity, MainActivity::class.java).apply {
                                                putExtra(QuickShareHandler.EXTRA_EDIT_BOOKMARK_ID, current.bookmarkId)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                            }
                                            startActivity(editIntent)
                                            finish()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("补标签", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
