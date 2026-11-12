package app.chessy.ui.board

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 写实棋盘（实现见 BoardContract.kt）。素材是 assets/art/<skin>/ 下 T-6 渲染的图；
 * 组件负责加载 / 预缩放、静态绘制、点选和拖拽、走子动画和教学标记。
 */
@Composable
fun ChessBoard(
    fen: String,
    modifier: Modifier = Modifier,
    skin: BoardSkin = BoardSkin.WOOD,
    flipped: Boolean = false,
    lastMove: String? = null,
    checkSquare: String? = null,
    legalMoves: Map<String, List<String>> = emptyMap(),
    overlay: BoardOverlay = BoardOverlay.NONE,
    showCoordinates: Boolean = true,
    /** 组件比棋盘高时棋盘放哪：1 = 贴底（默认，头顶朝上方留空），0.5 = 居中。 */
    verticalBias: Float = 1f,
    onMove: (uci: String) -> Unit = {},
    onIllegalDrop: () -> Unit = {},
    onPieceLifted: (square: String) -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val position = remember(fen) { BoardPosition.parse(fen) }

    val latestPosition = rememberUpdatedState(position)
    val latestLegal = rememberUpdatedState(legalMoves)
    val latestOnMove = rememberUpdatedState(onMove)
    val latestOnIllegal = rememberUpdatedState(onIllegalDrop)
    val latestOnLifted = rememberUpdatedState(onPieceLifted)

    val selectedState = remember { mutableStateOf<String?>(null) }
    val dragState = remember { mutableStateOf<DragState?>(null) }
    val promotionState = remember { mutableStateOf<PromotionState?>(null) }
    val pendingState = remember { mutableStateOf<PendingMove?>(null) }
    val dragReturn = remember { Animatable(0f) }

    // fen 变了：清掉所有还在进行的选中 / 拖拽 / 升变选择；乐观着法如果已被接受，等动画放完再收起。
    LaunchedEffect(fen) {
        selectedState.value = null
        dragState.value = null
        promotionState.value = null
        val pending = pendingState.value ?: return@LaunchedEffect
        val newPosition = BoardPosition.parse(fen)
        if (newPosition == pending.predicted) {
            delay(420)
            if (pendingState.value === pending) pendingState.value = null
        } else {
            pendingState.value = null
        }
    }
    // 乐观着法自己的滑行 + 落下动画（不等 fen 回来）。
    LaunchedEffect(pendingState.value) {
        pendingState.value?.anim?.animate()
    }
    // 控制器拒绝（fen 一直不变）时把乐观着法收回原位。
    LaunchedEffect(pendingState.value) {
        val pending = pendingState.value ?: return@LaunchedEffect
        delay(2200)
        if (pendingState.value === pending) pendingState.value = null
    }
    // 不允许走子（对手思考、对局结束）时收起所有进行中的交互。
    LaunchedEffect(legalMoves.isEmpty()) {
        if (legalMoves.isEmpty()) {
            dragState.value = null
            promotionState.value = null
        }
    }
    // 拖到非法格松手：棋子弹回原格（≤200ms）。
    LaunchedEffect(dragState.value?.returningFrom) {
        val from = dragState.value?.returningFrom ?: return@LaunchedEffect
        dragReturn.snapTo(0f)
        dragReturn.animateTo(1f, tween(180, easing = LinearOutSlowInEasing))
        if (dragState.value?.returningFrom == from) dragState.value = null
    }

    fun play(uci: String, fromDrag: Boolean) {
        val outcome = applyUci(latestPosition.value, uci) ?: run {
            latestOnMove.value(uci)
            return
        }
        pendingState.value = PendingMove(
            predicted = outcome.position,
            anim = ActiveMove(outcome, skipSlide = fromDrag),
        )
        selectedState.value = null
        dragState.value = null
        promotionState.value = null
        latestOnMove.value(uci)
    }

    fun commit(from: String, to: String, fromDrag: Boolean) {
        val moves = latestLegal.value[from] ?: return
        val candidates = moves.filter { it.length >= 4 && it.substring(2, 4) == to }
        if (candidates.isEmpty()) return
        val promotions = candidates.filter { it.length == 5 }.map { it[4] }.distinct()
            .sortedBy { "qrbn".indexOf(it) }
        if (promotions.isNotEmpty()) {
            val pawn = latestPosition.value.pieceAt(from)
            promotionState.value = PromotionState(from, to, pawn, promotions)
            dragState.value = null
            return
        }
        play(candidates.first(), fromDrag)
    }

    BoxWithConstraints(modifier) {
        // 45° 棋盘是横长的：宽度优先占满，高度用给的（不限高时按内容高）。
        val widthDp = when {
            maxWidth.value.isFinite() -> maxWidth
            maxHeight.value.isFinite() -> maxHeight * 1.25f
            else -> 320.dp
        }
        val widthPx = with(density) { widthDp.toPx() }.roundToInt().coerceAtLeast(8)
        val boundedHeightPx = if (maxHeight.value.isFinite()) {
            with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(8)
        } else {
            null
        }

        // 先量 skin.json 里棋子可见头顶的高度；素材图再按算出来的格子像素后台解码。
        // 换 35° 原型素材（widthSquares / anchorYInSquare 变了）时几何自动跟着变。
        val metricsState = produceState<SkinMetrics?>(
            initialValue = SkinMetricsCache.peek(skin),
            skin,
        ) {
            value = SkinMetricsCache.peek(skin) ?: loadSkinMetrics(context, skin)
        }
        val headroom = metricsState.value?.visibleHeadroomSquares
            ?: BoardGeometry.DEFAULT_HEADROOM_SQUARES
        val frameSide = if (showCoordinates) {
            BoardGeometry.FRAME_LEFT
        } else {
            BoardGeometry.FRAME_NO_COORDS
        }
        val elevation = metricsState.value?.elevationDeg ?: BoardGeometry.DEFAULT_ELEVATION_DEG
        val distance = metricsState.value?.distanceSquares ?: BoardGeometry.DEFAULT_DISTANCE_SQUARES
        val frameBottom = if (showCoordinates) BoardGeometry.FRAME_BOTTOM else BoardGeometry.FRAME_NO_COORDS
        val geometry = remember(widthPx, boundedHeightPx, flipped, headroom, frameSide, elevation, distance, verticalBias) {
            fun build(heightPx: Int) = BoardGeometry(
                componentPx = widthPx,
                flipped = flipped,
                headroomSquares = headroom,
                frameLeftSquares = frameSide,
                frameBottomSquares = frameBottom,
                frameTopSquares = BoardGeometry.FRAME_TOP,
                frameRightSquares = BoardGeometry.FRAME_RIGHT,
                elevationDeg = elevation,
                distanceSquares = distance,
                maxHeightPx = heightPx,
                verticalBias = verticalBias,
            )
            if (boundedHeightPx != null) {
                build(boundedHeightPx)
            } else {
                build(ceil(build(widthPx * 2).contentHeightPx).toInt().coerceAtLeast(8))
            }
        }
        val cellPx = geometry.cellPx
        val heightDp = with(density) { geometry.maxHeightPx.toDp() }

        val artState = produceState<BoardArt?>(
            initialValue = BoardArtCache.peek(skin, cellPx),
            skin,
            cellPx,
        ) {
            value = BoardArtCache.peek(skin, cellPx) ?: loadBoardArt(context, skin, cellPx)
        }
        val art = artState.value
        val colors = art?.colors ?: BoardColors.fallback(skin)

        // fen / lastMove / 乐观着法的变化推导入场动画。旧局面和当前局面必须能对上 lastMove，
        // 对不上（悔棋、新局、恢复存档）就整体淡入。
        val tracker = remember { FenTracker(fen) }
        val pending = pendingState.value
        val derived = remember(fen, lastMove, pending) {
            val oldFen = tracker.fen
            val result = when {
                oldFen == fen -> DerivedState.None
                pending != null -> DerivedState.None
                else -> {
                    val move = inferMove(oldFen, fen, lastMove)
                    if (move != null) {
                        DerivedState.Move(ActiveMove(move))
                    } else {
                        DerivedState.Fade(FadeState(BoardPosition.parse(oldFen)))
                    }
                }
            }
            tracker.fen = fen
            result
        }
        LaunchedEffect(derived) {
            when (val state = derived) {
                is DerivedState.Move -> state.anim.animate()
                is DerivedState.Fade -> state.fade.alpha.animateTo(
                    1f,
                    tween(150, easing = LinearOutSlowInEasing),
                )
                DerivedState.None -> Unit
            }
        }

        val moveAnim = pending?.anim ?: (derived as? DerivedState.Move)?.anim
        val fade = (derived as? DerivedState.Fade)?.fade
        val basePosition = pending?.predicted ?: position

        val style = remember(cellPx, widthPx, geometry.maxHeightPx) {
            BoardRenderStyle(cellPx, widthPx, geometry.maxHeightPx)
        }
        val measurer = rememberTextMeasurer()
        val coords = remember(cellPx, showCoordinates) {
            if (showCoordinates) buildCoordLayouts(measurer, cellPx, density) else null
        }
        val labels = remember(cellPx) { buildSquareLabels(measurer, cellPx, density) }
        val arrows = remember(overlay.arrows, geometry, colors) {
            buildArrowVisuals(overlay.arrows, geometry, colors)
        }
        val checkBrush = remember(checkSquare, geometry, colors) {
            checkSquare?.takeIf { squareIndex(it) >= 0 }?.let { square ->
                val center = geometry.planeCenter(square)
                Brush.radialGradient(
                    0f to colors.check,
                    0.55f to colors.check.copy(alpha = colors.check.alpha * 0.55f),
                    1f to colors.check.copy(alpha = 0f),
                    center = center,
                    radius = geometry.cellPx * 0.80f,
                )
            }
        }
        // 只有存在脉动标记时才启动循环动画；其它时候一个帧回调都没有。
        val pulse: State<Float>? = if (overlay.marks.any { it.pulse }) {
            val transition = rememberInfiniteTransition(label = "boardPulse")
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(600, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "boardPulseAlpha",
            )
        } else {
            null
        }

        val latestArt = rememberUpdatedState(art)

        /**
         * 点在哪一格：已选中棋子时先认平面上的合法目标格；否则立体棋子盖住后一格的部分
         * 按"点中这个子"算（能走的子、或已选子能吃的子）；都不是才按平面格子。
         */
        fun pick(position: Offset): String? {
            val flat = geometry.squareAt(position)
            val moves = latestLegal.value
            val selected = selectedState.value
            val targets = selected?.let { from ->
                moves[from].orEmpty().filter { it.length >= 4 }.map { it.substring(2, 4) }.toSet()
            }.orEmpty()
            if (flat != null && flat in targets) return flat
            val board = latestPosition.value
            val sprites = latestArt.value
            val hit = geometry.pieceAt(position) { square ->
                val piece = board.pieceAt(square)
                if (piece == '.' || (square !in moves && square !in targets)) {
                    null
                } else {
                    sprites?.sprite(piece)?.heightSquares?.takeIf { it > 0f } ?: 1f
                }
            }
            return hit ?: flat
        }

        Box(Modifier.size(widthDp, heightDp)) {
        Canvas(
            Modifier
                .matchParentSize()
                .pointerInput(geometry) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startSquare = pick(down.position)
                        var tapFrom: String? = null
                        var tapTo: String? = null
                        var dragging = false
                        var moved = false
                        var upPosition = down.position
                        var finished = false

                        val currentSelected = selectedState.value
                        val moves = latestLegal.value
                        if (startSquare != null) {
                            if (currentSelected != null &&
                                moves[currentSelected]?.any {
                                    it.length >= 4 && it.substring(2, 4) == startSquare
                                } == true
                            ) {
                                tapFrom = currentSelected
                                tapTo = startSquare
                            } else if (moves.containsKey(startSquare) && promotionState.value == null) {
                                selectedState.value = startSquare
                                dragState.value = DragState(startSquare, down.position, moved = false)
                                latestOnLifted.value(startSquare)
                                dragging = true
                            } else {
                                selectedState.value = null
                            }
                        } else {
                            selectedState.value = null
                        }
                        down.consume()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) {
                                upPosition = change.position
                                change.consume()
                                finished = true
                                break
                            }
                            if (dragging && change.positionChanged()) {
                                val distance = (change.position - down.position).getDistance()
                                if (distance > viewConfiguration.touchSlop) moved = true
                                dragState.value = DragState(startSquare!!, change.position, moved)
                                change.consume()
                            }
                            if (event.changes.all { it.changedToUpIgnoreConsumed() }) {
                                upPosition = change.position
                                finished = true
                                break
                            }
                        }

                        if (!finished) {
                            // 手势被取消：不要留下悬空的拖拽状态。
                            dragState.value = null
                        } else if (tapFrom != null && tapTo != null && !moved) {
                            commit(tapFrom, tapTo, fromDrag = false)
                        } else if (dragging && startSquare != null) {
                            if (!moved) {
                                dragState.value = null
                            } else {
                                val target = geometry.squareAt(upPosition)
                                val legal = target != null && latestLegal.value[startSquare]?.any {
                                    it.length >= 4 && it.substring(2, 4) == target
                                } == true
                                when {
                                    target != null && target == startSquare -> dragState.value = null
                                    legal -> commit(startSquare, target, fromDrag = true)
                                    else -> {
                                        dragState.value = DragState(
                                            from = startSquare,
                                            pointer = upPosition,
                                            moved = true,
                                            returningFrom = upPosition,
                                        )
                                        latestOnIllegal.value()
                                    }
                                }
                            }
                        }
                    }
                },
        ) {
            drawBoardScene(
                art = art,
                colors = colors,
                geometry = geometry,
                basePosition = basePosition,
                selected = selectedState.value,
                lastMove = lastMove,
                checkSquare = checkSquare,
                legalMoves = legalMoves,
                overlay = overlay,
                showCoordinates = showCoordinates,
                moveAnim = moveAnim,
                drag = dragState.value,
                dragReturn = dragReturn,
                pulse = pulse,
                fade = fade,
                style = style,
                coords = coords,
                arrows = arrows,
                checkBrush = checkBrush,
                labels = labels,
            )
        }

        promotionState.value?.let { promo ->
            PromotionOverlay(
                state = promo,
                geometry = geometry,
                skin = skin,
                colors = colors,
                onPick = { letter -> play(promo.from + promo.to + letter, fromDrag = false) },
                onCancel = {
                    promotionState.value = null
                    selectedState.value = null
                },
            )
        }
        }
    }
}

