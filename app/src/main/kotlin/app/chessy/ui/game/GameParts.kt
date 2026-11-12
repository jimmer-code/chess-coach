package app.chessy.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chessy.core.Color as ChessColor
import app.chessy.game.GameUiState
import app.chessy.game.MoveRecord
import app.chessy.game.Phase
import app.chessy.ui.common.CapturedPieces
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.MaterialDiff
import app.chessy.ui.common.PillButton
import app.chessy.ui.common.PlayerAvatar
import app.chessy.ui.common.ThinkingDots
import app.chessy.ui.openings.OpeningUi
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette

/** 顶栏里的开局名。点一下弹出英文名和 ECO；还没识别到时显示"开局"。 */
@Composable
fun OpeningTitle(opening: OpeningUi?, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = opening != null) { expanded = true }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                opening?.nameZh ?: "开局",
                color = p.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (opening != null) {
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "开局详情",
                    Modifier.size(15.dp),
                    tint = p.textTertiary,
                )
            }
        }
        if (opening != null) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = p.raised,
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(opening.nameZh, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(3.dp))
                    Text("${opening.eco} · ${opening.nameEn}", color = p.textSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(3.dp))
                    Text("第 ${opening.ply / 2 + 1} 回合起", color = p.textTertiary, fontSize = 11.sp)
                }
            }
        }
    }
}

/** 更多菜单：翻转棋盘、新对局、导出 PGN、设置。 */
@Composable
fun GameOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onFlip: () -> Unit,
    onNewGame: () -> Unit,
    onPgn: () -> Unit,
    onSettings: () -> Unit,
) {
    val p = chessyPalette()
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = p.raised,
        shape = RoundedCornerShape(14.dp),
    ) {
        DropdownMenuItem(
            text = { Text("翻转棋盘", fontSize = 14.sp) },
            onClick = { onDismiss(); onFlip() },
            leadingIcon = { Icon(Icons.Filled.SwapVert, null, Modifier.size(18.dp), tint = p.textSecondary) },
        )
        DropdownMenuItem(
            text = { Text("新对局", fontSize = 14.sp) },
            onClick = { onDismiss(); onNewGame() },
            leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp), tint = p.textSecondary) },
        )
        DropdownMenuItem(
            text = { Text("导出 PGN", fontSize = 14.sp) },
            onClick = { onDismiss(); onPgn() },
            leadingIcon = { Icon(Icons.Filled.Share, null, Modifier.size(18.dp), tint = p.textSecondary) },
        )
        DropdownMenuItem(
            text = { Text("设置", fontSize = 14.sp) },
            onClick = { onDismiss(); onSettings() },
            leadingIcon = { Icon(Icons.Filled.Settings, null, Modifier.size(18.dp), tint = p.textSecondary) },
        )
    }
}

@Composable
fun MoreButton(onClick: () -> Unit) {
    ChessyIconButton(Icons.Filled.MoreVert, "更多", onClick)
}

/** 对手条：字母头像、名字、副标题、思考动画、对手吃到的子 + 子力差。 */
@Composable
fun OpponentBar(state: GameUiState, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val opponentIsBlack = state.humanColor == ChessColor.WHITE
    val trophies = if (opponentIsBlack) state.capturedByBlack else state.capturedByWhite
    val diff = if (opponentIsBlack) -state.materialDiff else state.materialDiff
    val thinking = state.phase == Phase.OPPONENT_THINKING

    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerAvatar(state.opponent.name, size = 30.dp, fontSize = 13.sp)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.opponent.name,
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (thinking) {
                    Spacer(Modifier.width(7.dp))
                    ThinkingDots(p.accent)
                }
            }
            Text(
                state.opponent.subtitle,
                color = p.textSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        CapturedPieces(trophies, white = state.humanColor == ChessColor.WHITE)
        Spacer(Modifier.width(5.dp))
        MaterialDiff(diff)
    }
}

/** 你这一侧：你吃掉的子 + 子力差。 */
@Composable
fun MyBar(state: GameUiState, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val youAreWhite = state.humanColor == ChessColor.WHITE
    val trophies = if (youAreWhite) state.capturedByWhite else state.capturedByBlack
    val diff = if (youAreWhite) state.materialDiff else -state.materialDiff
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("你", color = p.textTertiary, fontSize = 10.sp)
        Spacer(Modifier.width(8.dp))
        CapturedPieces(trophies, white = !youAreWhite, fontSize = 12.sp)
        Spacer(Modifier.width(5.dp))
        MaterialDiff(diff)
    }
}

