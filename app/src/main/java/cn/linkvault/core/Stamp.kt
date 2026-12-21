package cn.linkvault

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 日期与时效展示。
 *
 * 基于不可变、线程安全的 [DateTimeFormatter]，主线程 Compose 重组与后台 Markdown 导出可安全并发调用。
 */
object Stamp {
    private val monthDay: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
    private val withYear: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
    private val hourMinute: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val monthDayTime: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
    private val fileStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

    /** 时间戳超过多少天算「备份过期」。 */
    const val STALE_DAYS: Long = VaultLimits.TRASH_RETENTION_DAYS

    /** 今天的收藏显示「今天」，今年内省略年份，跨年才补上。 */
    fun date(time: Long, now: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val target = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val yesterday = Instant.ofEpochMilli(now - VaultLimits.DAY_MS).atZone(zone).toLocalDate()
        return when {
            target == today -> "今天"
            target == yesterday -> "昨天"
            target.year == today.year -> target.format(monthDay)
            else -> target.format(withYear)
        }
    }

    fun ago(time: Long, now: Long = System.currentTimeMillis()): String {
        if (time <= 0L) return "从未备份"
        val days = ((now - time) / VaultLimits.DAY_MS).coerceAtLeast(0L)
        return when {
            days <= 0L -> "就在刚刚"
            days == 1L -> "昨天"
            days < 30L -> "$days 天前"
            days < 365L -> "${days / 30} 个月前"
            else -> "${days / 365} 年前"
        }
    }

    fun isStale(time: Long, now: Long = System.currentTimeMillis()): Boolean =
        time <= 0L || (now - time) / VaultLimits.DAY_MS >= STALE_DAYS

    /** 备份文件名用的时间戳。 */
    fun fileNameStamp(time: Long = System.currentTimeMillis()): String =
        Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(fileStamp)

    /** 同步状态栏用的紧凑时间展示。 */
    fun syncAgo(time: Long, now: Long = System.currentTimeMillis()): String {
        if (time <= 0L) return "尚未同步"
        val zone = ZoneId.systemDefault()
        val zoned = Instant.ofEpochMilli(time).atZone(zone)
        val target = zoned.toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val yesterday = Instant.ofEpochMilli(now - VaultLimits.DAY_MS).atZone(zone).toLocalDate()
        return when (target) {
            today -> "今天 ${zoned.format(hourMinute)}"
            yesterday -> "昨天 ${zoned.format(hourMinute)}"
            else -> zoned.format(monthDayTime)
        }
    }
}
