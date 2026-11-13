package app.chessy.ui.game

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import app.chessy.game.EvalView
import app.chessy.game.GameUiState
import app.chessy.game.MoveRecord
import app.chessy.game.MoveVerdict
import app.chessy.game.Phase
import app.chessy.ui.common.CapturedPieces
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.MaterialDiff
import app.chessy.ui.common.PillButton
import app.chessy.ui.common.PlayerAvatar
import app.chessy.ui.common.ThinkingDots
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette

/** 更多菜单：翻转棋盘、新对局、提和、认输、记谱速查、导出 PGN、设置。提和、认输从底部按钮行挪到这里。 */
@Composable
fun GameOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onFlip: () -> Unit,
    onNewGame: () -> Unit,
    onPgn: () -> Unit,
    onSettings: () -> Unit,
    onDraw: (() -> Unit)? = null,
    drawPending: Boolean = false,
    onResign: (() -> Unit)? = null,
    onNotation: (() -> Unit)? = null,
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
        if (onDraw != null) {
            DropdownMenuItem(
                text = { Text(if (drawPending) "已提和" else "提和", fontSize = 14.sp) },
                onClick = { onDismiss(); onDraw() },
                enabled = !drawPending,
                leadingIcon = { Icon(Icons.Filled.Handshake, null, Modifier.size(18.dp), tint = p.textSecondary) },
            )
        }
        if (onResign != null) {
            DropdownMenuItem(
                text = { Text("认输", fontSize = 14.sp) },
                onClick = { onDismiss(); onResign() },
                modifier = Modifier.testTag("menu_resign"),
                leadingIcon = { Icon(Icons.Filled.Flag, null, Modifier.size(18.dp), tint = p.textSecondary) },
            )
        }
        if (onNotation != null) {
            DropdownMenuItem(
                text = { Text("记谱速查", fontSize = 14.sp) },
                onClick = { onDismiss(); onNotation() },
                modifier = Modifier.testTag("menu_notation"),
                leadingIcon = { Icon(Icons.Filled.Info, null, Modifier.size(18.dp), tint = p.textSecondary) },
            )
        }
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

/** 棋盘模式开关：收起教练面板让棋盘尽量大 / 恢复。 */
@Composable
fun BoardFocusButton(focus: Boolean, onToggle: (Boolean) -> Unit) {
    ChessyIconButton(
        if (focus) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
        if (focus) "显示教练面板" else "棋盘模式",
        { onToggle(!focus) },
        modifier = Modifier.testTag("btn_focus"),
    )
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

/** 你这一侧：你吃掉的子 + 子力差；右侧是局势条那行字（人方视角）。 */
@Composable
fun MyBar(state: GameUiState, modifier: Modifier = Modifier, eval: EvalView? = null) {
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
        Spacer(Modifier.weight(1f))
        EvalWords(eval)
    }
}

/** 底部按钮行：悔棋、提示。对局结束后换成"悔棋 / 再来一局 / 分享"；提和、认输在右上角更多菜单里。 */
@Composable
fun GameActionRow(
    state: GameUiState,
    hintVisible: Boolean,
    hintEnabled: Boolean,
    onUndo: () -> Unit,
    onHint: () -> Unit,
    onRematch: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    /** 竖排（内屏横放的棋盘模式：侧栏窄但高）。 */
    vertical: Boolean = false,
) {
    val over = state.phase == Phase.GAME_OVER
    val buttons: @Composable (Modifier) -> Unit = { each ->
        PillButton(
            text = "悔棋",
            onClick = onUndo,
            modifier = each.testTag("btn_undo"),
            enabled = state.canUndo,
            height = 46.dp,
        )
        if (over) {
            PillButton(
                text = "再来一局",
                onClick = onRematch,
                modifier = each.testTag("btn_rematch"),
                primary = true,
                height = 46.dp,
            )
            PillButton(
                text = "分享",
                onClick = onShare,
                modifier = each.testTag("btn_share"),
                height = 46.dp,
            )
        } else {
            if (hintVisible) {
                PillButton(
                    text = "提示",
                    onClick = onHint,
                    modifier = each.testTag("btn_hint"),
                    enabled = hintEnabled,
                    height = 46.dp,
                    leadingIcon = Icons.Filled.Lightbulb,
                )
            }
        }
    }
    if (vertical) {
        Column(
            modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { buttons(Modifier.fillMaxWidth()) }
    } else {
        Row(
            modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) { buttons(Modifier.weight(1f)) }
    }
}

/**
 * 着法列表：两列"1. e4 e5"，当前步高亮，新的一步自动滚到底。
 * 人方每一步后面跟判语记号，点一步看"为什么？"。
 */
@Composable
fun MoveList(
    moves: List<MoveRecord>,
    verdicts: Map<Int, MoveVerdict> = emptyMap(),
    coachEnabled: Boolean = false,
    onAskWhy: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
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
                whiteIndex = whiteIndex,
                blackIndex = blackIndex,
                whiteHighlight = whiteIndex == moves.lastIndex,
                blackHighlight = blackIndex == moves.lastIndex,
                verdicts = verdicts,
                coachEnabled = coachEnabled,
                onAskWhy = onAskWhy,
            )
        }
    }
}

