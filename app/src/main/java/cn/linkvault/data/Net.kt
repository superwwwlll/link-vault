package cn.linkvault

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import org.json.JSONObject

/**
 * 全仓唯一的 HTTP/HTTPS 网络传输内核（Single Source of Truth）。
 *
 * 安全不变量：
 * - 网页头部、离线正文与图片抓取强制 `https://`，最多跟随 3 跳 `https://` 重定向，不带 Cookie/Referer；
 * - 携带 Bearer 密钥的 AI 请求 [post] 强制**严格同源** `https://` 重定向，阻断跨域跳转泄露密钥；
 * - 应用内自更新清单与安装包下载通过 [streamGet] 复用统一连接管理与流清理。
 */
object Net {
    const val MAX_BYTES = 96 * 1024
    const val MAX_ARTICLE_BYTES = 384 * 1024
    const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    const val MAX_REPLY_BYTES = 512 * 1024
    const val TIMEOUT_MS = 12_000
    private const val POST_READ_TIMEOUT_MS = 60_000
    const val MAX_REDIRECTS = 3

    private val HTML_HEADERS = mapOf(
        "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1",
        "Accept-Encoding" to "gzip, deflate",
        "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8"
    )
    private val IMAGE_KEYS = listOf("og:image:secure_url", "og:image", "og:image:url", "twitter:image:src", "twitter:image")

    data class Head(val title: String, val description: String, val siteName: String, val image: String) {
        val isEmpty: Boolean get() = title.isEmpty() && description.isEmpty()
    }

    private enum class RedirectPolicy { HTTPS_ANY_HOST, HTTPS_SAME_ORIGIN }

    fun fetchHead(url: String): Head {
        require(Links.valid(url)) { "链接格式不合法" }
        require(url.startsWith("https://", true)) { "只能抓取 https 链接，明文 http 已禁用" }
        return executeHttps(
            initialUrl = url,
            headers = HTML_HEADERS + mapOf(
                "Range" to "bytes=0-${MAX_BYTES - 1}",
                "User-Agent" to "LinkVault/1.2 (local bookmark manager)"
            ),
            maxResponseBytes = MAX_BYTES,
            label = "服务器"
        ) { finalUrl, contentType, bytes ->
            parseHead(decode(bytes, charsetOf(contentType, bytes)), finalUrl)
        }
    }

    fun parseHead(html: String, baseUrl: String = ""): Head {
        val image = IMAGE_KEYS.firstNotNullOfOrNull { key ->
            Html.metaContent(html, listOf(key))
                ?.let { Links.absolute(baseUrl, it) }
                ?.takeIf { it.isNotEmpty() }
        }.orEmpty()
        return Head(
            title = Html.collapse((Html.metaContent(html, listOf("og:title", "twitter:title")) ?: Html.titleTag(html)).orEmpty()).take(VaultLimits.MAX_TITLE_CHARS),
            description = Html.collapse(Html.metaContent(html, listOf("og:description", "description", "twitter:description")).orEmpty()).take(300),
            siteName = Html.collapse(Html.metaContent(html, listOf("og:site_name", "application-name")).orEmpty()).take(60),
            image = image.take(VaultLimits.MAX_IMAGE_URL_CHARS)
        )
    }

    fun fetchArticle(url: String): String {
        require(Links.valid(url)) { "链接格式不合法" }
        require(url.startsWith("https://", true)) { "只能抓取 https 链接，明文 http 已禁用" }
        return executeHttps(
            initialUrl = url,
            headers = HTML_HEADERS + mapOf(
                "Range" to "bytes=0-${MAX_ARTICLE_BYTES - 1}",
                "User-Agent" to "LinkVault/1.3 (local bookmark manager; offline reader)"
            ),
            maxResponseBytes = MAX_ARTICLE_BYTES,
            label = "服务器"
        ) { finalUrl, contentType, bytes ->
            val html = decode(bytes, charsetOf(contentType, bytes))
            val article = Html.extractArticle(html, finalUrl)
            require(article.isNotBlank()) { "未能从页面提取到有效正文" }
            article
        }
    }

