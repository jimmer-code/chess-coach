package app.chessy.ui.game

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.core.Color as ChessColor
import app.chessy.game.CoachUiState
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
import app.chessy.ui.sound.GameSounds
import app.chessy.ui.sound.Haptics
import app.chessy.ui.theme.chessyPalette
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent

private enum class ConfirmKind { RESIGN, NEW_GAME }

/**
 * 对局页。紧凑（外屏）和宽屏（内屏）两套布局由窗口宽度切换（>= 600dp 为宽屏）。
 * 界面只读 GameViewModel 的对局状态和 CoachUiState；音效 / 触感由 GameEvent 驱动。
 */
@Composable
fun GameScreen(
    viewModel: GameViewModel,
    onBack: () -> Unit,
    onNewGame: () -> Unit,
    onSettings: () -> Unit,
    onHome: () -> Unit,
    /** 切换棋盘模式（存进设置）。 */
    onBoardFocus: (Boolean) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val coach by viewModel.coachState.collectAsStateWithLifecycle()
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
    var openingPanel by remember { mutableStateOf(false) }
    var notationOpen by remember { mutableStateOf(false) }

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
            // 两栏只给横着的大屏（内屏横放）。内屏竖放约 608×859dp，虽然宽过 600dp，
            // 但两栏会把棋盘挤到约 240dp，所以竖着的屏幕一律用上下排布，棋盘占满宽度。
            val wide = maxWidth >= 600.dp && maxWidth > maxHeight
            val focus = settings.boardFocus
            // 折叠 / 展开时收起开局面板，避免外屏的内联面板变成底部弹层。
            LaunchedEffect(wide) { openingPanel = false }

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
            val onPgn = { sharePgn(context, viewModel.exportPgn()) }
            val onFlip = viewModel::toggleFlip
            val onHint = viewModel::requestHint
            val onHintClose = viewModel::dismissHint
            val onWhy: (Int) -> Unit = viewModel::askWhy

            Crossfade(targetState = wide, animationSpec = tween(220), label = "game-layout") { isWide ->
                if (isWide) {
                    WideGame(
                        state = requireNotNull(state),
                        coach = coach,
                        flipped = flipped,
                        drawPending = drawPending,
                        skin = skin,
                        showCoordinates = settings.showCoordinates,
                        focus = focus,
                        onFocus = onBoardFocus,
                        openingExpanded = openingPanel,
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
                        onPgn = onPgn,
                        onFlip = onFlip,
                        onToggleOpening = { openingPanel = !openingPanel },
                        onHint = onHint,
                        onHintClose = onHintClose,
                        onHintWhy = viewModel::askHintWhy,
                        onWalkClose = viewModel::dismissWalk,
                        onNotation = { notationOpen = true },
                        onWhy = onWhy,
                    )
                } else {
                    CompactGame(
                        state = requireNotNull(state),
                        coach = coach,
                        flipped = flipped,
                        drawPending = drawPending,
                        skin = skin,
                        showCoordinates = settings.showCoordinates,
                        focus = focus,
                        onFocus = onBoardFocus,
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
                        onPgn = onPgn,
                        onFlip = onFlip,
                        onOpenOpening = { openingPanel = true },
                        onHint = onHint,
                        onHintClose = onHintClose,
                        onHintWhy = viewModel::askHintWhy,
                        onWalkClose = viewModel::dismissWalk,
                        onNotation = { notationOpen = true },
                        onWhy = onWhy,
                    )
                }
            }

            // 外屏的开局树：底部面板。
            if (!wide && openingPanel) {
                CoachBottomSheet(onDismiss = { openingPanel = false }) {
                    OpeningPanelContent(coach.opening, coach.openingBranches)
                }
            }
            // 记谱速查。
            if (notationOpen) {
                CoachBottomSheet(onDismiss = { notationOpen = false }) {
                    NotationSheetContent(onClose = { notationOpen = false })
                }
            }
            // "为什么？"面板。
            coach.why?.let { why ->
                CoachBottomSheet(onDismiss = viewModel::dismissWhy) {
                    WhyPanelContent(why, onClose = viewModel::dismissWhy)
                }
            }
            // 规则卡。
            coach.ruleCard?.let { card ->
                RuleCardOverlay(card, onDismiss = viewModel::dismissRuleCard)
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

/** 没有教练气泡时的兜底文案（M1 的"它走了什么 / 轮到你了"）。 */
private fun coachLine(state: GameUiState): String {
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

@Composable
private fun CompactGame(
    state: GameUiState,
    coach: CoachUiState,
    flipped: Boolean,
    drawPending: Boolean,
    skin: BoardSkin,
    showCoordinates: Boolean,
    focus: Boolean,
    onFocus: (Boolean) -> Unit,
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
    onOpenOpening: () -> Unit,
    onHint: () -> Unit,
    onHintClose: () -> Unit,
    onHintWhy: () -> Unit,
    onWhy: (Int) -> Unit,
    onWalkClose: () -> Unit,
    onNotation: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // 提示的"为什么"讲解：翻到第几页；棋盘显示这一页的局面
    val walk = coach.walk.takeIf { coach.enabled }
    var walkIndex by remember(walk) { mutableStateOf(0) }
    val page = walk?.steps?.getOrNull(walkIndex)

    // 棋盘模式：收起开局条、局势条和教练气泡，棋盘左右也不留边。
    Column(Modifier.fillMaxSize().padding(horizontal = if (focus) 0.dp else 8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(horizontal = if (focus) 4.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
            Box(Modifier.weight(1f)) { if (!focus) OpeningBar(coach.opening, onOpenOpening) }
            BoardFocusButton(focus, onFocus)
            Box {
                MoreButton { menuOpen = true }
                GameOverflowMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    onFlip = onFlip,
                    onNewGame = onNewGame,
                    onPgn = onPgn,
                    onSettings = onSettings,
                    onDraw = onDraw.takeIf { state.phase != Phase.GAME_OVER },
                    drawPending = drawPending,
                    onResign = onResign.takeIf { state.phase != Phase.GAME_OVER },
                    onNotation = onNotation,
                )
            }
        }
        OpponentBar(state, Modifier.height(42.dp))
        // 45° 棋盘横长：占满宽度，贴着下面的局势条放，上方给后排棋子的头留空。
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ChessBoard(
                fen = page?.fen ?: state.fen,
                modifier = Modifier.fillMaxSize().testTag("board"),
                // 棋盘模式下面没有教练区，往中间挪一点，不让上方空一大片。
                verticalBias = if (focus) 0.7f else 1f,
                skin = skin,
                flipped = (state.humanColor == ChessColor.BLACK) xor flipped,
                lastMove = if (page != null) page.lastMove else state.lastMove,
                checkSquare = if (page != null) null else state.checkSquare,
                legalMoves = if (page != null) emptyMap() else state.legalMoves,
                overlay = page?.overlay ?: coach.overlay,
                showCoordinates = showCoordinates,
                onMove = onMove,
                onIllegalDrop = onIllegal,
                onPieceLifted = { onLift() },
            )
        }
        // 局势条放在棋盘下沿：立体棋子会探出棋盘上沿，放上面会被挡住。
        if (coach.enabled && !focus) {
            EvalStrip(
                eval = coach.eval,
                humanColor = state.humanColor,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).height(6.dp),
            )
        }
        MyBar(state, Modifier.height(18.dp).padding(horizontal = if (focus) 8.dp else 0.dp),
            eval = coach.eval.takeIf { coach.enabled && !focus })
        if (walk != null) {
            // 讲解时卡片占掉教练区和按钮行（同样的高度），棋盘不跳
            WalkCard(
                walk = walk,
                index = walkIndex,
                onIndex = { walkIndex = it },
                onClose = onWalkClose,
                modifier = Modifier.height(100.dp).padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 4.dp),
            )
            return@Column
        }
        // 教练区固定高度：气泡和提示卡切换时棋盘不跳。棋盘模式下只在点了提示时出现。
        Box(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 4.dp, vertical = 2.dp)) {
            val hint = coach.hint
            if (coach.enabled && hint != null) {
                HintCard(
                    hint = hint,
                    onClose = onHintClose,
                    onWhy = onHintWhy,
                    modifier = Modifier.fillMaxSize(),
                    maxLines = 3,
                )
            } else if (!focus) {
                CoachBubbleView(
                    coach = coach,
                    fallbackText = coachLine(state),
                    onWhy = { coach.bubble?.ply?.let(onWhy) },
                    maxLines = 2,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        GameActionRow(
            state = state,
            hintVisible = coach.enabled,
            hintEnabled = state.phase == Phase.HUMAN_TO_MOVE,
            onUndo = onUndo,
            onHint = onHint,
            onRematch = onRematch,
            onShare = onShare,
            modifier = Modifier.padding(bottom = 4.dp).padding(horizontal = if (focus) 8.dp else 0.dp),
        )
    }
}

@Composable
private fun WideGame(
    state: GameUiState,
    coach: CoachUiState,
    flipped: Boolean,
    drawPending: Boolean,
    skin: BoardSkin,
    showCoordinates: Boolean,
    focus: Boolean,
    onFocus: (Boolean) -> Unit,
    openingExpanded: Boolean,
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
    onToggleOpening: () -> Unit,
    onHint: () -> Unit,
    onHintClose: () -> Unit,
    onHintWhy: () -> Unit,
    onWhy: (Int) -> Unit,
    onWalkClose: () -> Unit,
    onNotation: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // 提示的"为什么"讲解：翻到第几页；棋盘显示这一页的局面
    val walk = coach.walk.takeIf { coach.enabled }
    var walkIndex by remember(walk) { mutableStateOf(0) }
    val page = walk?.steps?.getOrNull(walkIndex)
    val p = chessyPalette()

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        // 普通：面板 320dp + 局势条 16dp 的槽位，剩下的宽度全给棋盘（45° 棋盘横长，内屏横放约 540dp 宽）。
        // 棋盘模式：面板只留对手 / 自己 / 提示 / 按钮，压到 240dp，棋盘再宽一圈。
        val panelWidth = if (focus) 240.dp else 320.dp

        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            ChessBoard(
                fen = page?.fen ?: state.fen,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("board"),
                verticalBias = 0.5f,
                skin = skin,
                flipped = (state.humanColor == ChessColor.BLACK) xor flipped,
                lastMove = if (page != null) page.lastMove else state.lastMove,
                checkSquare = if (page != null) null else state.checkSquare,
                legalMoves = if (page != null) emptyMap() else state.legalMoves,
                overlay = page?.overlay ?: coach.overlay,
                showCoordinates = showCoordinates,
                onMove = onMove,
                onIllegalDrop = onIllegal,
                onPieceLifted = { onLift() },
            )

            Spacer(Modifier.width(4.dp))
            if (coach.enabled && !focus) {
                EvalBarVertical(
                    eval = coach.eval,
                    humanColor = state.humanColor,
                    modifier = Modifier.width(8.dp).fillMaxHeight(0.72f),
                )
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.width(4.dp))

            Column(Modifier.width(panelWidth).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
                    Text("对局", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    BoardFocusButton(focus, onFocus)
                    Box {
                        MoreButton { menuOpen = true }
                        GameOverflowMenu(
                            expanded = menuOpen,
                            onDismiss = { menuOpen = false },
                            onFlip = onFlip,
                            onNewGame = onNewGame,
                            onPgn = onPgn,
                            onSettings = onSettings,
                            onDraw = onDraw.takeIf { state.phase != Phase.GAME_OVER },
                            drawPending = drawPending,
                            onResign = onResign.takeIf { state.phase != Phase.GAME_OVER },
                            onNotation = onNotation,
                        )
                    }
                }
                OpponentBar(state, Modifier.height(42.dp))
                if (focus) {
                    // 棋盘模式：只在点了提示时显示提示卡，其余空着。
                    if (walk != null) {
                        Spacer(Modifier.height(12.dp))
                        WalkCard(walk, walkIndex, { walkIndex = it }, onWalkClose, maxLines = 8)
                    } else if (coach.enabled && coach.hint != null) {
                        Spacer(Modifier.height(12.dp))
                        HintCard(
                            hint = coach.hint,
                            onClose = onHintClose,
                            onWhy = onHintWhy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            maxLines = 6,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                } else {
                    Spacer(Modifier.height(8.dp))
                    OpeningCard(
                        opening = coach.opening,
                        expanded = openingExpanded,
                        onClick = onToggleOpening,
                    )
                    Spacer(Modifier.height(8.dp))
                    EvalWords(coach.eval.takeIf { coach.enabled })
                    if (openingExpanded && coach.opening != null) {
                        // 展开开局树时让它占满面板下半部分，棋盘不动；着法列表暂时让位。
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(p.surface)
                                .border(1.dp, p.hairline, RoundedCornerShape(14.dp)),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = 10.dp, bottom = 22.dp),
                            ) {
                                OpeningPanelContent(coach.opening, coach.openingBranches)
                            }
                            // 内容还能往下滚时，底部渐隐，避免文字被边框硬切。
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .background(Brush.verticalGradient(listOf(ComposeColor.Transparent, p.surface))),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    } else {
                        if (walk != null) {
                            Spacer(Modifier.height(8.dp))
                            WalkCard(walk, walkIndex, { walkIndex = it }, onWalkClose, maxLines = 8)
                        } else if (coach.enabled && coach.hint != null) {
                            Spacer(Modifier.height(8.dp))
                            HintCard(
                                hint = coach.hint,
                                onClose = onHintClose,
                                onWhy = onHintWhy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                maxLines = 4,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        CoachBubbleView(
                            coach = coach,
                            fallbackText = coachLine(state),
                            onWhy = { coach.bubble?.ply?.let(onWhy) },
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth().height(58.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.padding(start = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("着法", color = p.textTertiary, fontSize = 10.sp, letterSpacing = 0.6.sp)
                            Spacer(Modifier.width(6.dp))
                            // 记谱看不懂：点这个问号看速查卡
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, p.textTertiary.copy(alpha = 0.6f), CircleShape)
                                    .clickable(onClick = onNotation)
                                    .testTag("notation_help"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("?", color = p.textTertiary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            MoveList(
                                moves = state.moves,
                                verdicts = coach.verdicts,
                                coachEnabled = coach.enabled,
                                onAskWhy = onWhy,
                            )
                        }
                    }
                }
                // 内屏的局势文字已经在右侧面板顶部，这里不再重复。
                MyBar(state, Modifier.height(20.dp))
                Spacer(Modifier.height(6.dp))
                GameActionRow(
                    state = state,
                    hintVisible = coach.enabled,
                    hintEnabled = state.phase == Phase.HUMAN_TO_MOVE,
                    onUndo = onUndo,
                    onHint = onHint,
                    onRematch = onRematch,
                    onShare = onShare,
                    vertical = focus,
                )
            }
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
