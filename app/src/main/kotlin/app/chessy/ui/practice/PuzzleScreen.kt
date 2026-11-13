package app.chessy.ui.practice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.game.CoachBubble
import app.chessy.game.CoachUiState
import app.chessy.game.WalkPage
import app.chessy.game.WalkView
import app.chessy.practice.PracticeController
import app.chessy.practice.PracticeEvent
import app.chessy.practice.PracticeMode
import app.chessy.practice.PuzzleResult
import app.chessy.practice.PuzzleStatus
import app.chessy.practice.PuzzleUiState
import app.chessy.ui.LocalAppSettings
import app.chessy.ui.LocalBoardSkin
import app.chessy.ui.LocalSounds
import app.chessy.ui.board.ChessBoard
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.PillButton
import app.chessy.ui.game.CoachBubbleView
import app.chessy.ui.game.WalkCard
import app.chessy.ui.sound.Haptics
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette

/**
 * 做题页（PLAN ⑧）。布局照对局页：顶部返回 + 任务 + 进度 + 题目分，中间棋盘，
 * 下面教练气泡 / 结果卡，最下面按钮行；内屏横放棋盘在左、面板在右。
 * 只读 [PracticeController.state]，只调它的方法，不做判题逻辑。
 *
 * 进入时 `start(mode)`，离开时 `leave()`（做到一半的题不计分）。
 */
@Composable
fun PuzzleScreen(
    controller: PracticeController,
    mode: PracticeMode,
    onBack: () -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val settings = LocalAppSettings.current
    val sounds = LocalSounds.current
    val view = LocalView.current
    val latestSettings by rememberUpdatedState(settings)
    val p = chessyPalette()

    // 音效 / 触感：走子按吃子 / 将军 / 易位 / 升变选；对错和终局另外给。
    LaunchedEffect(controller) {
        controller.events.collect { event ->
            when (event) {
                is PracticeEvent.Moved -> {
                    if (latestSettings.sound) sounds?.play(moveSound(event))
                    if (latestSettings.haptics) {
                        Haptics.perform(view, if (event.check) Haptics.EMPHASIS else Haptics.MOVE)
                    }
                }
                PracticeEvent.Correct -> {
                    if (latestSettings.sound) sounds?.play("notify")
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.MOVE)
                }
                PracticeEvent.Wrong, PracticeEvent.Illegal -> {
                    if (latestSettings.sound) sounds?.play("illegal")
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.ILLEGAL)
                }
                PracticeEvent.Solved -> {
                    if (latestSettings.sound) sounds?.play("game_win")
                    if (latestSettings.haptics) Haptics.perform(view, Haptics.EMPHASIS)
                }
                is PracticeEvent.Error -> Unit
            }
        }
    }
    LaunchedEffect(controller, mode) { controller.start(mode) }
    DisposableEffect(controller) {
        onDispose { controller.leave() }
    }

    val onLift: () -> Unit = {
        if (latestSettings.sound) sounds?.play("lift", volume = 0.35f)
        if (latestSettings.haptics) Haptics.perform(view, Haptics.LIFT)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        if (state.status == PuzzleStatus.EMPTY) {
            Column(Modifier.fillMaxSize().testTag("puzzle_screen")) {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回练习页", onBack)
                    Spacer(Modifier.width(4.dp))
                    Text(modeTitle(mode), color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PuzzleEmptyCard(mode, onBack, Modifier.padding(28.dp))
                }
            }
            return
        }

        val walk = state.walk?.takeIf { it.steps.isNotEmpty() }
        var walkIndex by remember(walk) { mutableStateOf(0) }
        val page = walk?.steps?.getOrNull(walkIndex)
        val onHint: () -> Unit = controller::hint
        val onSolution: () -> Unit = controller::showSolution
        val onRetry: () -> Unit = controller::retry
        val onNext: () -> Unit = controller::next
        val onWhy: () -> Unit = controller::askWhy
        val onWalkClose: () -> Unit = controller::dismissWhy

        BoxWithConstraints(Modifier.fillMaxSize()) {
            // 两栏只给横着的大屏（内屏横放），和 PLAN 8.3 的对局页一致。
            val wide = maxWidth >= 600.dp && maxWidth > maxHeight
            if (wide) {
                WidePuzzle(
                    state = state,
                    walk = walk,
                    page = page,
                    walkIndex = walkIndex,
                    onIndex = { walkIndex = it },
                    onBack = onBack,
                    onHint = onHint,
                    onSolution = onSolution,
                    onRetry = onRetry,
                    onNext = onNext,
                    onWhy = onWhy,
                    onWalkClose = onWalkClose,
                    onMove = controller::play,
                    onLift = onLift,
                )
            } else {
                CompactPuzzle(
                    state = state,
                    walk = walk,
                    page = page,
                    walkIndex = walkIndex,
                    onIndex = { walkIndex = it },
                    onBack = onBack,
                    onHint = onHint,
                    onSolution = onSolution,
                    onRetry = onRetry,
                    onNext = onNext,
                    onWhy = onWhy,
                    onWalkClose = onWalkClose,
                    onMove = controller::play,
                    onLift = onLift,
                )
            }
        }
    }
}