@Composable
private fun MoveRow(
    number: Int,
    white: MoveRecord?,
    black: MoveRecord?,
    whiteIndex: Int,
    blackIndex: Int,
    whiteHighlight: Boolean,
    blackHighlight: Boolean,
    verdicts: Map<Int, MoveVerdict>,
    coachEnabled: Boolean,
    onAskWhy: (Int) -> Unit,
) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$number.",
            modifier = Modifier.width(30.dp).padding(start = 8.dp),
            color = p.textTertiary,
            style = MonoNumberStyle,
        )
        MoveCell(
            san = white?.san,
            ply = whiteIndex,
            verdict = verdicts[whiteIndex],
            highlight = whiteHighlight,
            coachEnabled = coachEnabled && white != null,
            onAskWhy = onAskWhy,
            modifier = Modifier.weight(1f),
        )
        MoveCell(
            san = black?.san,
            ply = blackIndex,
            verdict = verdicts[blackIndex],
            highlight = blackHighlight,
            coachEnabled = coachEnabled && black != null,
            onAskWhy = onAskWhy,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MoveCell(
    san: String?,
    ply: Int,
    verdict: MoveVerdict?,
    highlight: Boolean,
    coachEnabled: Boolean,
    onAskWhy: (Int) -> Unit,
    modifier: Modifier,
) {
    val p = chessyPalette()
    Box(
        modifier
            .padding(end = 6.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (highlight) p.accentSoft else Color.Transparent)
            .then(
                if (coachEnabled) {
                    Modifier.clickable { onAskWhy(ply) }.testTag("move_$ply")
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                san ?: "",
                color = if (highlight) p.accent else p.textPrimary,
                fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
                style = MonoNumberStyle.copy(fontSize = 12.sp),
                maxLines = 1,
            )
            if (verdict != null) {
                Spacer(Modifier.width(2.dp))
                Text(
                    verdictMark(verdict),
                    color = verdictColor(verdict),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 记谱速查

private val NOTATION_PIECES = listOf(
    "K" to "王（King）",
    "Q" to "后（Queen）",
    "R" to "车（Rook）",
    "B" to "象（Bishop）",
    "N" to "马（Knight，K 已经给王用了）",
    "不写" to "兵：只写走到的格子",
)

private val NOTATION_READ = listOf(
    "Nf3" to "马走到 f3",
    "e4" to "兵走到 e4",
    "Nxd4" to "马吃掉 d4 上的子（x = 吃）",
    "exd5" to "e 线上的兵吃到 d5（兵吃子时写出发的那一列）",
    "Nbd2" to "两个马都能到 d2 时，写上出发的列：b 线那个马",
    "R1e2" to "两个车在同一列时，写出发的横排：第 1 排那个车",
)

private val NOTATION_SIGNS = listOf(
    "+" to "将军",
    "#" to "将杀，棋局结束",
    "O-O" to "短易位：王往 g 那边易位",
    "O-O-O" to "长易位：王往 c 那边易位",
    "e8=Q" to "兵走到 e8 升变成后",
    "3. Bc4" to "第 3 回合，白方走的",
    "3... Nf6" to "第 3 回合，黑方走的（三个点表示黑方）",
)

private val NOTATION_MARKS = listOf(
    "✓" to "最好的一步",
    "·" to "不错",
    "?!" to "不精确，有更好的",
    "?" to "错误",
    "??" to "严重错误（漏着）",
)

/** 记谱速查：棋子字母、怎么读一步棋、符号、着法记录里的小记号。 */
@Composable
fun NotationSheetContent(onClose: () -> Unit) {
    val p = chessyPalette()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("notation_sheet")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("记谱速查", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onClose).testTag("notation_close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, "关闭", Modifier.size(17.dp), tint = p.textTertiary)
            }
        }
        NotationSection("棋子字母", NOTATION_PIECES)
        NotationSection("一步棋怎么读", NOTATION_READ)
        NotationSection("符号", NOTATION_SIGNS)
        NotationSection("着法记录里的小记号", NOTATION_MARKS)
    }
}

@Composable
private fun NotationSection(title: String, rows: List<Pair<String, String>>) {
    val p = chessyPalette()
    Spacer(Modifier.height(14.dp))
    Text(title, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    for ((sym, meaning) in rows) {
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
            Text(
                sym,
                modifier = Modifier.width(84.dp),
                color = p.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                style = MonoNumberStyle,
            )
            Text(meaning, modifier = Modifier.weight(1f), color = p.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}
