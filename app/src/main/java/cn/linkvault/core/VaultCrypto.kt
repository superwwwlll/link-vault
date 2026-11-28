package cn.linkvault

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 全仓唯一的密码学原语内核（PBKDF2-HMAC-SHA256 密钥派生 + AES-256-GCM 认证加密）。
 *
 * [NoteCrypto]（按行笔记封套 `LVNOTE`）与 [SecureBackup]（加密备份封套 `LVSECURE`）共同委托本模块，
 * 消除重复的 JCA 样板代码与密码参数分叉。
 */
internal object VaultCrypto {
    const val MIN_PASSWORD = 8
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val KEY_BITS = 256
    const val TAG_BITS = 128
    const val DEFAULT_ITERATIONS = 120_000
    const val MIN_ITERATIONS = 1_000
    const val MAX_ITERATIONS = 2_000_000

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_ALGORITHM = "AES"

    fun randomBytes(length: Int): ByteArray =
        ByteArray(length).also { SecureRandom().nextBytes(it) }

    fun deriveAesKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            val encoded = SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
            try {
                SecretKeySpec(encoded, KEY_ALGORITHM)
            } finally {
                encoded.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    fun encryptAesGcm(key: SecretKey, iv: ByteArray, plaintext: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, iv).doFinal(plaintext)

    fun decryptAesGcm(key: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray =
        cipher(Cipher.DECRYPT_MODE, key, iv).doFinal(ciphertext)

    private fun cipher(mode: Int, key: SecretKey, iv: ByteArray): Cipher =
        Cipher.getInstance(CIPHER_TRANSFORMATION).apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, iv))
        }
}
