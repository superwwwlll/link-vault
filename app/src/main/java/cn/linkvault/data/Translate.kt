package cn.linkvault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一键翻译：调用用户自己配置的 OpenAI 兼容接口。
 *
 * 协议适配与响应解析统一复用 [AiProviders] 与 [AiClient]。
 */
internal object Translate {
    const val DEFAULT_ENDPOINT = "https://api.openai.com/v1/chat/completions"
    const val DEFAULT_MODEL = "gpt-4o-mini"
    const val CHUNK_CHARS = 2_400
    const val MAX_CHARS = 24_000
    private const val MAX_CONCURRENCY = 2

    val SYSTEM = "把用户给出的 Markdown 翻译成简体中文。保留原有结构：标题层级、列表、引用、表格、代码块" +
        "与 ![图片](链接) 的写法，代码块内的内容、链接地址和专有名词原样保留。只输出译文，不要解释。"

    /** 单测与截图接缝。 */
    @Volatile
    var transport: (endpoint: String, apiKey: String, body: String) -> String =
        { endpoint, key, body -> Net.post(endpoint, key, body) }

    fun request(config: AiConfig, chunk: String): String = AiProviders.adapt(config, JSONObject().apply {
        put("model", config.model.trim())
        put("temperature", 0)
        put(
            "messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", SYSTEM))
                .put(JSONObject().put("role", "user").put("content", chunk))
        )
    }).toString()

    fun reply(json: String): String =
        AiClient.parseChatReply(json, serviceLabel = "翻译服务", rejectLengthFinish = false)

    fun chunks(source: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) out.add(current.toString().trim())
            current.setLength(0)
        }
        source.split("\n\n").forEach { block ->
            var rest = block
            while (rest.length > CHUNK_CHARS) {
                val room = CHUNK_CHARS - current.length - 2
                if (room > 0) {
                    current.append(rest.take(room))
                    rest = rest.drop(room)
                }
                flush()
            }
            if (current.isNotEmpty() && current.length + rest.length + 2 > CHUNK_CHARS) flush()
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(rest)
        }
        flush()
        return out.filter { it.isNotBlank() }
    }

    suspend fun translate(config: AiConfig, source: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): String {
        require(config.ready) { "先填好接口地址和密钥" }
        val body = source.take(MAX_CHARS)
        val parts = chunks(body)
        require(parts.isNotEmpty()) { "没有可翻译的正文" }
        val gate = Semaphore(MAX_CONCURRENCY)
        val progressLock = Mutex()
        var done = 0
        val translated = coroutineScope {
            parts.map { chunk ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        currentCoroutineContext().ensureActive()
                        val raw = transport(config.endpoint, config.apiKey, request(config, chunk))
                        currentCoroutineContext().ensureActive()
                        val text = reply(raw)
                        progressLock.withLock { onProgress(++done, parts.size) }
                        text
                    }
                }
            }.awaitAll()
        }
        val out = StringBuilder(translated.joinToString("\n\n"))
        if (source.length > MAX_CHARS) {
            out.append("\n\n").append("（原文 ${source.length} 字，只翻译了前 $MAX_CHARS 字）")
        }
        return out.toString()
    }
}