    fun fetchImage(url: String): ByteArray {
        require(Links.valid(url)) { "图片地址不合法" }
        require(url.startsWith("https://", true)) { "只加载 https 图片，明文 http 已禁用" }
        return executeHttps(
            initialUrl = url,
            headers = mapOf(
                "Accept" to "image/avif,image/webp,image/png,image/jpeg;q=0.9,*/*;q=0.1",
                "User-Agent" to "LinkVault/1.3 (local bookmark manager)"
            ),
            maxResponseBytes = MAX_IMAGE_BYTES,
            label = "图片服务器"
        ) { _, _, bytes -> bytes }
    }

    fun post(endpoint: String, apiKey: String, body: String): String {
        require(endpoint.startsWith("https://", true)) { "翻译接口必须走 https" }
        require(Links.valid(endpoint)) { "翻译接口地址不合法" }
        require(apiKey.isNotBlank()) { "还没有填写接口密钥" }
        return executeHttps(
            initialUrl = endpoint,
            method = "POST",
            readTimeoutMs = POST_READ_TIMEOUT_MS,
            redirectPolicy = RedirectPolicy.HTTPS_SAME_ORIGIN,
            headers = mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Accept" to "application/json",
                "Authorization" to "Bearer $apiKey",
                "User-Agent" to "LinkVault/1.4 (local bookmark manager)"
            ),
            requestBody = body.toByteArray(Charsets.UTF_8),
            maxResponseBytes = MAX_REPLY_BYTES,
            readErrorBody = true,
            label = "接口"
        ) { _, _, bytes ->
            String(bytes, Charsets.UTF_8)
        }
    }

    /**
     * 携带 Bearer 密钥的同源 HTTPS GET（用于云中转鉴权探活等受保护接口，拒绝明文 http 与跨域跳转）。
     */
    fun getAuthenticated(endpoint: String, bearerToken: String): String {
        require(endpoint.startsWith("https://", true)) { "中转地址必须走 https" }
        require(Links.valid(endpoint)) { "中转地址不合法" }
        require(bearerToken.isNotBlank()) { "还没有填写同步密钥" }
        return executeHttps(
            initialUrl = endpoint,
            method = "GET",
            readTimeoutMs = TIMEOUT_MS,
            redirectPolicy = RedirectPolicy.HTTPS_SAME_ORIGIN,
            headers = mapOf(
                "Accept" to "application/json",
                "Authorization" to "Bearer $bearerToken",
                "User-Agent" to "LinkVault/1.9 (local bookmark manager; relay-sync)"
            ),
            maxResponseBytes = MAX_REPLY_BYTES,
            readErrorBody = true,
            label = "中转服务"
        ) { _, _, bytes ->
            String(bytes, Charsets.UTF_8)
        }
    }

    /**
     * 携带 Bearer 密钥的同源 HTTPS POST（用于云中转书签批量推送，拒绝明文 http 与跨域跳转）。
     */
    fun postAuthenticated(endpoint: String, bearerToken: String, body: String): String {
        require(endpoint.startsWith("https://", true)) { "中转地址必须走 https" }
        require(Links.valid(endpoint)) { "中转地址不合法" }
        require(bearerToken.isNotBlank()) { "还没有填写同步密钥" }
        return executeHttps(
            initialUrl = endpoint,
            method = "POST",
            readTimeoutMs = 20_000,
            redirectPolicy = RedirectPolicy.HTTPS_SAME_ORIGIN,
            headers = mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Accept" to "application/json",
                "Authorization" to "Bearer $bearerToken",
                "User-Agent" to "LinkVault/1.9 (local bookmark manager; relay-sync)"
            ),
            requestBody = body.toByteArray(Charsets.UTF_8),
            maxResponseBytes = MAX_REPLY_BYTES,
            readErrorBody = true,
            label = "中转服务"
        ) { _, _, bytes ->
            String(bytes, Charsets.UTF_8)
        }
    }

    /**
     * 携带 Bearer 密钥的同源 HTTPS SSE 流式 POST（严格阻断跨域重定向泄露密钥）。
     * 若上游代理忽略 `stream: true` 返回普通 `application/json`，自动回调为单条完整 JSON 字符串。
     */
    fun postStream(
        endpoint: String,
        apiKey: String,
        body: String,
        onEvent: (payload: String, isSse: Boolean) -> Unit
    ) {
        require(endpoint.startsWith("https://", true)) { "AI 接口必须走 https" }
        require(Links.valid(endpoint)) { "AI 接口地址不合法" }
        require(apiKey.isNotBlank()) { "还没有填写接口密钥" }
        val originHost = Links.rawHost(endpoint)
        val payloadBytes = body.toByteArray(Charsets.UTF_8)
        var target = endpoint
        var hops = 0
        while (true) {
            val connection = (URL(target).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = POST_READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "text/event-stream, application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("User-Agent", "LinkVault/1.7 (local bookmark manager)")
                setRequestProperty("Connection", "close")
            }
            try {
                connection.outputStream.use { it.write(payloadBytes) }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    require(!location.isNullOrBlank()) { "接口返回了空的重定向地址" }
                    require(hops++ < MAX_REDIRECTS) { "接口重定向次数过多，已停止" }
                    val next = runCatching { URI(target).resolve(location) }.getOrNull()
                        ?: error("接口返回的重定向地址无法解析")
                    target = next.toString()
                    require(target.startsWith("https://", true) && Links.valid(target)) {
                        "接口重定向到了不安全或无效的地址，已停止"
                    }
                    val host = Links.rawHost(target)
                    require(host == originHost) { "接口跳转到了另一个域名（$host），为避免密钥外泄已停止" }
                    continue
                }
                if (code !in 200..299) {
                    val raw = connection.errorStream ?: connection.inputStream
                    val bytes = openStream(raw, connection.contentEncoding?.lowercase(Locale.ROOT).orEmpty())
                        .use { Streams.readAtMost(it, MAX_REPLY_BYTES) }
                    val text = String(bytes, Charsets.UTF_8)
                    val reason = runCatching { JSONObject(text).optJSONObject("error")?.optString("message")?.trim() }
                        .getOrNull().orEmpty()
                    error("接口返回 HTTP $code" + if (reason.isBlank()) "" else "：${reason.take(200)}")
                }
                val contentType = connection.contentType?.lowercase(Locale.ROOT).orEmpty()
                val stream = openStream(connection.inputStream, connection.contentEncoding?.lowercase(Locale.ROOT).orEmpty())
                if (!contentType.contains("text/event-stream")) {
                    val bytes = stream.use { Streams.readAtMost(it, MAX_REPLY_BYTES) }
                    onEvent(String(bytes, Charsets.UTF_8), false)
                    return
                }
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var totalChars = 0
                    val dataLines = StringBuilder()
                    fun flushEvent(): Boolean {
                        if (dataLines.isEmpty()) return false
                        val data = dataLines.toString().trim()
                        dataLines.setLength(0)
                        if (data.isEmpty()) return false
                        if (data == "[DONE]") return true
                        onEvent(data, true)
                        return false
                    }
                    while (true) {
                        val line = reader.readLine() ?: break
                        totalChars += line.length + 1
                        if (totalChars > MAX_REPLY_BYTES) break
                        if (line.isEmpty()) {
                            if (flushEvent()) break
                            continue
                        }
                        if (line.startsWith("data:")) {
                            val part = line.removePrefix("data:").trimStart()
                            if (part == "[DONE]") {
                                flushEvent()
                                break
                            }
                            if (dataLines.isNotEmpty()) dataLines.append('\n')
                            dataLines.append(part)
                        }
                    }
                    flushEvent()
                }
                return
            } catch (e: IOException) {
                throw IOException(e.message ?: "网络请求失败", e)
            } finally {
                connection.disconnect()
            }
        }
    }

    /**
     * 供自更新模块复用的受控流式读取入口（支持单测本地环回桩服务及 GitHub Releases CDN 跳转）。
     */
    internal fun <T> streamGet(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        accept: String,
        userAgent: String,
        block: (declaredLength: Long, input: InputStream) -> T
    ): T {
        fun isAllowedStreamUrl(candidate: String, allowLoopbackHttp: Boolean): Boolean {
            if (!Links.valid(candidate)) return false
            if (candidate.startsWith("https://", true)) return true
            if (!allowLoopbackHttp || !candidate.startsWith("http://", true)) return false
            val host = Links.rawHost(candidate)
            return host == "127.0.0.1" || host == "localhost"
        }
        val allowLoopback = url.startsWith("http://127.0.0.1", true) || url.startsWith("http://localhost", true)
        require(isAllowedStreamUrl(url, allowLoopback)) { "仅允许通过 HTTPS 获取远程资源" }
        var target = url
        var hops = 0
        while (true) {
            val connection = (URL(target).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Connection", "close")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    require(!location.isNullOrBlank()) { "服务器返回了空的重定向地址" }
                    require(hops++ < MAX_REDIRECTS) { "重定向次数过多，已停止" }
                    val next = runCatching { URI(target).resolve(location) }.getOrNull()
                        ?: error("服务器返回的重定向地址无法解析")
                    target = next.toString()
                    require(isAllowedStreamUrl(target, allowLoopback)) { "重定向到了不安全或无效的地址，已停止" }
                    continue
                }
                require(code in 200..299) { "服务器返回 HTTP $code" }
                return connection.inputStream.use { input ->
                    block(connection.contentLengthLong, input)
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun <T> executeHttps(
        initialUrl: String,
        method: String = "GET",
        readTimeoutMs: Int = TIMEOUT_MS,
        redirectPolicy: RedirectPolicy = RedirectPolicy.HTTPS_ANY_HOST,
        headers: Map<String, String>,
        requestBody: ByteArray? = null,
        maxResponseBytes: Int,
        readErrorBody: Boolean = false,
        label: String,
        transform: (finalUrl: String, contentType: String?, bytes: ByteArray) -> T
    ): T {
        val originHost = Links.rawHost(initialUrl)
        var target = initialUrl
        var hops = 0
        while (true) {
            val connection = (URL(target).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                requestMethod = method
                if (requestBody != null) doOutput = true
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                setRequestProperty("Connection", "close")
            }
            try {
                if (requestBody != null) {
                    connection.outputStream.use { it.write(requestBody) }
                }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    require(!location.isNullOrBlank()) { "${label}返回了空的重定向地址" }
                    require(hops++ < MAX_REDIRECTS) { "${label}重定向次数过多，已停止" }
                    val next = runCatching { URI(target).resolve(location) }.getOrNull()
                        ?: error("${label}返回的重定向地址无法解析")
                    target = next.toString()
                    require(target.startsWith("https://", true) && Links.valid(target)) {
                        "${label}重定向到了不安全或无效的地址，已停止"
                    }
                    if (redirectPolicy == RedirectPolicy.HTTPS_SAME_ORIGIN) {
                        val host = Links.rawHost(target)
                        require(host == originHost) { "接口跳转到了另一个域名（$host），为避免密钥外泄已停止" }
                    }
                    continue
                }
                if (readErrorBody) {
                    val raw = if (code in 200..299) connection.inputStream else connection.errorStream ?: connection.inputStream
                    val bytes = openStream(raw, connection.contentEncoding?.lowercase(Locale.ROOT).orEmpty())
                        .use { Streams.readAtMost(it, maxResponseBytes) }
                    require(code in 200..299) {
                        val text = String(bytes, Charsets.UTF_8)
                        val reason = runCatching {
                            val obj = JSONObject(text)
                            when (val err = obj.opt("error")) {
                                is JSONObject -> err.optString("message").trim()
                                is String -> err.trim()
                                else -> ""
                            }
                        }.getOrNull().orEmpty()
                        "${label}返回 HTTP $code" + if (reason.isBlank()) "" else "：${reason.take(200)}"
                    }
                    return transform(target, connection.contentType, bytes)
                }
                require(code in 200..299) { "${label}返回 HTTP $code" }
                val bytes = openStream(connection).use { Streams.readAtMost(it, maxResponseBytes) }
                return transform(target, connection.contentType, bytes)
            } catch (e: IOException) {
                throw IOException(e.message ?: "网络请求失败", e)
            } finally {
                connection.disconnect()
            }
        }
    }

    internal fun openStream(connection: HttpURLConnection): InputStream =
        openStream(connection.inputStream, connection.contentEncoding?.lowercase(Locale.ROOT).orEmpty())

    internal fun openStream(raw: InputStream, encoding: String = ""): InputStream {
        val buffered = BufferedInputStream(raw)
        buffered.mark(4)
        val magic = ByteArray(2)
        val readMagic = buffered.read(magic)
        buffered.reset()

        val isGzip = encoding.contains("gzip") || (readMagic == 2 && (magic[0].toInt() and 0xFF) == 0x1F && (magic[1].toInt() and 0xFF) == 0x8B)
        if (isGzip) {
            return try {
                GZIPInputStream(buffered)
            } catch (_: Exception) {
                buffered.reset()
                buffered
            }
        }
        if (encoding.contains("deflate")) {
            return try {
                InflaterInputStream(buffered)
            } catch (_: Exception) {
                buffered.reset()
                buffered
            }
        }
        return buffered
    }

    internal fun charsetOf(contentType: String?, bytes: ByteArray): Charset? {
        val headerMatch = Regex("""charset\s*=\s*['"]?([a-zA-Z0-9_-]+)""", RegexOption.IGNORE_CASE)
            .find(contentType.orEmpty())?.groupValues?.get(1)
        if (!headerMatch.isNullOrBlank()) {
            resolveCharset(headerMatch)?.let { return it }
        }
        if (bytes.isNotEmpty()) {
            val sample = String(bytes, 0, minOf(bytes.size, 16384), Charsets.ISO_8859_1)
            val metaMatch = Regex("""(?:charset|encoding)\s*=\s*['"]?([a-zA-Z0-9_-]+)""", RegexOption.IGNORE_CASE)
                .find(sample)?.groupValues?.get(1)
            if (!metaMatch.isNullOrBlank()) {
                resolveCharset(metaMatch)?.let { return it }
            }
        }
        return null
    }

    private fun resolveCharset(name: String): Charset? {
        val normalized = when (name.trim().lowercase(Locale.ROOT)) {
            "gb2312", "gb_2312", "gbk", "cp936", "ms936" -> "GB18030"
            "big5", "big5-hkscs" -> "Big5"
            "utf8" -> "UTF-8"
            else -> name.trim()
        }
        return runCatching { Charset.forName(normalized) }.getOrNull()
    }

    internal fun decode(bytes: ByteArray, preferredCharset: Charset?): String {
        if (bytes.isEmpty()) return ""
        if (preferredCharset != null && preferredCharset != Charsets.UTF_8) {
            return runCatching {
                preferredCharset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            }.getOrElse { String(bytes, preferredCharset) }
        }
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            utf8Decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            val gbk = runCatching { Charset.forName("GB18030") }.getOrNull()
            if (gbk != null) {
                runCatching {
                    gbk.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPLACE)
                        .onUnmappableCharacter(CodingErrorAction.REPLACE)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString()
                }.getOrElse { String(bytes, Charsets.UTF_8) }
            } else {
                String(bytes, Charsets.UTF_8)
            }
        }
    }
}
