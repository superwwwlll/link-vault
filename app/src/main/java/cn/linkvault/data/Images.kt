package cn.linkvault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 封面图与正文图片的纯数据加载与内存缓存（零 Compose UI 依赖）。
 *
 * UI 层的按需组合钩子 `rememberLoadedImage` 位于 `ui/Common.kt`。
 */
internal object Images {
    const val MAX_PIXELS = 2_800_000L

    /** 测试与离线截图接缝。 */
    @Volatile
    var fetcher: (String) -> ByteArray = { Net.fetchImage(it) }

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun cached(url: String): Bitmap? = cache.get(url)

    fun decode(bytes: ByteArray): Bitmap? {
        if (bytes.size < 24) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (_: Exception) {
            null
        }
    }

    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (sample < 32 && (width / sample).toLong() * (height / sample) > MAX_PIXELS) sample *= 2
        return sample
    }

    suspend fun load(url: String): Bitmap? {
        cached(url)?.let { return it }
        if (!Links.valid(url) || !url.startsWith("https://", true)) return null
        val bytes = withContext(Dispatchers.IO) {
            runCatching { fetcher(url) }.getOrNull()
        } ?: return null
        coroutineContext.ensureActive()
        val bitmap = decode(bytes) ?: return null
        cache.put(url, bitmap)
        return bitmap
    }

    fun clear() = cache.evictAll()
}
