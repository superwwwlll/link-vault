package cn.linkvault

import java.security.MessageDigest

/**
 * 全仓唯一的 SHA-256 摘要与十六进制编解码实现。
 */
internal object Hashes {
    private val HEX_DIGITS = "0123456789abcdef".toCharArray()

    fun newSha256(): MessageDigest =
        MessageDigest.getInstance("SHA-256")

    fun sha256(bytes: ByteArray): ByteArray =
        newSha256().digest(bytes)

    fun sha256Hex(bytes: ByteArray): String = toHex(sha256(bytes))

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_DIGITS[v ushr 4]
            chars[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
        }
        return String(chars)
    }

    fun isSha256Hex(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
}

/**
 * 错误提示与日志输出的密钥脱敏守卫。
 */
internal object Secrets {
    fun redact(message: String?, secret: String, fallback: String): String {
        val raw = message?.takeIf { it.isNotBlank() } ?: fallback
        val trimmed = secret.trim()
        return if (trimmed.isEmpty()) raw else raw.replace(trimmed, "[密钥]")
    }
}
