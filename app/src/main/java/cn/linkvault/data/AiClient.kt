package cn.linkvault

import org.json.JSONObject

/**
 * 通用 OpenAI 兼容连接配置（消除阅读助手反向依赖 `Translate.Config` 的概念倒置）。
 */
internal data class AiConfig(val endpoint: String, val apiKey: String, val model: String) {
    val ready: Boolean get() = apiKey.isNotBlank() && endpoint.startsWith("https://", true)
}

internal data class AiProvider(
    val id: String,
    val name: String,
    val endpoint: String,
    val model: String,
    val console: String,
    val note: String = ""
)

/** 官方 OpenAI 兼容服务商预设与请求体适配。 */
internal object AiProviders {
    val presets = listOf(
        AiProvider("deepseek", "DeepSeek", "https://api.deepseek.com/chat/completions", "deepseek-flash", "https://platform.deepseek.com/", "在官方平台创建 API Key，API 用量单独计费。"),
        AiProvider("zhipu", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4/chat/completions", "glm-5.3", "https://bigmodel.cn/", "使用通用 API；编码套餐的专属接口不适用于此阅读助手。"),
        AiProvider("qwen", "通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", "qwen-plus", "https://bailian.console.aliyun.com/", "预设为北京地域兼容地址，请使用北京地域 API Key；也可改成业务空间专属域名。"),
        AiProvider("kimi", "Kimi", "https://api.moonshot.cn/v1/chat/completions", "kimi-k3", "https://platform.kimi.com/", "API 开通与聊天会员分开，实际可用模型以账户权限为准。"),
        AiProvider("siliconflow", "硅基流动", "https://api.siliconflow.cn/v1/chat/completions", "deepseek-ai/DeepSeek-V4-Flash", "https://cloud.siliconflow.cn/", "模型权限与价格以平台为准，可手动修改模型名。"),
        AiProvider("openai", "OpenAI", Translate.DEFAULT_ENDPOINT, Translate.DEFAULT_MODEL, "https://platform.openai.com/"),
        AiProvider("custom", "自定义", "", "", "")
    )

    val default: AiProvider get() = presets.first()

    fun detect(endpoint: String): AiProvider =
        presets.firstOrNull { it.endpoint == endpoint } ?: presets.last()

    fun fingerprint(config: AiConfig): String =
        Hashes.sha256Hex("${config.endpoint}\n${config.model}\n${config.apiKey}")

    fun adapt(config: AiConfig, body: JSONObject): JSONObject {
        when (Links.rawHost(config.endpoint)) {
            "api.deepseek.com", "open.bigmodel.cn" -> body.put("thinking", JSONObject().put("type", "disabled"))
            "dashscope.aliyuncs.com", "api.siliconflow.cn" -> body.put("enable_thinking", false)
            "api.moonshot.cn" -> {
                body.remove("temperature")
                if (config.model.startsWith("kimi-k3")) body.put("reasoning_effort", "low")
            }
        }
        return body
    }
}

/**
 * OpenAI Chat Completions 响应协议的唯一标准解析器。
 */
internal object AiClient {
    fun parseChatReply(
        rawJson: String,
        serviceLabel: String,
        rejectLengthFinish: Boolean
    ): String {
        val root = runCatching { JSONObject(rawJson) }
            .getOrElse { error("${serviceLabel}返回的不是 JSON，请检查接口地址") }
        root.optJSONObject("error")?.let {
            val message = it.optString("message").trim().ifBlank { "未知错误" }
            error("${serviceLabel}报错：${message.take(200)}")
        }
        val choices = root.optJSONArray("choices")
            ?: error("${serviceLabel}返回里没有 choices 字段，这个接口可能不兼容 OpenAI 格式")
        require(choices.length() > 0) { "${serviceLabel}返回了空结果" }
        val choice = choices.optJSONObject(0) ?: error("${serviceLabel}返回格式异常")
        if (rejectLengthFinish) {
            require(choice.optString("finish_reason") != "length") { "AI 输出达到上限，请缩短提示词后重试" }
        }
        val content = choice.optJSONObject("message")?.optString("content").orEmpty().trim()
        require(content.isNotEmpty()) { "${serviceLabel}没有返回有效内容" }
        return content
    }

    /** 解析单帧 OpenAI SSE `data:` JSON，返回本帧增量文本或 null（角色帧/空帧）。 */
    fun parseStreamDelta(payload: String, serviceLabel: String = "AI 服务"): String? {
        val root = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        root.optJSONObject("error")?.let {
            val message = it.optString("message").trim().ifBlank { "未知错误" }
            error("${serviceLabel}报错：${message.take(200)}")
        }
        val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return null
        if (choice.optString("finish_reason") == "length") {
            error("AI 输出达到上限，请缩短提示词后重试")
        }
        val delta = choice.optJSONObject("delta")?.optString("content").orEmpty()
        return delta.ifEmpty { null }
    }
}