/** 教练气泡（M2 的位置）。现在只报状态：轮到谁、对手在想、对手刚走的着法、将军。 */
@Composable
fun CoachBubble(state: GameUiState, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val p = chessyPalette()
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().border(1.dp, p.hairline, RoundedCornerShape(12.dp)),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(p.accent))
            Spacer(Modifier.width(9.dp))
            Text(
                coachLine(state),
                color = p.textPrimary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun coachLine(state: GameUiState): String {
    val opponent = state.opponent.name
    if (state.phase == Phase.GAME_OVER) {
        val title = resultTitle(state.result, state.humanColor, opponent)
        val reason = endReasonText(state.endReason)
        return if (reason.isEmpty()) title else "$title · $reason"
    }
    if (state.checkSquare != null) return "你被将军了！"
    if (state.phase == Phase.OPPONENT_THINKING) return "${opponent}在想…"
    if (state.phase == Phase.LOADING) return "准备中…"
    val last = state.moves.lastOrNull() ?: return "轮到你了"
    return if (last.byHuman) "你：${translateSan(last.san)}" else "$opponent：${translateSan(last.san)}"
}

/** 底部按钮行。对局结束后换成"再来一局 / 分享"。 */
@Composable
fun GameActionRow(
    state: GameUiState,
    drawPending: Boolean,
    onUndo: () -> Unit,
    onDraw: () -> Unit,
    onResign: () -> Unit,
    onRematch: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val over = state.phase == Phase.GAME_OVER
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PillButton(
            text = "悔棋",
            onClick = onUndo,
            modifier = Modifier.weight(1f).testTag("btn_undo"),
            enabled = state.canUndo,
            height = 46.dp,
        )
        if (over) {
            PillButton(
                text = "再来一局",
                onClick = onRematch,
                modifier = Modifier.weight(1f).testTag("btn_rematch"),
                primary = true,
                height = 46.dp,
            )
            PillButton(
                text = "分享",
                onClick = onShare,
                modifier = Modifier.weight(1f).testTag("btn_share"),
                height = 46.dp,
            )
        } else {
            PillButton(
                text = if (drawPending) "已提和" else "提和",
                onClick = onDraw,
                modifier = Modifier.weight(1f).testTag("btn_draw"),
                enabled = !drawPending,
                height = 46.dp,
            )
            PillButton(
                text = "认输",
                onClick = onResign,
                modifier = Modifier.weight(1f).testTag("btn_resign"),
                height = 46.dp,
            )
        }
    }
}

/** 宽屏右侧的开局卡片。 */
@Composable
fun OpeningCard(opening: OpeningUi?, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    var expanded by remember { mutableStateOf(false) }
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, p.hairline, RoundedCornerShape(14.dp))
            .clickable(enabled = opening != null) { expanded = !expanded },
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("开局", color = p.textTertiary, fontSize = 10.sp, letterSpacing = 0.6.sp)
                Spacer(Modifier.weight(1f))
                if (opening != null) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起" else "展开",
                        Modifier.size(18.dp),
                        tint = p.textTertiary,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                opening?.nameZh ?: "还没进开局库",
                color = p.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded && opening != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    "${opening.eco} · ${opening.nameEn}",
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                )
            }
        }
    }
}

/** 着法列表：两列"1. e4 e5"，当前步高亮，新的一步自动滚到底。 */
@Composable
fun MoveList(moves: List<MoveRecord>, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val listState = rememberLazyListState()
    val rows = (moves.size + 1) / 2
    LaunchedEffect(moves.size) {
        if (rows > 0) listState.animateScrollToItem(rows - 1)
    }
    if (moves.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("还没有走子", color = p.textTertiary, fontSize = 12.sp)
        }
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        items(rows) { row ->
            val whiteIndex = row * 2
            val blackIndex = row * 2 + 1
            MoveRow(
                number = row + 1,
                white = moves.getOrNull(whiteIndex),
                black = moves.getOrNull(blackIndex),
                whiteHighlight = whiteIndex == moves.lastIndex,
                blackHighlight = blackIndex == moves.lastIndex,
            )
        }
    }
}

@Composable
private fun MoveRow(
    number: Int,
    white: MoveRecord?,
    black: MoveRecord?,
    whiteHighlight: Boolean,
    blackHighlight: Boolean,
) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$number.",
            modifier = Modifier.width(30.dp).padding(start = 8.dp),
            color = p.textTertiary,
            style = MonoNumberStyle,
        )
        MoveCell(white?.san, highlight = whiteHighlight, Modifier.weight(1f))
        MoveCell(black?.san, highlight = blackHighlight, Modifier.weight(1f))
    }
}

@Composable
private fun MoveCell(san: String?, highlight: Boolean, modifier: Modifier) {
    val p = chessyPalette()
    Box(
        modifier
            .padding(end = 6.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (highlight) p.accentSoft else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(
            san ?: "",
            color = if (highlight) p.accent else p.textPrimary,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
            style = MonoNumberStyle.copy(fontSize = 12.sp),
            maxLines = 1,
        )
    }
}
