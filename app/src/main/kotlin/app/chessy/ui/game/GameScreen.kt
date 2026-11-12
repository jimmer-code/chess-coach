package app.chessy.ui.game

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.core.Color as ChessColor
import app.chessy.game.GameEvent
import app.chessy.game.GameUiState
import app.chessy.game.Phase
import app.chessy.ui.LocalAppSettings
import app.chessy.ui.LocalBoardSkin
import app.chessy.ui.LocalSounds
import app.chessy.ui.board.BoardSkin
import app.chessy.ui.board.ChessBoard
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.PillButton
import app.chessy.ui.openings.OpeningUi
import app.chessy.ui.sound.GameSounds
import app.chessy.ui.sound.Haptics
import app.chessy.ui.theme.chessyPalette
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent

private enum class ConfirmKind { RESIGN, NEW_GAME }

/**
 * 对局页。紧凑（外屏）和宽屏（内屏）两套布局由窗口宽度切换（>= 600dp 为宽屏）。
 * 界面只读 GameViewModel 的状态；音效 / 触感由 GameEvent 驱动。
 */
@Composable
fun GameScreen(
    viewModel: GameViewModel,
    onBack: () -> Unit,
    onNewGame: () -> Unit,
    onSettings: () -> Unit,
    onHome: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val flipped by viewModel.flipped.collectAsStateWithLifecycle()
    val drawPending by viewModel.drawPending.collectAsStateWithLifecycle()
    val showEndCard by viewModel.showEndCard.collectAsStateWithLifecycle()
    val settings = LocalAppSettings.current
    val skin = LocalBoardSkin.current
    val sounds = LocalSounds.current
    val p = chessyPalette()
    val context = LocalContext.current
    val view = LocalView.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val latestSettings by rememberUpdatedState(settings)
    var confirm by remember { mutableStateOf<ConfirmKind?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is GameEvent.MovePlayed -> {
                    if (latestSettings.sound) sounds?.play(GameSounds.forMove(event))
                    if (latestSettings.haptics) {
                        val haptic = if (event.check || event.mate) Haptics.EMPHASIS else Haptics.MOVE
                        Haptics.perform(view, haptic)
                    }
                }
                GameEvent.IllegalMove -> {
                    if (latestSettings.sound) sounds?.play("illegal")
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.ILLEGAL)
                }
                is GameEvent.GameEnded -> {
                    val human = viewModel.state.value?.humanColor ?: ChessColor.WHITE
                    if (latestSettings.sound) sounds?.play(GameSounds.forEnd(event.result, human))
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.EMPHASIS)
                }
                is GameEvent.DrawOfferAnswered -> {
                    val name = viewModel.state.value?.opponent?.name ?: "对手"
                    if (latestSettings.sound) sounds?.play("notify")
                    scope.launch {
                        snackbar.showSnackbar(if (event.accepted) "${name}同意和棋" else "${name}想继续下")
                    }
                }
                is GameEvent.Error -> {
                    scope.launch {
                        val result = snackbar.showSnackbar(
                            message = event.message,
                            actionLabel = "重试",
                            withDismissAction = true,
                        )
                        if (result == SnackbarResult.ActionPerformed) viewModel.retry()
                    }
                }
            }
        }
    }

    if (state == null) {
        EmptyGame(onBack)
        return
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            val onMove: (String) -> Unit = viewModel::play
            val onLift: () -> Unit = {
                if (latestSettings.sound) sounds?.play("lift", volume = 0.35f)
                if (latestSettings.haptics) Haptics.perform(view, Haptics.LIFT)
            }
            val onIllegal: () -> Unit = {
                if (latestSettings.sound) sounds?.play("illegal")
                if (latestSettings.haptics) Haptics.perform(view, Haptics.ILLEGAL)
            }
            val onUndo = viewModel::undo
            val onDraw = viewModel::offerDraw
            val onResign = { confirm = ConfirmKind.RESIGN }
            val onRematch = viewModel::rematch
            val onShare = { sharePgn(context, viewModel.exportPgn()) }

            Crossfade(targetState = wide, animationSpec = tween(220), label = "game-layout") { isWide ->
                if (isWide) {
                    WideGame(
                        state = requireNotNull(state),
                        opening = opening,
                        flipped = flipped,
                        drawPending = drawPending,
                        skin = skin,
                        showCoordinates = settings.showCoordinates,
                        onBack = onBack,
                        onNewGame = { if (state?.phase == Phase.GAME_OVER) onNewGame() else confirm = ConfirmKind.NEW_GAME },
                        onSettings = onSettings,
                        onMove = onMove,
                        onLift = onLift,
                        onIllegal = onIllegal,
                        onUndo = onUndo,
                        onDraw = onDraw,
                        onResign = onResign,
                        onRematch = onRematch,
                        onShare = onShare,
                        onPgn = { sharePgn(context, viewModel.exportPgn()) },
                        onFlip = viewModel::toggleFlip,
                    )
                } else {
                    CompactGame(
                        state = requireNotNull(state),
                        opening = opening,
                        flipped = flipped,
                        drawPending = drawPending,
                        skin = skin,
                        showCoordinates = settings.showCoordinates,
                        onBack = onBack,
                        onNewGame = { if (state?.phase == Phase.GAME_OVER) onNewGame() else confirm = ConfirmKind.NEW_GAME },
                        onSettings = onSettings,
                        onMove = onMove,
                        onLift = onLift,
                        onIllegal = onIllegal,
                        onUndo = onUndo,
                        onDraw = onDraw,
                        onResign = onResign,
                        onRematch = onRematch,
                        onShare = onShare,
                        onPgn = { sharePgn(context, viewModel.exportPgn()) },
                        onFlip = viewModel::toggleFlip,
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).padding(bottom = 68.dp),
        )
    }

    val current = state
    if (showEndCard && current != null) {
        GameEndCard(
            state = current,
            onRematch = {
                viewModel.rematch()
            },
            onUndo = {
                viewModel.dismissEndCard()
                viewModel.undo()
            },
            onShare = { sharePgn(context, viewModel.exportPgn()) },
            onHome = onHome,
            onDismiss = viewModel::dismissEndCard,
        )
    }

    when (confirm) {
        ConfirmKind.RESIGN -> ConfirmDialog(
            title = "确定认输？",
            message = "这局会判你输，结束之后还能悔棋或再来一局。",
            confirmText = "认输",
            destructive = true,
            onConfirm = {
                confirm = null
                viewModel.resign()
            },
            onDismiss = { confirm = null },
        )
        ConfirmKind.NEW_GAME -> ConfirmDialog(
            title = "开新对局？",
            message = "当前这局还没下完，会被放弃；下完的棋谱可以在对局页导出。",
            confirmText = "开新局",
            destructive = false,
            onConfirm = {
                confirm = null
                onNewGame()
            },
            onDismiss = { confirm = null },
        )
        null -> Unit
    }
}

