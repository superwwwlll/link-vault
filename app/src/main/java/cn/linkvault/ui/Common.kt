package cn.linkvault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SearchBox(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onExpandedChange: (Boolean) -> Unit = {},
    initiallyExpanded: Boolean = value.isNotEmpty()
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val focus = remember { FocusRequester() }
    if (!expanded && value.isEmpty()) {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = { expanded = true; onExpandedChange(true) }, modifier = Modifier.size(48.dp)) {
                Icon(Glyph.Search, "展开搜索", Modifier.size(20.dp))
            }
        }
        return
    }
    LaunchedEffect(expanded) { if (expanded) focus.requestFocus() }
    TextField(
        value = value,
        onValueChange = { onChange(it.replace("\n", "").replace("\r", "")) },
        singleLine = true,
        maxLines = 1,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        placeholder = {
            Text(
                placeholder,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        leadingIcon = { Icon(Glyph.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = {
            Row {
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }, modifier = Modifier.size(48.dp)) {
                        Icon(Glyph.Close, "清空搜索", Modifier.size(16.dp))
                    }
                }
                IconButton(onClick = { onChange(""); expanded = false; onExpandedChange(false) }, modifier = Modifier.size(48.dp)) {
                    Icon(Glyph.Back, "关闭搜索", Modifier.size(16.dp))
                }
            }
        },
        shape = RoundedCornerShape(10.dp),
        colors = quietFillColors(),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .focusRequester(focus)
    )
}

/**
 * 统一的细下划线文字页签项（供书架范围切换与详情页原文/译文切换共享，默认采用干净无衬线体）。
 */
@Composable
internal fun UnderlineTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp),
    fontFamily: FontFamily? = null,
    selectedWeight: FontWeight = FontWeight.SemiBold
) {
    Column(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { this.selected = selected }
            .clickable(onClick = onClick)
            .padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val line = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
        Text(
            label,
            Modifier
                .drawBehind {
                    val stroke = 2.dp.toPx()
                    val y = size.height - stroke / 2f
                    drawLine(line, Offset(0f, y), Offset(size.width, y), stroke)
                }
                .padding(vertical = 4.dp),
            fontFamily = fontFamily,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = if (selected) selectedWeight else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Visible
        )
    }
}

internal val TagLabelStyle = TextStyle(
    fontSize = 11.sp,
    lineHeight = 15.sp,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum"
)
internal val TagChipShape = RoundedCornerShape(4.dp)
internal val TagChipBorder = 0.6.dp
internal val TagChipPadH = 6.dp
internal val TagChipPadV = 2.dp

/**
 * 全仓唯一的统一标签视觉组件（来源标签、自定义标签、筛选与编辑态共享同一圆角、浅底与细边；
 * 可点态保持 ≥48dp 触控热区而不撑大标签外观）。
 */
@Composable
internal fun TagChip(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    toggle: Boolean = false,
    trailing: String = "",
    maxLines: Int = 1,
    description: String? = null,
    enabled: Boolean = true,
    contentAlignment: Alignment = Alignment.Center
) {
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val frame = @Composable {
        Row(
            Modifier
                .background(containerColor, TagChipShape)
                .border(TagChipBorder, borderColor, TagChipShape)
                .padding(horizontal = TagChipPadH, vertical = TagChipPadV),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text,
                style = TagLabelStyle,
                color = textColor,
                maxLines = maxLines,
                softWrap = maxLines != 1,
                overflow = TextOverflow.Ellipsis
            )
            if (trailing.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(trailing, style = TagLabelStyle, color = textColor, maxLines = 1, softWrap = false)
            }
        }
    }
    if (onClick == null) {
        Box(modifier) { frame() }
    } else {
        Box(
            modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .semantics {
                    if (description != null) contentDescription = description
                    if (toggle) this.selected = selected
                }
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = contentAlignment
        ) { frame() }
    }
}

@Composable
internal fun EmptyState(icon: ImageVector, title: String, subtitle: String = "") {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        if (subtitle.isNotBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/**
 * 方案 A 极简顶栏：左侧「≡ 左侧栏 + 当前视图标题 ▾」，右侧仅留搜索或定制动作；
 * 居中限制在 FeedMaxWidth 内，与下方浮卡流严格对齐。
 */
@Composable
internal fun FlomoTopBar(
    title: String,
    onOpenDrawer: (() -> Unit)? = null,
    titleSuffix: (@Composable RowScope.() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .widthIn(max = FeedMaxWidth)
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onOpenDrawer != null) {
                IconButton(
                    onClick = onOpenDrawer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Glyph.Menu, "打开左侧栏", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onBackground)
                }
            } else {
                Spacer(Modifier.width(10.dp))
            }
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .then(if (onOpenDrawer != null) Modifier.clickable(onClick = onOpenDrawer) else Modifier)
                    .padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    title,
                    fontSize = 19.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (onOpenDrawer != null) {
                    Icon(
                        Glyph.ChevronDown,
                        null,
                        Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                titleSuffix?.invoke(this)
            }
            trailing()
        }
    }
}

/**
 * 方案 A 底部悬浮录入胶囊（参考 flomo 底部悬浮输入条，单手拇指热区直达）。
 */
@Composable
internal fun FlomoCaptureDock(
    placeholder: String,
    contentDescription: String,
    onPrimaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    trailingDescription: String? = null,
    onTrailingClick: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        modifier = modifier
            .widthIn(max = FeedMaxWidth)
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28.dp))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 16.dp, end = if (trailingIcon != null) 4.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .semantics { this.contentDescription = contentDescription }
                    .clickable(onClick = onPrimaryClick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Glyph.Add, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
                Text(
                    placeholder,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailingIcon != null && onTrailingClick != null) {
                IconButton(onClick = onTrailingClick, modifier = Modifier.size(48.dp)) {
                    Icon(trailingIcon, trailingDescription, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
internal fun PageToolbar(title: String, onBack: () -> Unit, subtitle: String = "", action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Glyph.Back, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(Modifier.weight(1f)) {
                if (title.isNotEmpty()) {
                    Text(
                        title,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            action?.invoke()
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun quietFillColors() = TextFieldDefaults.colors(
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedContainerColor = if (LocalVaultDark.current) NightFill else DayFill,
    unfocusedContainerColor = if (LocalVaultDark.current) NightFill else DayFill,
    disabledContainerColor = if (LocalVaultDark.current) NightFill else DayFill,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    errorIndicatorColor = Color.Transparent
)

@Composable
internal fun SectionLabel(text: String, trailing: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.5.sp)
        if (trailing.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(trailing, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun Banner(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.invoke()
        }
    }
}

/** 异步取一张图，取到之前返回 null（不画闪烁占位灰块）。 */
@Composable
internal fun rememberLoadedImage(url: String, enabled: Boolean = true): ImageBitmap? {
    if (url.isBlank()) return null
    var bitmap by remember(url) { mutableStateOf(Images.cached(url)?.asImageBitmap()) }
    LaunchedEffect(url, enabled) {
        if (enabled && bitmap == null) Images.load(url)?.let { bitmap = it.asImageBitmap() }
    }
    return bitmap
}
