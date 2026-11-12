package app.chessy.ui.common

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chessy.core.PieceType
import app.chessy.ui.theme.chessyPalette
import kotlin.math.PI
import kotlin.math.sin

/** 顶栏 / 工具区的小圆角图标按钮，40dp，点按反馈用默认 ripple。 */
@Composable
fun ChessyIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = chessyPalette().textPrimary,
) {
    Box(
        modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(21.dp), tint = tint)
    }
}

/** 主按钮 / 次按钮。置灰时底色和字色一起降级，一眼能看出来。 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    height: Dp = 46.dp,
    fontSize: TextUnit = 13.sp,
    leadingIcon: ImageVector? = null,
) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(14.dp)
    val background = when {
        !enabled -> p.sunken
        primary -> p.accent
        else -> p.raised
    }
    val contentColor = when {
        !enabled -> p.textTertiary.copy(alpha = 0.75f)
        primary -> p.onAccent
        else -> p.textPrimary
    }
    Row(
        modifier
            .height(height)
            .clip(shape)
            .background(background)
            .then(if (!primary && enabled) Modifier.border(1.dp, p.hairline, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, Modifier.size(fontSize.value.dp + 4.dp), tint = contentColor)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            color = contentColor,
            fontSize = fontSize,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 圆形字母头像（性格用第一个字：进 / 衡 / 稳）。 */
@Composable
fun PlayerAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    fontSize: TextUnit = 13.sp,
) {
    val p = chessyPalette()
    Box(
        modifier.size(size).clip(CircleShape).background(p.accentSoft).border(1.dp, p.hairline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.take(1),
            color = p.accent,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
        )
    }
}


/**
 * 吃掉的子：用皮肤的棋子小图（PieceIcon）排成一行。
 * 暗色主题下黑子加浅色描边，保证在深色托盘上看得清。
 */
@Composable
fun CapturedPieces(
    pieces: List<PieceType>,
    white: Boolean,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.sp,
    maxShown: Int = 9,
) {
    if (pieces.isEmpty()) return
    val p = chessyPalette()
    val shown = pieces.take(maxShown)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // 真实棋子小图（PieceIcon，素材没好时它自己降级成字形）
        val skin = app.chessy.ui.LocalBoardSkin.current
        val iconSize = with(androidx.compose.ui.platform.LocalDensity.current) { (fontSize.toPx() * 1.55f).toDp() }
        // 暗色主题下黑子和深色底几乎一样，加一圈浅色描边
        val outline = if (p.dark && !white) p.textSecondary.copy(alpha = 0.85f) else androidx.compose.ui.graphics.Color.Unspecified
        shown.forEach { type ->
            app.chessy.ui.board.PieceIcon(fenLetter(type, white), skin, Modifier.size(iconSize), outline = outline)
        }
        if (pieces.size > maxShown) {
            Text(
                "+${pieces.size - maxShown}",
                color = p.textTertiary,
                fontSize = fontSize * 0.8f,
                modifier = Modifier.padding(start = 2.dp),
            )
        }
    }
}

/** 子力差。只在有优势的一侧显示 "+N"。 */
@Composable
fun MaterialDiff(diff: Int, modifier: Modifier = Modifier) {
    if (diff <= 0) return
    Text(
        "+$diff",
        modifier = modifier,
        color = chessyPalette().textSecondary,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
    )
}

/** 对手思考中的三点动画。只在 OPPONENT_THINKING 时被组合，所以其他时候不重绘。 */
@Composable
fun ThinkingDots(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "thinking")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Restart),
        label = "thinking-phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(3) { i ->
            val wave = (sin((t - i * 0.18f) * 2.0 * PI).toFloat() + 1f) / 2f
            Box(
                Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.25f + 0.65f * wave)),
            )
        }
    }
}

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    Box(modifier.height(1.dp).background(chessyPalette().hairline))
}

/** 小标题：分段标题统一用这个，保持字重和字色一致。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        color = chessyPalette().textTertiary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.6.sp,
    )
}

/** 一行设置项标题 + 说明（开关右侧）。 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable () -> Unit,
) {
    val p = chessyPalette()
    Row(
        modifier.height(54.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(subtitle, color = p.textTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

/** 药丸分段选择器（执子、辅助档位、皮肤共用）。 */
@Composable
fun <T> SegmentedChoice(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 38.dp,
) {
    val p = chessyPalette()
    Row(
        modifier.height(height).clip(RoundedCornerShape(12.dp)).background(p.sunken).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(height - 6.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .then(if (active) Modifier.background(p.raised) else Modifier)
                    .clickable { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (active) p.textPrimary else p.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** PieceType + 颜色 → FEN 字母（白大写、黑小写）。 */
private fun fenLetter(t: PieceType, white: Boolean): Char {
    val c = when (t) {
        PieceType.PAWN -> 'p'; PieceType.KNIGHT -> 'n'; PieceType.BISHOP -> 'b'
        PieceType.ROOK -> 'r'; PieceType.QUEEN -> 'q'; PieceType.KING -> 'k'
    }
    return if (white) c.uppercaseChar() else c
}
