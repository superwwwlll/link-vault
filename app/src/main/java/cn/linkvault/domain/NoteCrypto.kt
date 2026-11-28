package cn.linkvault

import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * 笔记正文的按行加密封套（`LVNOTE` v1）。
 *
 * 底层密钥派生与 AES-GCM 算法统一委托 [VaultCrypto]；本模块专职处理自描述封套（含迭代次数）、
 * 主密码校验串与按 salt 缓存的解锁会话 [KeySession]。
 */
object NoteCrypto {
    private const val MAGIC_BYTES = 6
    private val MAGIC = "LVNOTE".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    const val MAX_CIPHER = 350_000

    const val SALT_BYTES: Int = VaultCrypto.SALT_BYTES
    private const val IV_BYTES: Int = VaultCrypto.IV_BYTES
    private const val ROUNDS_OFFSET = 7
    private const val HEADER_BYTES = MAGIC_BYTES + 1 + 4 + SALT_BYTES + IV_BYTES
    private const val MAX_ENVELOPE = 256 * 1024

    const val MIN_PASSWORD: Int = VaultCrypto.MIN_PASSWORD
    const val MAX_TEXT: Int = VaultLimits.MAX_NOTE_TEXT_CHARS

    /** 测试接缝：真机跑 12 万次，测试可调低至合法区间内加速执行。 */
    @Volatile var iterations: Int = VaultCrypto.DEFAULT_ITERATIONS
        internal set

    private const val VERIFIER_PLAIN = "链藏主密码校验串"

    fun validPassword(password: CharArray): Boolean = password.size >= MIN_PASSWORD

    fun validPassword(password: String): Boolean {
        val chars = password.toCharArray()
        return try { validPassword(chars) } finally { chars.fill('\u0000') }
    }

    fun newSalt(): ByteArray = VaultCrypto.randomBytes(SALT_BYTES)

    fun verifier(password: CharArray, salt: ByteArray): ByteArray = seal(password, salt, VERIFIER_PLAIN)

    fun verifierText(password: CharArray, salt: ByteArray): String = encode(verifier(password, salt))

    fun verifierText(password: String, salt: ByteArray): String {
        val chars = password.toCharArray()
        return try { verifierText(chars, salt) } finally { chars.fill('\u0000') }
    }

    fun check(session: KeySession, envelope: ByteArray): Boolean =
        runCatching { open(session, envelope) == VERIFIER_PLAIN }.getOrDefault(false)

    fun seal(password: CharArray, salt: ByteArray, plaintext: String): ByteArray {
        require(validPassword(password)) { "主密码至少需要 $MIN_PASSWORD 个字符" }
        return envelope(VaultCrypto.deriveAesKey(password, salt, iterations), salt, plaintext)
    }

    fun sealWith(session: KeySession, salt: ByteArray, plaintext: String): ByteArray =
        envelope(session.keyFor(salt, iterations), salt, plaintext)

    private fun envelope(key: SecretKey, salt: ByteArray, plaintext: String): ByteArray {
        require(plaintext.length <= MAX_TEXT) { "笔记正文最多 $MAX_TEXT 个字" }
        val iv = VaultCrypto.randomBytes(IV_BYTES)
        val encrypted = VaultCrypto.encryptAesGcm(key, iv, plaintext.toByteArray(Charsets.UTF_8))
        return ByteArrayOutputStream(HEADER_BYTES + encrypted.size).apply {
            write(MAGIC)
            write(VERSION.toInt())
            write(iterations shr 24)
            write(iterations shr 16)
            write(iterations shr 8)
            write(iterations)
            write(salt)
            write(iv)
            write(encrypted)
        }.toByteArray()
    }

    fun open(session: KeySession, envelope: ByteArray): String {
        require(envelope.size in HEADER_BYTES..MAX_ENVELOPE) { "笔记密文长度异常" }
        require(envelope.copyOfRange(0, MAGIC_BYTES).contentEquals(MAGIC)) { "不是链藏笔记密文" }
        require(envelope[MAGIC_BYTES] == VERSION) { "不支持此笔记密文版本" }
        val rounds = readRounds(envelope)
        require(rounds in VaultCrypto.MIN_ITERATIONS..VaultCrypto.MAX_ITERATIONS) { "笔记密文的迭代次数不合理" }
        val saltStart = MAGIC_BYTES + 5
        val salt = envelope.copyOfRange(saltStart, saltStart + SALT_BYTES)
        val iv = envelope.copyOfRange(saltStart + SALT_BYTES, HEADER_BYTES)
        val encrypted = envelope.copyOfRange(HEADER_BYTES, envelope.size)
        return try {
            String(VaultCrypto.decryptAesGcm(session.keyFor(salt, rounds), iv, encrypted), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("主密码不对，或这条内容已损坏", e)
        }
    }

    fun reseal(session: KeySession, envelope: ByteArray, password: CharArray, salt: ByteArray): ByteArray =
        seal(password, salt, open(session, envelope))

    fun sealText(password: CharArray, salt: ByteArray, plaintext: String): String = encode(seal(password, salt, plaintext))

    fun sealTextWith(session: KeySession, salt: ByteArray, plaintext: String): String = encode(sealWith(session, salt, plaintext))

    fun openText(session: KeySession, stored: String): String = open(session, decode(stored))

    fun encode(envelope: ByteArray): String = Base64.getEncoder().encodeToString(envelope)

    fun decode(stored: String): ByteArray = runCatching { Base64.getDecoder().decode(stored) }
        .getOrElse { throw IllegalArgumentException("不是链藏笔记密文", it) }

    private fun readRounds(envelope: ByteArray): Int {
        var value = 0
        for (offset in ROUNDS_OFFSET until ROUNDS_OFFSET + 4) value = (value shl 8) or (envelope[offset].toInt() and 0xFF)
        return value
    }
}

/**
 * 一次解锁会话。口令原文只在这里存活，[lock] 会把它清零，禁止改存不可擦除的 [String]。
 */
class KeySession(password: CharArray) {
    private val secret = password.copyOf()
    private val cache = HashMap<String, SecretKeySpec>()

    fun keyFor(salt: ByteArray, rounds: Int): SecretKeySpec =
        cache.getOrPut("$rounds:${Hashes.toHex(salt)}") { VaultCrypto.deriveAesKey(secret, salt, rounds) }

    val derivedSalts: Int get() = cache.size

    fun lock() {
        cache.clear()
        secret.fill('\u0000')
    }

    val locked: Boolean get() = secret.all { it == '\u0000' }

    companion object {
        fun fromPassword(password: String): KeySession {
            val chars = password.toCharArray()
            return try { KeySession(chars) } finally { chars.fill('\u0000') }
        }
    }
}
