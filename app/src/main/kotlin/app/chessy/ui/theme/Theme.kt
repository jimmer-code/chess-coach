package app.chessy.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 品牌配色。两套：木质（亮）= 暖米白 / 胡桃木；暗色 = 深灰近黑 + 黄铜点缀。
 * 不用 Material You 动态取色，颜色只在这里定义。
 */

@Immutable
data class ChessyPalette(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val raised: Color,
    val sunken: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val hairline: Color,
    val danger: Color,
    val dangerSoft: Color,
    val positive: Color,
    /** 棋盘外框 / 小棋盘装饰的深色底 */
    val frame: Color,
)

/** 木质亮色：米白纸面、胡桃木按钮，像一本纸质棋谱。 */
private val WoodPalette = ChessyPalette(
    dark = false,
    background = Color(0xFFF4EDE0),
    surface = Color(0xFFFBF6EB),
    raised = Color(0xFFFFFCF5),
    sunken = Color(0xFFE9DECB),
    textPrimary = Color(0xFF2A221A),
    textSecondary = Color(0xFF6C6152),
    textTertiary = Color(0xFF9B8F7C),
    accent = Color(0xFF6F4A2A),
    onAccent = Color(0xFFFFF6E7),
    accentSoft = Color(0xFFEDE0C9),
    hairline = Color(0xFFDCCEB6),
    danger = Color(0xFFA6432F),
    dangerSoft = Color(0xFFF3DED7),
    positive = Color(0xFF4C7355),
    frame = Color(0xFF3B2A1B),
)

/** 暗色：哑光深灰，黄铜色只用在强调和小图标上。 */
private val DarkPalette = ChessyPalette(
    dark = true,
    background = Color(0xFF0E0E0D),
    surface = Color(0xFF191917),
    raised = Color(0xFF22221F),
    sunken = Color(0xFF131312),
    textPrimary = Color(0xFFF0E9DB),
    textSecondary = Color(0xFFA9A192),
    textTertiary = Color(0xFF7A7367),
    accent = Color(0xFFC9A566),
    onAccent = Color(0xFF1B1408),
    accentSoft = Color(0xFF2C2518),
    hairline = Color(0xFF34322C),
    danger = Color(0xFFD67B6C),
    dangerSoft = Color(0xFF33201C),
    positive = Color(0xFF83B08A),
    frame = Color(0xFF070706),
)

val LocalChessyPalette = staticCompositionLocalOf { WoodPalette }

@Composable
@ReadOnlyComposable
fun chessyPalette(): ChessyPalette = LocalChessyPalette.current

private val WoodScheme = lightColorScheme(
    primary = WoodPalette.accent,
    onPrimary = WoodPalette.onAccent,
    primaryContainer = WoodPalette.accentSoft,
    onPrimaryContainer = WoodPalette.textPrimary,
    secondary = Color(0xFF8A6A45),
    onSecondary = Color(0xFFFFF6E7),
    secondaryContainer = WoodPalette.accentSoft,
    onSecondaryContainer = WoodPalette.textPrimary,
    tertiary = Color(0xFF7A6A4E),
    onTertiary = Color(0xFFFFF6E7),
    background = WoodPalette.background,
    onBackground = WoodPalette.textPrimary,
    surface = WoodPalette.surface,
    onSurface = WoodPalette.textPrimary,
    surfaceVariant = WoodPalette.sunken,
    onSurfaceVariant = WoodPalette.textSecondary,
    surfaceContainerLowest = WoodPalette.raised,
    surfaceContainerLow = WoodPalette.surface,
    surfaceContainer = WoodPalette.surface,
    surfaceContainerHigh = WoodPalette.raised,
    surfaceContainerHighest = WoodPalette.raised,
    outline = WoodPalette.hairline,
    outlineVariant = WoodPalette.hairline,
    error = WoodPalette.danger,
    onError = Color(0xFFFFF6F2),
    errorContainer = WoodPalette.dangerSoft,
    onErrorContainer = WoodPalette.danger,
    scrim = Color(0xFF000000),
)

private val DarkScheme = darkColorScheme(
    primary = DarkPalette.accent,
    onPrimary = DarkPalette.onAccent,
    primaryContainer = DarkPalette.accentSoft,
    onPrimaryContainer = DarkPalette.accent,
    secondary = Color(0xFFB99A6C),
    onSecondary = Color(0xFF1B1408),
    secondaryContainer = DarkPalette.accentSoft,
    onSecondaryContainer = DarkPalette.accent,
    tertiary = Color(0xFF9C9484),
    onTertiary = Color(0xFF141311),
    background = DarkPalette.background,
    onBackground = DarkPalette.textPrimary,
    surface = DarkPalette.surface,
    onSurface = DarkPalette.textPrimary,
    surfaceVariant = DarkPalette.raised,
    onSurfaceVariant = DarkPalette.textSecondary,
    surfaceContainerLowest = DarkPalette.sunken,
    surfaceContainerLow = DarkPalette.surface,
    surfaceContainer = DarkPalette.raised,
    surfaceContainerHigh = DarkPalette.raised,
    surfaceContainerHighest = Color(0xFF2A2925),
    outline = DarkPalette.hairline,
    outlineVariant = DarkPalette.hairline,
    error = DarkPalette.danger,
    onError = Color(0xFF1B0C09),
    errorContainer = DarkPalette.dangerSoft,
    onErrorContainer = DarkPalette.danger,
    scrim = Color(0xFF000000),
)

/** 界面字体：系统中文字体；标题和 Wordmark 用衬线，数字和着法用等宽。 */
private val AppTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = 0.5.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
    ),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.2.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.3.sp),
)

/** 着法 / 数字：等宽 + tabular 数字，列对齐。 */
val MonoNumberStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontFeatureSettings = "tnum",
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ChessyTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val palette = if (darkTheme) DarkPalette else WoodPalette
    CompositionLocalProvider(LocalChessyPalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else WoodScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
