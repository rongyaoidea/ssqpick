package com.ssqpick.designsystem.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.ssqpick.designsystem.sketch.SketchPalette

/**
 * 配色策略：纸面暖白 + 墨色控件 + 唯一的饱和色来自球本身。
 *
 * Opus 5.5 的 UI 作品里反复出现同一套纪律：浅暖灰画布、黑白组件、单一强调色、
 * 不在控件上做装饰性渐变。彩票应用里红与蓝本身就是语义色（红球/蓝球），
 * 所以让它们独家承担全部色彩，其余部分只用纸、墨、发丝线三档中性色。
 *
 * 主题只从这里取色，不再维护第二份常量——之前 Theme 与 SketchPalette 各存一套
 * 纸色，改了一处另一处没跟上就会在同一屏出现两种白。
 */
private object Palette {
    val Paper = SketchPalette.Paper
    val Card = SketchPalette.Paper
    val Canvas = SketchPalette.Canvas
    val Ink = SketchPalette.Ink
    val InkSoft = SketchPalette.InkSoft
    val Hairline = SketchPalette.Rule
    val Well = SketchPalette.Well
    val Alert = SketchPalette.RedInk

    // 深色：同一套骨相的夜间版本（应用目前锁定浅色，保留以备后续）
    val Night = Color(0xFF121114)
    val NightCard = Color(0xFF1B1A1E)
    val NightInk = Color(0xFFF3EFE8)
    val NightInkSoft = Color(0xFF9C968E)
    val NightHairline = Color(0xFF2E2C33)
    val NightWell = Color(0xFF242229)
}

private val LightScheme = lightColorScheme(
    primary = Palette.Ink,
    onPrimary = Palette.Paper,
    primaryContainer = Palette.Ink,
    onPrimaryContainer = Palette.Paper,
    secondary = Palette.InkSoft,
    onSecondary = Palette.Paper,
    secondaryContainer = Palette.Well,
    onSecondaryContainer = Palette.Ink,
    tertiary = Palette.Ink,
    onTertiary = Palette.Paper,
    background = Palette.Canvas,
    onBackground = Palette.Ink,
    surface = Palette.Paper,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.Well,
    onSurfaceVariant = Palette.InkSoft,
    surfaceContainerLowest = Palette.Paper,
    surfaceContainerLow = Palette.Paper,
    surfaceContainer = Palette.Paper,
    surfaceContainerHigh = Palette.Well,
    surfaceContainerHighest = Palette.Well,
    outline = Palette.Hairline,
    outlineVariant = Palette.Hairline,
    error = Palette.Alert,
)

private val DarkScheme = darkColorScheme(
    primary = Palette.NightInk,
    onPrimary = Palette.Night,
    primaryContainer = Palette.NightInk,
    onPrimaryContainer = Palette.Night,
    secondary = Palette.NightInkSoft,
    onSecondary = Palette.Night,
    secondaryContainer = Palette.NightWell,
    onSecondaryContainer = Palette.NightInk,
    tertiary = Palette.NightInk,
    onTertiary = Palette.Night,
    background = Palette.Night,
    onBackground = Palette.NightInk,
    surface = Palette.NightCard,
    onSurface = Palette.NightInk,
    surfaceVariant = Palette.NightWell,
    onSurfaceVariant = Palette.NightInkSoft,
    surfaceContainerLowest = Palette.Night,
    surfaceContainerLow = Palette.NightCard,
    surfaceContainer = Palette.NightCard,
    surfaceContainerHigh = Palette.NightWell,
    surfaceContainerHighest = Palette.NightWell,
    outline = Palette.NightHairline,
    outlineVariant = Palette.NightHairline,
    error = Color(0xFFFF897D),
)

/**
 * 应用主题。只在 MainActivity 包一层，feature 屏幕不要再包。
 */
@Composable
fun SsqTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val context = LocalContext.current
    if (!view.isInEditMode) {
        SideEffect {
            (context as? Activity)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = SsqTypography,
        content = content,
    )
}

/**
 * 单一字族、克制的字重变化 —— "one clean UI font"。
 *
 * 大标题收紧字距（像刊物刊头），小标签放宽字距（像印刷品上的 eyebrow / 索引号），
 * 数字统一开启等宽特性（tnum），金额、期号、统计列不会因数字宽度不同而跳动。
 * 只调字号、字重、字距，不混排第二套字体。
 */
private val BaseFont = FontFamily.SansSerif
private const val TABULAR = "tnum"

private fun ssqStyle(
    size: Int,
    weight: FontWeight = FontWeight.Normal,
    lineHeight: Int = (size * 1.45f).toInt(),
    tracking: Double = 0.0,
) = TextStyle(
    fontFamily = BaseFont,
    fontSize = size.sp,
    fontWeight = weight,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
    fontFeatureSettings = TABULAR,
)

private val SsqTypography = Typography(
    displayLarge = ssqStyle(48, FontWeight.SemiBold, 54, -1.6),
    displayMedium = ssqStyle(40, FontWeight.SemiBold, 46, -1.2),
    displaySmall = ssqStyle(34, FontWeight.SemiBold, 40, -0.8),
    headlineLarge = ssqStyle(30, FontWeight.SemiBold, 36, -0.6),
    headlineMedium = ssqStyle(25, FontWeight.SemiBold, 32, -0.4),
    headlineSmall = ssqStyle(22, FontWeight.SemiBold, 29, -0.3),
    titleLarge = ssqStyle(20, FontWeight.SemiBold, 27, -0.2),
    titleMedium = ssqStyle(16, FontWeight.SemiBold, 23, 0.0),
    titleSmall = ssqStyle(14, FontWeight.SemiBold, 20, 0.1),
    bodyLarge = ssqStyle(16, FontWeight.Normal, 24, 0.0),
    bodyMedium = ssqStyle(14, FontWeight.Normal, 21, 0.0),
    bodySmall = ssqStyle(12, FontWeight.Normal, 18, 0.0),
    labelLarge = ssqStyle(14, FontWeight.SemiBold, 20, 0.3),
    labelMedium = ssqStyle(12, FontWeight.Medium, 17, 0.4),
    labelSmall = ssqStyle(11, FontWeight.Medium, 16, 0.7),
)

/** 尺寸 token。 */
object SsqDimens {
    val screenPadding = 16.dp
    val screenPaddingWide = 20.dp
    val ballSize = 42.dp
    val ballSizeCompact = 36.dp
    val ballSizeSmall = 28.dp

    /** 舞台（双鼓）高度；结果行在其下方，单独占位。 */
    val drumStageHeight = 200.dp
    val resultRowHeight = 62.dp

    val cardGap = 14.dp
    val cardPadding = 18.dp
    val hairline = 1.dp
}

/**
 * 动效参数。
 *
 * 参考作品的纪律是 "springs everywhere, a tiny overshoot at most"——
 * 用弹簧而不是缓动曲线，且过冲要极小（阻尼 0.86 左右）；明确禁止 bounce。
 */
object SsqMotion {
    const val SPRING_DAMPING = 0.86f
    const val SPRING_STIFFNESS = 900f

    /** 更短、更克制的交互反馈（按钮按下、标签切换）。 */
    const val SPRING_DAMPING_TIGHT = 0.9f
    const val SPRING_STIFFNESS_TIGHT = 1200f

    /** "content swaps with a quick blur"：内容切换的模糊时长。 */
    const val SWAP_BLUR_MS = 140

    /** 快速位移，用于出号等需要利落的动作。 */
    const val QUICK_MS = 170
}
