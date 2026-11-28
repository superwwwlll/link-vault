package cn.linkvault

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent

/** 一条刚进来的待收藏内容：正文、系统已经附带的标题、以及可能带标题的 HTML 片段。 */
data class Shared(val text: String, val title: String = "", val html: String = "")

/**
 * 系统分享与剪贴板采集的唯一入口。
 *
 * 离线提取 EXTRA_SUBJECT / EXTRA_TITLE / EXTRA_HTML_TEXT 与剪贴板 HTML，无需联网即可补齐标题。
 */
object Capture {
    private const val EXTRA_TITLE = "android.intent.extra.TITLE"
    private const val EXTRA_HTML_TEXT = "android.intent.extra.HTML_TEXT"
    private const val MAX_TEXT = VaultLimits.MAX_URL_CHARS
    private const val MAX_HTML = VaultLimits.MAX_HTML_CHARS

    fun fromShare(intent: Intent?): Shared? {
        if (intent == null) return null
        val type = intent.type.orEmpty()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                if (type.isNotEmpty() && type != "text/plain" && type != "text/html") null
                else build(charSequence(intent, Intent.EXTRA_TEXT), intent)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (type.isNotEmpty() && type != "text/plain" && type != "text/html") return null
                val list = textList(intent) ?: return null
                if (list.isEmpty()) null else build(list.joinToString("\n"), intent)
            }
            Intent.ACTION_PROCESS_TEXT -> build(charSequence(intent, Intent.EXTRA_PROCESS_TEXT), intent)
            else -> null
        }
    }

    private fun build(body: CharSequence?, intent: Intent): Shared? {
        val text = body?.toString().orEmpty().take(MAX_TEXT)
        val html = charSequence(intent, EXTRA_HTML_TEXT)?.toString().orEmpty().take(MAX_HTML)
        if (text.isBlank() && html.isBlank()) return null
        val title = Links.titleFromShared(
            charSequence(intent, Intent.EXTRA_SUBJECT)?.toString() ?: charSequence(intent, EXTRA_TITLE)?.toString()
        )
        return Shared(text, title, html)
    }

    private fun charSequence(intent: Intent, name: String): CharSequence? =
        runCatching { intent.getCharSequenceExtra(name) }.getOrNull()

    private fun textList(intent: Intent): List<String>? = runCatching {
        val raw = intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT) ?: return@runCatching null
        raw.map { it.toString().take(MAX_TEXT) }
    }.getOrNull()

    /** 一次读取剪贴板里的纯文本与 HTML 两种表示。 */
    fun clipboard(context: Context): Shared {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return Shared("")
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return Shared("")
        val texts = ArrayList<String>(clip.itemCount)
        val html = StringBuilder()
        for (index in 0 until clip.itemCount) {
            val item = clip.getItemAt(index) ?: continue
            item.text?.toString()?.let { texts += it }
            item.htmlText?.let { if (html.isNotEmpty()) html.append('\n'); html.append(it) }
        }
        return Shared(
            texts.joinToString("\n").take(MAX_TEXT),
            "",
            html.toString().take(MAX_HTML)
        )
    }

    /** 前台回到首页时单次嗅探剪贴板首项纯文本；无内容或读取受阻时返回 null。 */
    fun primaryClipPlainText(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        if (!manager.hasPrimaryClip()) return null
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }
}