@Composable
private fun CompactGame(
    state: GameUiState,
    opening: OpeningUi?,
    flipped: Boolean,
    drawPending: Boolean,
    skin: BoardSkin,
    showCoordinates: Boolean,
    onBack: () -> Unit,
    onNewGame: () -> Unit,
    onSettings: () -> Unit,
    onMove: (String) -> Unit,
    onLift: () -> Unit,
    onIllegal: () -> Unit,
    onUndo: () -> Unit,
    onDraw: () -> Unit,
    onResign: () -> Unit,
    onRematch: () -> Unit,
    onShare: () -> Unit,
    onPgn: () -> Unit,
    onFlip: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val p = chessyPalette()

    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(46.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
            Box(Modifier.weight(1f)) { OpeningTitle(opening) }
            Box {
                MoreButton { menuOpen = true }
                GameOverflowMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    onFlip = onFlip,
                    onNewGame = onNewGame,
                    onPgn = onPgn,
                    onSettings = onSettings,
                )
            }
        }
        OpponentBar(state, Modifier.height(42.dp))
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val side = minOf(maxWidth, maxHeight)
            ChessBoard(
                fen = state.fen,
                modifier = Modifier.size(side).testTag("board"),
                skin = skin,
                flipped = (state.humanColor == ChessColor.BLACK) xor flipped,
                lastMove = state.lastMove,
                checkSquare = state.checkSquare,
                legalMoves = state.legalMoves,
                showCoordinates = showCoordinates,
                onMove = onMove,
                onIllegalDrop = onIllegal,
                onPieceLifted = { onLift() },
            )
        }
        MyBar(state, Modifier.height(18.dp))
        CoachBubble(state, Modifier.padding(horizontal = 4.dp, vertical = 3.dp), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        GameActionRow(
            state = state,
            drawPending = drawPending,
            onUndo = onUndo,
            onDraw = onDraw,
            onResign = onResign,
            onRematch = onRematch,
            onShare = onShare,
            modifier = Modifier.padding(bottom = 4.dp),
        )
    }
}

