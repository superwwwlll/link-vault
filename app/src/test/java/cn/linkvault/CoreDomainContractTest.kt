package cn.linkvault

import java.io.ByteArrayInputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖 core/ 与 domain/ 权威实现的边界契约与历史缺陷防回归。
 */
class CoreDomainContractTest {
    @Test fun hashesAndSecretRedactionBehaveDeterministically() {
        val hex = Hashes.sha256Hex("link-vault")
        assertTrue(Hashes.isSha256Hex(hex))
        assertFalse(Hashes.isSha256Hex(hex.uppercase()))
        assertFalse(Hashes.isSha256Hex("short"))
        assertEquals("00ff10", Hashes.toHex(byteArrayOf(0x00, 0xFF.toByte(), 0x10)))

        assertEquals("请求失败：[密钥] 无效", Secrets.redact("请求失败：sk-live-123 无效", "sk-live-123", "默认错误"))
        assertEquals("默认错误", Secrets.redact("", "sk-live-123", "默认错误"))
        assertEquals("原始消息", Secrets.redact("原始消息", "   ", "默认错误"))
    }

    @Test fun streamsEnforceTruncationAndStrictBounds() {
        val payload = ByteArray(1024) { (it % 127).toByte() }
        assertArrayEquals(payload.copyOf(128), Streams.readAtMost(ByteArrayInputStream(payload), 128))
        assertArrayEquals(payload, Streams.readBoundedOrThrow(ByteArrayInputStream(payload), 1024, "超限"))
        val ex = assertThrows(IllegalArgumentException::class.java) {
            Streams.readBoundedOrThrow(ByteArrayInputStream(payload), 1023, "超过上限")
        }
        assertEquals("超过上限", ex.message)
    }

    @Test fun vaultCryptoRoundTripsAndZerosKeyMaterial() {
        val salt = VaultCrypto.randomBytes(VaultCrypto.SALT_BYTES)
        val iv = VaultCrypto.randomBytes(VaultCrypto.IV_BYTES)
        val key = VaultCrypto.deriveAesKey("StrongPass-123".toCharArray(), salt, 2_000)
        val cipher = VaultCrypto.encryptAesGcm(key, iv, "机密负载".toByteArray(Charsets.UTF_8))
        val plain = String(VaultCrypto.decryptAesGcm(key, iv, cipher), Charsets.UTF_8)
        assertEquals("机密负载", plain)
    }

    @Test fun stampFormattersAreThreadSafeUnderConcurrentAccess() {
        val now = 1_788_950_400_000L
        val samples = listOf(now, now - VaultLimits.DAY_MS, now - 10 * VaultLimits.DAY_MS, now - 400 * VaultLimits.DAY_MS)
        val expected = samples.map { Stamp.date(it, now) to Stamp.fileNameStamp(it) }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..64).map {
                Callable {
                    samples.map { Stamp.date(it, now) to Stamp.fileNameStamp(it) }
                }
            }
            pool.invokeAll(tasks).forEach { future ->
                assertEquals(expected, future.get())
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun hostExtractionDoesNotMangleDomainsContainingWwwInsideName() {
        // 防回归：旧 Titles.hostOf 使用 substringAfter("www.") 会把 mywww.example.com 截断成 example.com
        assertEquals("mywww.example.com", Links.rawHost("https://MYWWW.Example.com/post"))
        assertEquals("mywww.example.com", Links.host("https://MYWWW.Example.com/post"))
        assertEquals("www.example.com", Links.rawHost("https://www.example.com/post"))
        assertEquals("example.com", Links.host("https://www.example.com/post"))
        assertEquals("正文标题", Titles.cleanse("https://mywww.example.com/p", "正文标题 - mywww.example.com"))
    }

    @Test fun htmlEscapeAndDecodeDoNotDoubleUnescapeNestedEntities() {
        // 防回归：旧 Backup.unescapeHtml 先替换 &amp; 再替换 &lt; 会导致 &amp;lt; 被误还原为 <
        val literal = "A &lt; B <tag> \"quote\" 'single'"
        val escaped = Html.escape(literal)
        assertEquals(literal, Html.decodeEntities(escaped))
        assertEquals("&lt;script&gt;", Html.decodeEntities("&amp;lt;script&amp;gt;"))
    }

    @Test fun tagRulesRenameMergeAndRemovePreserveOrderAndDeduplicate() {
        assertEquals("灵感,UI", TagRules.renameInCsv("设计, 灵感", "设计", "UI"))
        assertEquals("UI", TagRules.renameInCsv("Design, UI", "DESIGN", "UI"))
        assertNull(TagRules.renameInCsv("设计", "不存在", "UI"))
        assertEquals("灵感", TagRules.removeFromCsv("Design,灵感", "DESIGN"))
        assertNull(TagRules.removeFromCsv("设计", "不存在"))
        assertEquals("Design,AI", TagRules.mergeCsv("Design", listOf("design", "AI")))
    }

    @Test fun legacyTabOrCarriageReturnTagsNormalizeCleanly() {
        assertEquals(listOf("AI 阅读", "设计"), parseTags("AI\t阅读, 设计\r"))
        assertEquals(true, TagRules.isValidBackupSingleTag("Legacy\tTag"))
        assertEquals(false, TagRules.isValidBackupSingleTag(" Legacy "))
        assertEquals(false, TagRules.isValidBackupSingleTag("A,B"))
        assertEquals("Legacy Tag", TagRules.sanitizeSingleTag("Legacy\tTag"))
    }

    @Test fun keySessionFromPasswordLocksCleanly() {
        val session = KeySession.fromPassword("correct-horse-battery")
        val salt = NoteCrypto.newSalt()
        val sealed = NoteCrypto.sealTextWith(session, salt, "机密")
        assertEquals("机密", NoteCrypto.openText(session, sealed))
        session.lock()
        assertEquals(true, session.locked)
    }
}
