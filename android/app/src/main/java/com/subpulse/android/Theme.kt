package com.subpulse.android

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val PlusJakartaFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold)
)

enum class ThemePreset(
    val key: String,
    val label: String,
    val argb: Long
) {
    FOREST_GREEN("forest_green", "森林绿", 0xFF4E9A7E),
    OCEAN_BLUE("ocean_blue", "静谧蓝", 0xFF3D7A9E),
    WARM_TERRACOTTA("warm_terracotta", "暖陶橙", 0xFFC87A4B),
    DUSK_PURPLE("dusk_purple", "暮山紫", 0xFF7B689E),
    SLATE_GRAY("slate_gray", "石墨灰", 0xFF5A6570),
    DYNAMIC("dynamic", "跟随壁纸", 0xFF4E9A7E);

    val color: Color get() = Color(argb)
    val colorInt: Int get() = argb.toInt()

    fun resolveColorInt(context: Context): Int {
        if (this == DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return context.getColor(android.R.color.system_accent1_600)
        }
        return colorInt
    }

    companion object {
        fun fromKey(key: String?): ThemePreset {
            return entries.firstOrNull { it.key == key } ?: FOREST_GREEN
        }
    }
}

object AppColors {
    val ForestGreen = Color(0xFF4E9A7E)
    // 浅色底沉稳琥珀 #9A5B00（对白对比度 > 5.2:1），暗色底柔和琥珀 #F0B04A
    val WarningAmberLight = Color(0xFF9A5B00)
    val WarningAmberDark = Color(0xFFF0B04A)
    val WarningAmber = WarningAmberLight
    val CriticalRed = Color(0xFFD64F4F)
    val MutedGray = Color(0xFF8E8E93)

    fun warningAmber(darkTheme: Boolean): Color =
        if (darkTheme) WarningAmberDark else WarningAmberLight

    fun statusColor(
        level: TrafficStatusLevel,
        primary: Color = ForestGreen,
        darkTheme: Boolean = false
    ): Color = when (level) {
        TrafficStatusLevel.NORMAL -> primary
        TrafficStatusLevel.WARNING -> warningAmber(darkTheme)
        TrafficStatusLevel.CRITICAL -> CriticalRed
        TrafficStatusLevel.UNKNOWN -> MutedGray
    }
}

@Composable
fun resolvedWarningAmber(): Color = AppColors.warningAmber(isSystemInDarkTheme())

@Composable
fun SubPulseTheme(
    themePreset: ThemePreset = ThemePreset.FOREST_GREEN,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()

    val colors = if (themePreset == ThemePreset.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (darkTheme) {
            dynamic.copy(
                background = Color(0xFF111113),
                surface = Color(0xFF1F1F23),
                surfaceVariant = Color(0xFF2B2B30),
                surfaceContainerHigh = Color(0xFF2B2B30),
                surfaceContainerHighest = Color(0xFF37373D),
                outlineVariant = Color(0x24F2F4F3)
            )
        } else {
            dynamic.copy(
                background = Color(0xFFEFEFF1),
                surface = Color(0xFFFAFAFC),
                surfaceVariant = Color(0xFFEFEFF1),
                surfaceContainerHigh = Color(0xFFE5E5E8),
                surfaceContainerHighest = Color(0xFFE5E5E8),
                outlineVariant = Color(0x24181C1A)
            )
        }
    } else if (darkTheme) {
        darkColorScheme(
            primary = themePreset.color,
            onPrimary = Color.White,
            background = Color(0xFF111113),
            surface = Color(0xFF1F1F23),
            surfaceVariant = Color(0xFF2B2B30),
            surfaceContainerHigh = Color(0xFF2B2B30),
            surfaceContainerHighest = Color(0xFF37373D),
            onBackground = Color(0xFFF2F4F3),
            onSurface = Color(0xFFF2F4F3),
            onSurfaceVariant = Color(0xFF9DA5A1),
            outlineVariant = Color(0x24F2F4F3)
        )
    } else {
        lightColorScheme(
            primary = themePreset.color,
            onPrimary = Color.White,
            background = Color(0xFFEFEFF1),
            surface = Color(0xFFFAFAFC),
            surfaceVariant = Color(0xFFEFEFF1),
            surfaceContainerHigh = Color(0xFFE5E5E8),
            surfaceContainerHighest = Color(0xFFE5E5E8),
            onBackground = Color(0xFF181C1A),
            onSurface = Color(0xFF181C1A),
            onSurfaceVariant = Color(0xFF5E6662),
            outlineVariant = Color(0x24181C1A)
        )
    }

    MaterialTheme(
        colorScheme = colors,
        typography = Typography(),
        content = content
    )
}

@Composable
fun resolvedAccentColor(preset: ThemePreset): Color {
    return if (preset == ThemePreset.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MaterialTheme.colorScheme.primary
    } else {
        preset.color
    }
}

@Composable
fun flClashDividerColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)

/**
 * 克制的液态玻璃圆形浮层按钮：仅用于顶栏刷新与底部悬浮设置/添加按钮，
 * 订阅与 API 卡片保持 100% 实底高可读性。
 */
@Composable
fun BenSubGlassCircle(
    onClick: () -> Unit,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    tint: Color? = null,
    content: @Composable () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val baseFill = when {
        tint != null -> tint.copy(alpha = if (dark) 0.86f else 0.90f)
        dark -> Color(0xCC24282A)
        else -> Color(0xDCFFFFFF)
    }
    val borderColors = when {
        tint != null -> listOf(
            Color.White.copy(alpha = 0.42f),
            Color.White.copy(alpha = 0.14f)
        )
        dark -> listOf(
            Color.White.copy(alpha = 0.24f),
            Color.White.copy(alpha = 0.06f)
        )
        else -> listOf(
            Color.White.copy(alpha = 0.92f),
            Color.Black.copy(alpha = 0.10f)
        )
    }
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = androidx.compose.foundation.shape.CircleShape,
        color = baseFill,
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            brush = androidx.compose.ui.graphics.Brush.verticalGradient(borderColors)
        ),
        shadowElevation = if (dark) 6.dp else 4.dp,
        modifier = modifier
    ) {
        androidx.compose.foundation.layout.Box(
            contentAlignment = androidx.compose.ui.Alignment.Center,
            modifier = androidx.compose.ui.Modifier
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (tint != null) 0.18f else if (dark) 0.10f else 0.35f),
                            Color.Transparent
                        )
                    )
                )
        ) {
            content()
        }
    }
}