@Composable
private fun WideGame(
    state: GameUiState,
    opening: OpeningUi?,
    flipped: Boolean,
    drawPending: Boolean,
    skin: BoardSkin,
    showCoordinates: Boolean,
    onBack: () -> Unit,
    onNewGame: () -> Unit,
    onSettings: () -> Unit,
    onMove: (String) -> Unit,
    onLift: () -> Unit,
    onIllegal: () -> Unit,
    onUndo: () -> Unit,
    onDraw: () -> Unit,
    onResign: () -> Unit,
    onRematch: () -> Unit,
    onShare: () -> Unit,
    onPgn: () -> Unit,
    onFlip: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val p = chessyPalette()

    Row(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 棋盘：尽量大（正方形，取可用宽高的较小值）
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight)
            ChessBoard(
                fen = state.fen,
                modifier = Modifier.size(side).testTag("board"),
                skin = skin,
                flipped = (state.humanColor == ChessColor.BLACK) xor flipped,
                lastMove = state.lastMove,
                checkSquare = state.checkSquare,
                legalMoves = state.legalMoves,
                showCoordinates = showCoordinates,
                onMove = onMove,
                onIllegalDrop = onIllegal,
                onPieceLifted = { onLift() },
            )
        }

        // 右侧面板
        Column(Modifier.width(320.dp).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
                Text("对局", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Box {
                    MoreButton { menuOpen = true }
                    GameOverflowMenu(
                        expanded = menuOpen,
                        onDismiss = { menuOpen = false },
                        onFlip = onFlip,
                        onNewGame = onNewGame,
                        onPgn = onPgn,
                        onSettings = onSettings,
                    )
                }
            }
            OpponentBar(state, Modifier.height(42.dp))
            Spacer(Modifier.height(10.dp))
            OpeningCard(opening)
            Spacer(Modifier.height(10.dp))
            CoachBubble(state, maxLines = 2)
            Spacer(Modifier.height(10.dp))
            Text(
                "着法",
                color = p.textTertiary,
                fontSize = 10.sp,
                letterSpacing = 0.6.sp,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) { MoveList(state.moves) }
            MyBar(state, Modifier.height(20.dp))
            Spacer(Modifier.height(6.dp))
            GameActionRow(
                state = state,
                drawPending = drawPending,
                onUndo = onUndo,
                onDraw = onDraw,
                onResign = onResign,
                onRematch = onRematch,
                onShare = onShare,
            )
        }
    }
}

/** 结束卡片：自己画，不用系统对话框。可以关掉卡片继续看棋盘。 */
@Composable
private fun GameEndCard(
    state: GameUiState,
    onRematch: () -> Unit,
    onUndo: () -> Unit,
    onShare: () -> Unit,
    onHome: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = chessyPalette()
    val title = resultTitle(state.result, state.humanColor, state.opponent.name)
    val reason = endReasonText(state.endReason)
    Box(
        Modifier
            .fillMaxSize()
            .background(ComposeColor.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = p.raised,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 12.dp,
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .testTag("end_card")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(Modifier.padding(22.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = p.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "$reason · 共 ${(state.moves.size + 1) / 2} 回合",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                        )
                        Text(
                            "${state.opponent.name}（${state.opponent.subtitle}）",
                            color = p.textTertiary,
                            fontSize = 11.sp,
                        )
                    }
                    ChessyIconButton(Icons.Filled.Close, "关闭", onDismiss, tint = p.textTertiary)
                }
                Spacer(Modifier.height(18.dp))
                PillButton(
                    text = "再来一局",
                    onClick = onRematch,
                    modifier = Modifier.fillMaxWidth().testTag("end_rematch"),
                    primary = true,
                    height = 48.dp,
                    fontSize = 15.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onUndo, enabled = state.canUndo) {
                        Text("悔一步", color = if (state.canUndo) p.textSecondary else p.textTertiary, fontSize = 12.sp)
                    }
                    TextButton(onClick = onShare) {
                        Text("分享 PGN", color = p.textSecondary, fontSize = 12.sp)
                    }
                    TextButton(onClick = onHome) {
                        Text("回首页", color = p.textSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    destructive: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = chessyPalette()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.raised,
        titleContentColor = p.textPrimary,
        textContentColor = p.textSecondary,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(message, fontSize = 13.sp, lineHeight = 20.sp) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm_ok")) {
                Text(confirmText, color = if (destructive) p.danger else p.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = p.textSecondary, fontSize = 14.sp)
            }
        },
    )
}

@Composable
private fun EmptyGame(onBack: () -> Unit) {
    val p = chessyPalette()
    Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("还没有进行中的对局", color = p.textSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            PillButton("回首页", onClick = onBack)
        }
    }
}

private fun sharePgn(context: Context, pgn: String) {
    if (pgn.isBlank()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Chessy 棋谱")
        putExtra(Intent.EXTRA_TEXT, pgn)
    }
    context.startActivity(Intent.createChooser(intent, "分享棋谱"))
}
