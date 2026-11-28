package cn.linkvault

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.util.zip.ZipException

/**
 * 全仓唯一的受控限长输入流读取工具。
 */
internal object Streams {
    private const val BUFFER_BYTES = 8192

    /**
     * 截断式读取：最多读取 [limit] 字节后立即返回，容忍 Range 请求截断导致的压缩流尾异常。
     */
    fun readAtMost(input: InputStream, limit: Int): ByteArray {
        if (limit <= 0) return ByteArray(0)
        val output = ByteArrayOutputStream(minOf(limit, BUFFER_BYTES))
        val buffer = ByteArray(BUFFER_BYTES)
        try {
            while (output.size() < limit) {
                val count = input.read(buffer, 0, minOf(buffer.size, limit - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        } catch (_: ZipException) {
            // Range 截断的 gzip/deflate 流在尾部结束时保留已解压的前缀内容
        } catch (_: EOFException) {
            // 到达压缩流末尾
        }
        return output.toByteArray()
    }

    /**
     * 严格上限读取：一旦输入流超出 [maxBytes] 立即抛出 [IllegalArgumentException]，绝不半截解析或撑爆内存。
     */
    fun readBoundedOrThrow(input: InputStream, maxBytes: Int, exceedMessage: String): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= maxBytes) { exceedMessage }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