private class FenTracker(var fen: String)

private data class PendingMove(
    val predicted: BoardPosition,
    val anim: ActiveMove,
)

private sealed interface DerivedState {
    data object None : DerivedState
    class Move(val anim: ActiveMove) : DerivedState
    class Fade(val fade: FadeState) : DerivedState
}

/** 升变选择器：目标列上竖着四个棋子，点哪个回调哪个升变字母。 */
@Composable
private fun PromotionOverlay(
    state: PromotionState,
    geometry: BoardGeometry,
    skin: BoardSkin,
    colors: BoardColors,
    onPick: (Char) -> Unit,
    onCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val cell = geometry.cellPx
    val column = geometry.screenColumn(state.to)
    val row = geometry.screenRow(state.to)
    val x = geometry.project(column.toFloat(), row + 0.5f).x
    // 选择器每项一格宽一格高（不压扁）；在上半盘从目标格往下排，下半盘从目标格底往上排。
    val y = if (row <= 3) {
        geometry.project(column.toFloat(), row.toFloat()).y
    } else {
        geometry.project(column.toFloat(), row + 1f).y - 4 * cell
    }
    val cellDp = with(density) { cell.toDp() }
    val shape = RoundedCornerShape(6.dp)
    // 裁切后的棋子占每格约 80% 高（上下各留 10%），横向留 6% 余量。
    val iconPadH = cellDp * 0.06f
    val iconPadV = cellDp * 0.10f

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .matchParentSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onCancel() },
        )
        Column(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .size(cellDp, cellDp * 4)
                .background(colors.frame.copy(alpha = 0.96f), shape)
                .border(1.dp, colors.frameEdge, shape)
                .padding(2.dp),
        ) {
            for (letter in state.options) {
                val piece = if (state.piece.isUpperCase()) letter.uppercaseChar() else letter
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("promo-$letter")
                        .clickable { onPick(letter) },
                    contentAlignment = Alignment.Center,
                ) {
                    PieceIcon(
                        piece,
                        skin,
                        Modifier.fillMaxSize().padding(horizontal = iconPadH, vertical = iconPadV),
                    )
                }
            }
        }
    }
}