@Composable
private fun CompactPuzzle(
    state: PuzzleUiState,
    walk: WalkView?,
    page: WalkPage?,
    walkIndex: Int,
    onIndex: (Int) -> Unit,
    onBack: () -> Unit,
    onHint: () -> Unit,
    onSolution: () -> Unit,
    onRetry: () -> Unit,
    onNext: () -> Unit,
    onWhy: () -> Unit,
    onWalkClose: () -> Unit,
    onMove: (String) -> Unit,
    onLift: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp).testTag("puzzle_screen")) {
        PuzzleHeader(state, onBack)
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
            // 贴顶放：下面的结果卡出现、消失时棋盘不上下跳。
            PuzzleBoard(state, page, Modifier.fillMaxSize(), onMove, onLift, verticalBias = 0f)
        }
        Spacer(Modifier.height(4.dp))
        if (walk != null) {
            WalkCard(
                walk = walk,
                index = walkIndex,
                onIndex = onIndex,
                onClose = onWalkClose,
                modifier = Modifier.fillMaxWidth().height(100.dp),
                maxLines = 2,
                showNav = false,
            )
        } else {
            Box(Modifier.fillMaxWidth().height(50.dp)) {
                PuzzleBubble(state, Modifier.fillMaxSize())
            }
        }
        if (walk == null) {
            state.result?.let { result ->
                Spacer(Modifier.height(6.dp))
                PuzzleResultCard(result)
            }
        }
        Spacer(Modifier.height(6.dp))
        PuzzleActions(
            status = state.status,
            canHint = state.canHint,
            onHint = onHint,
            onSolution = onSolution,
            onRetry = onRetry,
            onNext = onNext,
            onWhy = onWhy,
            walkIndex = walkIndex,
            walkSize = walk?.steps?.size ?: 0,
            onWalkIndex = onIndex,
            onWalkClose = onWalkClose,
            modifier = Modifier.padding(bottom = 4.dp),
        )
    }
}

