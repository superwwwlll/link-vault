package cn.linkvault

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException

/**
 * 加密备份外层封套（`LVSECURE` v1）。
 *
 * 密钥派生与 AES-256-GCM 认证加密统一复用 [VaultCrypto]，限长读取统一复用 [Streams]。
 */
object SecureBackup {
    private val MAGIC = "LVSECURE".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val SALT_BYTES: Int = VaultCrypto.SALT_BYTES
    private const val IV_BYTES: Int = VaultCrypto.IV_BYTES
    private const val ITERATIONS: Int = VaultCrypto.DEFAULT_ITERATIONS
    private const val MIN_PASSWORD: Int = VaultCrypto.MIN_PASSWORD
    private const val MAX_ENCRYPTED: Int = Backup.MAX_BYTES + 4096

    fun encrypt(items: List<Bookmark>, notes: List<Note>, master: VaultMaster?, password: CharArray): ByteArray {
        require(password.size >= MIN_PASSWORD) { "密码至少需要 $MIN_PASSWORD 个字符" }
        if (notes.any { it.secret }) require(master != null) { "私密笔记需要连同主密码记录一起导出" }
        val plain = Backup.encode(items, notes, master)
        val salt = VaultCrypto.randomBytes(SALT_BYTES)
        val iv = VaultCrypto.randomBytes(IV_BYTES)
        val key = VaultCrypto.deriveAesKey(password, salt, ITERATIONS)
        val encrypted = VaultCrypto.encryptAesGcm(key, iv, plain)
        return ByteArrayOutputStream(MAGIC.size + 1 + SALT_BYTES + IV_BYTES + encrypted.size).apply {
            write(MAGIC)
            write(VERSION.toInt())
            write(salt)
            write(iv)
            write(encrypted)
        }.toByteArray()
    }

    fun read(input: InputStream): ByteArray =
        Streams.readBoundedOrThrow(input, MAX_ENCRYPTED, "加密备份超过 10 MB 上限")

    fun decrypt(bytes: ByteArray, password: CharArray): Contents {
        require(bytes.size <= MAX_ENCRYPTED) { "加密备份超过 10 MB 上限" }
        require(password.size >= MIN_PASSWORD) { "密码至少需要 $MIN_PASSWORD 个字符" }
        val header = MAGIC.size + 1 + SALT_BYTES + IV_BYTES
        require(bytes.size > header && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "不是链藏加密备份" }
        require(bytes[MAGIC.size] == VERSION) { "不支持此加密备份版本" }
        val buffer = ByteBuffer.wrap(bytes, MAGIC.size + 1, SALT_BYTES + IV_BYTES)
        val salt = ByteArray(SALT_BYTES).also(buffer::get)
        val iv = ByteArray(IV_BYTES).also(buffer::get)
        val encrypted = bytes.copyOfRange(header, bytes.size)
        return try {
            val key = VaultCrypto.deriveAesKey(password, salt, ITERATIONS)
            Backup.decodeContents(VaultCrypto.decryptAesGcm(key, iv, encrypted))
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("密码错误或备份已损坏", e)
        }
    }
}
