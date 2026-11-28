package cn.linkvault

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Glyph {
    private fun line(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

    val Bookmark = line("Bookmark", "M6 4Q6 3 7 3H17Q18 3 18 4V21L12 17L6 21Z")
    val Tag = line("Tag", "M3 3H12L21 12L12 21L3 12Z M7 7H7.01")
    val Settings = line("Settings", "M4 6H20 M4 12H20 M4 18H20 M8 3V9 M16 9V15 M10 15V21")
    val Search = line("Search", "M20 20L16 16 M18 10A8 8 0 1 1 2 10A8 8 0 1 1 18 10")
    val Back = line("Back", "M15 5L8 12L15 19")
    val Next = line("Next", "M9 5L16 12L9 19")
    val Add = line("Add", "M12 5V19 M5 12H19")
    val Close = line("Close", "M6 6L18 18 M18 6L6 18")
    val Edit = line("Edit", "M4 16L3 21L8 20L21 7L17 3Z M14 6L18 10")
    val Delete = line("Delete", "M3 6H21 M9 6V3H15V6 M5 6L6 21H18L19 6 M10 10V17 M14 10V17")
    val Export = line("Export", "M12 16V3 M7 8L12 3L17 8 M4 15V21H20V15")
    val Import = line("Import", "M12 3V16 M7 11L12 16L17 11 M4 17V21H20V17")
    val Check = line("Check", "M5 12L10 17L20 7")
    val Shield = line("Shield", "M12 2L21 6V12Q21 19 12 22Q3 19 3 12V6Z M8 12L11 15L17 9")
    val Copy = line("Copy", "M8 8H21V21H8Z M16 4V2H2V16H4")
    val Pin = line("Pin", "M12 22V14 M8 14H16L14 10V3H10V10L8 14Z")
    val Archive = line("Archive", "M3 4H21V9H3Z M5 9V21H19V9 M10 13H14")
    val Moon = line("Moon", "M20 14A8 8 0 1 1 10 4A7 7 0 0 0 20 14")
    val Cloud = line("Cloud", "M7 18A4 4 0 0 1 7 10A5 5 0 0 1 17 11A3.5 3.5 0 0 1 16.5 18Z")
    val Share = line("Share", "M12 16V3 M8 7L12 3L16 7 M5 13V21H19V13")
    val More = line("More", "M12 6H12.01 M12 12H12.01 M12 18H12.01")
    val Note = line("Note", "M15.5 3.5L20.5 8.5L7 22H2V17L15.5 3.5Z M13.5 5.5L18.5 10.5")
    val LinkChain = line("LinkChain", "M10 13A5 5 0 0 0 17 13L20 10A5 5 0 0 0 13 3L11.5 4.5 M14 11A5 5 0 0 0 7 11L4 14A5 5 0 0 0 11 21L12.5 19.5")
    val Sort = line("Sort", "M3 6H15 M3 12H11 M3 18H7 M18 8V18 M15 15L18 18L21 15")
    val Markdown = line("Markdown", "M3 5H21V19H3Z M6 15V9L9 12L12 9V15 M15 12H18 M16.5 10.5V14.5")
    val Shuffle = line("Shuffle", "M16 3H21V8 M4 20L21 3 M21 16V21H16 M15 15L21 21 M4 4L9 9")
    val Globe = line("Globe", "M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2 M2 12H22 M12 2A15 15 0 0 1 12 22 M12 2A15 15 0 0 0 12 22")
    val Translate = line("Translate", "M5 8L11 14 M4 14L10 8L12 5 M2 5H14 M8 2H1 M22 22L17 12L12 22 M14 18H20")
    val External = line("External", "M14 4H20V10 M20 4L11 13 M18 14V19Q18 20 17 20H5Q4 20 4 19V7Q4 6 5 6H10")
}

private val DayWhite = Color(0xFFFFFFFF)
private val DayGroup = Color(0xFFF2F2F7)
private val DayInk = Color(0xFF000000)
private val DaySecondaryText = Color(0xFF636366)
private val DayLine = Color(0xFFE5E5EA)

internal val DayColors = lightColorScheme(
    primary = Color(0xFF9C3B2E), onPrimary = Color.White,
    primaryContainer = DayGroup, onPrimaryContainer = DayInk,
    secondary = DaySecondaryText, onSecondary = Color.White,
    secondaryContainer = DayGroup, onSecondaryContainer = DayInk,
    tertiary = DaySecondaryText, onTertiary = Color.White,
    tertiaryContainer = DayGroup, onTertiaryContainer = DayInk,
    background = DayWhite, onBackground = DayInk,
    surface = DayWhite, onSurface = DayInk,
    surfaceVariant = DayGroup, onSurfaceVariant = DaySecondaryText,
    surfaceTint = DayWhite,
    inverseSurface = Color(0xFF1C1C1E), inverseOnSurface = DayWhite,
    outline = Color(0xFFC7C7CC), outlineVariant = DayLine,
    surfaceBright = DayWhite, surfaceDim = DayGroup,
    surfaceContainerLowest = DayWhite, surfaceContainerLow = DayWhite,
    surfaceContainer = DayWhite, surfaceContainerHigh = DayGroup,
    surfaceContainerHighest = DayGroup
)

internal val NightColors = darkColorScheme(
    primary = Color(0xFFE07A64), onPrimary = Color(0xFF2A120C),
    primaryContainer = Color(0xFF3A3128), onPrimaryContainer = Color(0xFFF6F0E6),
    secondary = Color(0xFFC4B6A4), onSecondary = Color(0xFF221C16),
    secondaryContainer = Color(0xFF3A3128), onSecondaryContainer = Color(0xFFF6F0E6),
    tertiary = Color(0xFFC4B6A4), onTertiary = Color(0xFF221C16),
    tertiaryContainer = Color(0xFF2C261F), onTertiaryContainer = Color(0xFFF6F0E6),
    background = Color(0xFF221C16), onBackground = Color(0xFFF6F0E6),
    surface = Color(0xFF221C16), onSurface = Color(0xFFF6F0E6),
    surfaceVariant = Color(0xFF2C261F), onSurfaceVariant = Color(0xFFC4B6A4),
    surfaceTint = Color(0xFF221C16), inverseSurface = Color(0xFFF6F0E6), inverseOnSurface = Color(0xFF221C16),
    outline = Color(0xFF8A7B68), outlineVariant = Color(0xFF3A3128),
    surfaceBright = Color(0xFF221C16), surfaceDim = Color(0xFF221C16),
    surfaceContainerLowest = Color(0xFF221C16), surfaceContainerLow = Color(0xFF221C16),
    surfaceContainer = Color(0xFF221C16), surfaceContainerHigh = Color(0xFF2C261F),
    surfaceContainerHighest = Color(0xFF2C261F)
)

internal val DayFill = Color(0xFFF2F2F7)
internal val NightFill = Color(0xFF2C241C)

/** 全仓唯一的明暗主题判定与浏览器顶栏底色推导。 */
internal fun resolveDarkTheme(theme: String, systemDark: Boolean): Boolean = when (theme) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}