@Composable
private fun WidePuzzle(
    state: PuzzleUiState,
    walk: WalkView?,
    page: WalkPage?,
    walkIndex: Int,
    onIndex: (Int) -> Unit,
    onBack: () -> Unit,
    onHint: () -> Unit,
    onSolution: () -> Unit,
    onRetry: () -> Unit,
    onNext: () -> Unit,
    onWhy: () -> Unit,
    onWalkClose: () -> Unit,
    onMove: (String) -> Unit,
    onLift: () -> Unit,
) {
    val p = chessyPalette()
    Row(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("puzzle_screen"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 棋盘在左尽量大：侧栏只放任务、气泡、结果和按钮。
        Box(Modifier.weight(1f).fillMaxHeight()) {
            PuzzleBoard(state, page, Modifier.fillMaxSize(), onMove, onLift)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.width(340.dp).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回练习页", onBack)
                Spacer(Modifier.width(4.dp))
                Text("练习", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                state.progress?.let { progress ->
                    Surface(color = p.accentSoft, shape = RoundedCornerShape(7.dp)) {
                        Text(
                            "${progress.index} / ${progress.total}",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp).testTag("puzzle_progress"),
                            color = p.accent,
                            style = MonoNumberStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                state.prompt.ifBlank { "练习" },
                modifier = Modifier.fillMaxWidth().testTag("puzzle_prompt"),
                color = p.textPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 27.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("题目分", color = p.textTertiary, fontSize = 10.sp, letterSpacing = 0.6.sp)
                Spacer(Modifier.width(7.dp))
                Text(
                    "${state.rating}",
                    modifier = Modifier.testTag("puzzle_rating"),
                    color = p.textSecondary,
                    style = MonoNumberStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                )
            }
            Spacer(Modifier.height(12.dp))
            if (walk != null) {
                WalkCard(
                    walk = walk,
                    index = walkIndex,
                    onIndex = onIndex,
                    onClose = onWalkClose,
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 8,
                    showNav = false,
                )
            } else {
                Box(Modifier.fillMaxWidth().height(58.dp)) {
                    PuzzleBubble(state, Modifier.fillMaxSize())
                }
            }
            if (walk == null) {
                state.result?.let { result ->
                    Spacer(Modifier.height(10.dp))
                    PuzzleResultCard(result)
                }
            }
            Spacer(Modifier.weight(1f))
            PuzzleActions(
                status = state.status,
                canHint = state.canHint,
                onHint = onHint,
                onSolution = onSolution,
                onRetry = onRetry,
                onNext = onNext,
                onWhy = onWhy,
                walkIndex = walkIndex,
                walkSize = walk?.steps?.size ?: 0,
                onWalkIndex = onIndex,
                onWalkClose = onWalkClose,
                vertical = true,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
    }
}

/** 顶部：返回、任务（大字）、进度、题目分。 */
@Composable
private fun PuzzleHeader(state: PuzzleUiState, onBack: () -> Unit) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回练习页", onBack)
        Text(
            state.prompt.ifBlank { "练习" },
            modifier = Modifier.weight(1f).testTag("puzzle_prompt"),
            color = p.textPrimary,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 24.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            state.progress?.let { progress ->
                Surface(color = p.accentSoft, shape = RoundedCornerShape(7.dp)) {
                    Text(
                        "${progress.index} / ${progress.total}",
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp).testTag("puzzle_progress"),
                        color = p.accent,
                        style = MonoNumberStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
            Text(
                "${state.rating}",
                modifier = Modifier.testTag("puzzle_rating"),
                color = p.textSecondary,
                style = MonoNumberStyle.copy(fontSize = 11.sp),
            )
            Text("题目分", color = p.textTertiary, fontSize = 9.sp)
        }
    }
}

/** 棋盘：LOADING 时显示加载；讲解时显示演示页的局面。 */
@Composable
private fun PuzzleBoard(
    state: PuzzleUiState,
    page: WalkPage?,
    modifier: Modifier,
    onMove: (String) -> Unit,
    onLift: () -> Unit,
    verticalBias: Float = 1f,
) {
    val p = chessyPalette()
    if (state.status == PuzzleStatus.LOADING) {
        Box(modifier.testTag("puzzle_loading"), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(26.dp), color = p.accent, strokeWidth = 2.5.dp)
                Spacer(Modifier.height(10.dp))
                Text("正在找题…", color = p.textSecondary, fontSize = 12.sp)
            }
        }
        return
    }
    ChessBoard(
        fen = page?.fen ?: state.fen,
        modifier = modifier.testTag("board"),
        verticalBias = verticalBias,
        skin = LocalBoardSkin.current,
        flipped = state.flipped,
        lastMove = if (page != null) page.lastMove else state.lastMove,
        checkSquare = if (page != null) null else state.checkSquare,
        legalMoves = if (page != null) emptyMap() else state.legalMoves,
        overlay = page?.overlay ?: state.overlay,
        showCoordinates = LocalAppSettings.current.showCoordinates,
        onMove = onMove,
        onPieceLifted = { onLift() },
    )
}

/** 教练气泡：和 CoachBubbleView 同一套样式，只去掉"为什么？"（这里的原因在结果卡里）。 */
@Composable
private fun PuzzleBubble(state: PuzzleUiState, modifier: Modifier) {
    val bubble = state.bubble
    val coach = CoachUiState(
        enabled = false,
        bubble = bubble?.let { CoachBubble(it.text, it.tone, null) },
    )
    CoachBubbleView(
        coach = coach,
        fallbackText = fallbackBubble(state),
        onWhy = {},
        maxLines = 2,
        modifier = modifier,
    )
}

private fun fallbackBubble(state: PuzzleUiState): String = when (state.status) {
    PuzzleStatus.LOADING -> "正在找题…"
    PuzzleStatus.INTRO -> "看对方走第一步"
    PuzzleStatus.YOUR_TURN -> "轮到你了"
    PuzzleStatus.THINKING -> "对方在想…"
    PuzzleStatus.WRONG -> "不对，再想想"
    PuzzleStatus.SOLUTION -> "看好答案"
    PuzzleStatus.FINISHED -> "这道题结束了"
    PuzzleStatus.EMPTY -> ""
}

@Composable
private fun PuzzleResultCard(result: PuzzleResult, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(16.dp)
    val delta = result.ratingAfter - result.ratingBefore
    Surface(
        color = p.raised,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, if (result.solved) p.positive.copy(alpha = 0.5f) else p.hairline, shape)
            .testTag("puzzle_result"),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        !result.solved -> "没做对"
                        result.usedHint -> "做对了（用了提示）"
                        else -> "一次做对"
                    },
                    color = if (result.solved) p.positive else p.danger,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "难度 ${result.puzzleRating}",
                    color = p.textTertiary,
                    style = MonoNumberStyle.copy(fontSize = 11.sp),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            if (result.rated) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${result.ratingBefore} → ${result.ratingAfter}",
                        modifier = Modifier.testTag("puzzle_rating_change"),
                        color = p.textPrimary,
                        style = MonoNumberStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        (if (delta > 0) "+" else "") + "$delta",
                        color = when {
                            delta > 0 -> p.positive
                            delta < 0 -> p.danger
                            else -> p.textSecondary
                        },
                        style = MonoNumberStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    "复习题不计分",
                    modifier = Modifier.testTag("puzzle_unrated"),
                    color = p.textSecondary,
                    fontSize = 12.sp,
                )
            }
            if (result.themes.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    result.themes.joinToString(" · "),
                    color = p.accent,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            result.reviewNote?.let { note ->
                Spacer(Modifier.height(4.dp))
                Text(
                    note,
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 空状态卡：这一组没有题了（每日做完 / 没有到期错题 / 分类做完）。 */
@Composable
private fun PuzzleEmptyCard(mode: PracticeMode, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(22.dp)
    val (title, body) = when (mode) {
        PracticeMode.Daily -> "今天的 10 题做完了" to "明天再来。想继续做题的话，回练习页挑一个分类。"
        PracticeMode.Review -> "现在没有到期的错题" to "做错的题会按 1、3、7、21 天回来；到期了再来复习。"
        is PracticeMode.Category -> "这一类的题都做过了" to "换一个分类，或者回练习页做每日 10 题。"
        is PracticeMode.Opening -> "这一类的题都做过了" to "换一个开局，或者回练习页做每日 10 题。"
    }
    Surface(
        color = p.raised,
        shape = shape,
        shadowElevation = 4.dp,
        modifier = modifier
            .widthIn(max = 380.dp)
            .fillMaxWidth()
            .border(1.dp, p.hairline, shape)
            .testTag("puzzle_empty"),
    ) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                title,
                color = p.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 27.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                color = p.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            PillButton(
                text = "返回练习页",
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().testTag("btn_back_practice"),
                primary = true,
                height = 46.dp,
                fontSize = 14.sp,
            )
        }
    }
}

/**
 * 按钮行随状态变：YOUR_TURN 提示 / 看答案；WRONG 再试一次（主）/ 看答案；
 * FINISHED 下一题（主）/ 为什么；INTRO / THINKING / SOLUTION / LOADING 置灰。
 */
@Composable
private fun PuzzleActions(
    status: PuzzleStatus,
    canHint: Boolean,
    onHint: () -> Unit,
    onSolution: () -> Unit,
    onRetry: () -> Unit,
    onNext: () -> Unit,
    onWhy: () -> Unit,
    modifier: Modifier = Modifier,
    /** 答案讲解打开时（walkSize > 0）按钮换成大号的"上一步 / 下一步"（Jimmy：卡片上的小箭头不好按）。 */
    walkIndex: Int = 0,
    walkSize: Int = 0,
    onWalkIndex: (Int) -> Unit = {},
    onWalkClose: () -> Unit = {},
    vertical: Boolean = false,
) {
    val buttons: @Composable (Modifier) -> Unit = { each ->
        if (walkSize > 0) {
            PillButton(
                text = "上一步",
                onClick = { onWalkIndex(walkIndex - 1) },
                modifier = each.testTag("btn_walk_prev"),
                enabled = walkIndex > 0,
                height = 46.dp,
            )
            val last = walkIndex >= walkSize - 1
            PillButton(
                text = if (last) "看完了" else "下一步",
                onClick = { if (last) onWalkClose() else onWalkIndex(walkIndex + 1) },
                modifier = each.testTag("btn_walk_next"),
                primary = true,
                height = 46.dp,
            )
        } else when (status) {
            PuzzleStatus.FINISHED -> {
                PillButton(
                    text = "下一题",
                    onClick = onNext,
                    modifier = each.testTag("btn_next"),
                    primary = true,
                    height = 46.dp,
                )
                PillButton(
                    text = "为什么",
                    onClick = onWhy,
                    modifier = each.testTag("btn_why"),
                    height = 46.dp,
                )
            }
            PuzzleStatus.WRONG -> {
                // Jimmy：看答案在左、再试一次在右
                PillButton(
                    text = "看答案",
                    onClick = onSolution,
                    modifier = each.testTag("btn_solution"),
                    height = 46.dp,
                )
                PillButton(
                    text = "再试一次",
                    onClick = onRetry,
                    modifier = each.testTag("btn_retry"),
                    primary = true,
                    height = 46.dp,
                )
            }
            else -> {
                val active = status == PuzzleStatus.YOUR_TURN
                PillButton(
                    text = "提示",
                    onClick = onHint,
                    modifier = each.testTag("btn_hint"),
                    enabled = active && canHint,
                    height = 46.dp,
                    leadingIcon = Icons.Filled.Lightbulb,
                )
                PillButton(
                    text = "看答案",
                    onClick = onSolution,
                    modifier = each.testTag("btn_solution"),
                    enabled = active,
                    height = 46.dp,
                )
            }
        }
    }
    if (vertical) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            buttons(Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            buttons(Modifier.weight(1f))
        }
    }
}

private fun moveSound(event: PracticeEvent.Moved): String = when {
    event.promotion -> "promote"
    event.check -> "check"
    event.castle -> "castle"
    event.capture -> "capture"
    else -> "move"
}

private fun modeTitle(mode: PracticeMode): String = when (mode) {
    PracticeMode.Daily -> "每日 10 题"
    PracticeMode.Review -> "错题本"
    is PracticeMode.Category -> "分类练习"
    is PracticeMode.Opening -> "开局练习"
}