internal fun browserToolbarArgb(dark: Boolean): Int =
    (if (dark) NightColors.background else DayColors.background).toArgb()

/**
 * 离线阅读字体：拉丁字母用 OpenSI Serif，汉字用朱雀仿宋；Android 10+ 缺字自动回退系统字体。
 */
internal val ReadingSerif = FontFamily(
    ReadingAndroidFont(FontWeight.Normal),
    ReadingAndroidFont(FontWeight.Medium),
    ReadingAndroidFont(FontWeight.SemiBold)
)

internal class ReadingAndroidFont(override val weight: FontWeight) : AndroidFont(
    FontLoadingStrategy.Blocking,
    ReadingTypefaceLoader,
    FontVariation.Settings()
) {
    override val style: FontStyle = FontStyle.Normal
}

internal object ReadingTypefaceLoader : AndroidFont.TypefaceLoader {
    override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
        val plain = context.resources.getFont(R.font.reading_serif)
        if (Build.VERSION.SDK_INT < 29) return plain
        return try {
            typefaceWithSystemFallback(context)
        } catch (_: RuntimeException) {
            plain
        }
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface = loadBlocking(context, font)

    @RequiresApi(29)
    private fun typefaceWithSystemFallback(context: Context): Typeface {
        val font = android.graphics.fonts.Font.Builder(context.resources, R.font.reading_serif).build()
        val family = android.graphics.fonts.FontFamily.Builder(font).build()
        return Typeface.CustomFallbackBuilder(family).build()
    }
}

private val VaultTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontFamily = ReadingSerif, fontSize = 17.sp, lineHeight = 30.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum"),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
)

private val VaultShapes = Shapes(
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp)
)

val LocalVaultDark = staticCompositionLocalOf { false }

internal val sourceHues = floatArrayOf(
    232f, 205f, 268f, 158f, 28f, 348f, 190f, 45f,
    300f, 120f, 15f, 250f, 175f, 85f, 320f, 62f
)

val DaySourceBase = DayColors.surface
val NightSourceBase = NightColors.surface

private fun spread(key: String): Int {
    var h = key.hashCode()
    h = h xor (h ushr 16)
    h *= 0x7feb352d
    h = h xor (h ushr 15)
    h *= 0x846ca68b.toInt()
    h = h xor (h ushr 16)
    return h
}

internal fun sourceColorFor(hue: Float, deep: Boolean, dark: Boolean): Pair<Color, Color> = if (dark) {
    val tint = Color.hsl(hue, 0.85f, 0.60f)
    NightSourceBase.blend(tint, if (deep) 0.34f else 0.22f) to Color.hsl(hue, 0.62f, 0.86f)
} else {
    Color.hsl(hue, if (deep) 0.58f else 0.78f, if (deep) 0.74f else 0.90f) to Color.hsl(hue, 0.62f, 0.22f)
}

fun sourcePalette(key: String, dark: Boolean): Pair<Color, Color> {
    val hash = spread(key)
    return sourceColorFor(
        hue = sourceHues[(hash and 0x7fffffff) % sourceHues.size],
        deep = (hash ushr 16) and 1 == 1,
        dark = dark
    )
}

private fun Color.blend(other: Color, weight: Float): Color = Color(
    red = red + (other.red - red) * weight,
    green = green + (other.green - green) * weight,
    blue = blue + (other.blue - blue) * weight
)

@Composable
fun VaultTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalVaultDark provides dark) {
        MaterialTheme(
            colorScheme = if (dark) NightColors else DayColors,
            typography = VaultTypography,
            shapes = VaultShapes,
            content = content
        )
    }
}
