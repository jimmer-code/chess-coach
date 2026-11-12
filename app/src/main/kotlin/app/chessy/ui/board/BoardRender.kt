package app.chessy.ui.board

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * 棋盘的绘制层。所有会变的东西（动画进度、pulse）都在 draw 里读，
 * 静态重组不会因为动画每帧重跑 composition；没有动画时没有 snapshot 读变化，Canvas 不重绘。
 *
 * 绘制顺序：边框 + 正面厚度 → 棋盘图 → **棋盘面图层**（格子染色 / 选中 / 将军光晕 /
 * 合法落点 / 拖拽落点 / 箭头，平面坐标画、整体竖向压扁）→ 幽灵子 → 棋子（先所有阴影，
 * 再按屏幕行从远到近）→ 吃子淡出 / 走子动画 / 拖拽 → 坐标 → 格子名标签。
 * 箭头像真的画在棋盘上一样从棋子下面过（chess.com 3D 棋盘也是这样），不会穿过棋子。
 */

/** 仅性能自测用：打开后统计 Canvas 的 draw 次数（默认关闭）。 */
object BoardRenderStats {
    @Volatile
    var enabled: Boolean = false

    @Volatile
    var draws: Int = 0
}

/** 走子动画：slide 是滑行进度（已带 easing），settle 是落下回弹进度。 */
class ActiveMove(val move: MoveOutcome, skipSlide: Boolean = false) {
    val slide = Animatable(if (skipSlide) 1f else 0f)
    val settle = Animatable(0f)

    suspend fun animate() {
        if (slide.value < 1f) {
            slide.animateTo(1f, tween(220, easing = CubicBezierEasing(0.16f, 1f, 0.30f, 1f)))
        }
        settle.animateTo(1f, tween(120, easing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)))
    }
}

/** 对不上 lastMove 时（悔棋 / 新局 / 恢复）用：旧局面淡出、新局面淡入，150ms。 */
class FadeState(val from: BoardPosition) {
    val alpha = Animatable(0f)
}

/** 拖拽状态。returningFrom 非 null 表示松手在非法格、正在弹回。 */
data class DragState(
    val from: String,
    val pointer: Offset,
    val moved: Boolean,
    val returningFrom: Offset? = null,
)

data class PromotionState(
    val from: String,
    val to: String,
    /** 本方兵（白大写 / 黑小写）。 */
    val piece: Char,
    /** 小写升变字母，已按 q r b n 排好。 */
    val options: List<Char>,
)

/** 预计算好的箭头路径（每次 overlay 变化才重建，draw 里不建 Path）。 */
class ArrowVisual(val line: Path, val head: Path, val color: Color)

/** 箭头的线宽、圆点半径等等，按格子像素算一次。 */
class BoardRenderStyle(cellPx: Int, widthPx: Int, heightPx: Int) {
    val cell = cellPx.toFloat()
    val arrowStroke = Stroke(width = cell * 0.20f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val ringStroke = Stroke(width = cell * 0.055f)
    val targetStroke = Stroke(width = cell * 0.035f)
    val targetCorner = CornerRadius(cell * 0.10f)
    val dotRadius = cell * 0.11f
    val ringRadius = cell * 0.43f
    val checkRadius = cell * 0.78f
    // 箭头图层在平面坐标里（竖向没压扁），高度按压扁前放大，留足余量。
    val layerBounds = Rect(0f, -heightPx.toFloat(), widthPx.toFloat(), heightPx * 2f)
    val arrowPaint = Paint()
    val planeMatrix = android.graphics.Matrix()
}

/** 外框上的坐标文字：按格子大小测量一次，draw 里只 drawText（不再 measure）。 */
class CoordLayouts(
    val letters: List<TextLayoutResult>,
    val numbers: List<TextLayoutResult>,
)

fun buildCoordLayouts(measurer: TextMeasurer, cellPx: Int, density: Density): CoordLayouts {
    val fontSize = with(density) { (cellPx * 0.22f).toSp() }
    val style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Bold)
    return CoordLayouts(
        letters = (0..7).map { measurer.measure(('a' + it).toString(), style) },
        numbers = (1..8).map { measurer.measure(it.toString(), style) },
    )
}

/** 拖动 / 选中时显示的格子名标签；64 个名字先量好，draw 里不测文本。 */
class SquareLabels(val layouts: List<TextLayoutResult>)

fun buildSquareLabels(measurer: TextMeasurer, cellPx: Int, density: Density): SquareLabels {
    val fontSize = with(density) { (cellPx * 0.17f).toSp() }
    val style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Bold)
    return SquareLabels((0..63).map { measurer.measure(squareName(it % 8, it / 8), style) })
}

/** 建箭头（平面坐标）：普通着法直线；马走 L 形折线，拐角用二次贝塞尔圆滑。 */
fun buildArrowVisuals(
    arrows: List<BoardArrow>,
    geometry: BoardGeometry,
    colors: BoardColors,
): List<ArrowVisual> {
    if (arrows.isEmpty()) return emptyList()
    val cell = geometry.cellPx.toFloat()
    val out = ArrayList<ArrowVisual>(arrows.size)
    for (arrow in arrows) {
        if (squareIndex(arrow.from) < 0 || squareIndex(arrow.to) < 0 || arrow.from == arrow.to) continue
        val points = if (isKnightMove(arrow.from, arrow.to)) {
            knightPathSquares(arrow.from, arrow.to).map { geometry.planeCenter(it) }
        } else {
            listOf(geometry.planeCenter(arrow.from), geometry.planeCenter(arrow.to))
        }
        if (points.size < 2) continue
        val firstDir = normalize(points[1] - points[0])
        val lastDir = normalize(points.last() - points[points.size - 2])
        val start = points[0] + firstDir * (cell * 0.12f)
        val tip = points.last() - lastDir * (cell * 0.20f)
        val headLength = cell * 0.30f
        val headHalf = cell * 0.185f
        val base = tip - lastDir * headLength
        if ((base - start).getDistance() < cell * 0.15f) continue

        val line = Path()
        if (points.size == 2) {
            line.moveTo(start.x, start.y)
            line.lineTo(base.x, base.y)
        } else {
            val corner = points[1]
            val u = firstDir
            val v = lastDir
            val radius = min(cell * 0.30f, min((corner - start).getDistance(), (tip - corner).getDistance()) / 2f)
            val pIn = corner - u * radius
            val pOut = corner + v * radius
            line.moveTo(start.x, start.y)
            line.lineTo(pIn.x, pIn.y)
            line.quadraticTo(corner.x, corner.y, pOut.x, pOut.y)
            line.lineTo(base.x, base.y)
        }

        val side = Offset(-lastDir.y, lastDir.x)
        val head = Path().apply {
            moveTo(tip.x, tip.y)
            lineTo((base + side * headHalf).x, (base + side * headHalf).y)
            lineTo((base - side * headHalf).x, (base - side * headHalf).y)
            close()
        }
        out += ArrowVisual(line, head, colors.markColor(arrow.kind))
    }
    return out
}

private fun normalize(v: Offset): Offset {
    val d = v.getDistance()
    return if (d <= 0.0001f) Offset(0f, 0f) else Offset(v.x / d, v.y / d)
}

/**
 * 画一整帧棋盘。动画进度 / pulse 都在这里读，保证 composition 不会每帧重跑。
 */
fun DrawScope.drawBoardScene(
    art: BoardArt?,
    colors: BoardColors,
    geometry: BoardGeometry,
    basePosition: BoardPosition,
    selected: String?,
    lastMove: String?,
    checkSquare: String?,
    legalMoves: Map<String, List<String>>,
    overlay: BoardOverlay,
    showCoordinates: Boolean,
    moveAnim: ActiveMove?,
    drag: DragState?,
    dragReturn: Animatable<Float, *>?,
    pulse: State<Float>?,
    fade: FadeState?,
    style: BoardRenderStyle,
    coords: CoordLayouts?,
    arrows: List<ArrowVisual>,
    checkBrush: Brush?,
    labels: SquareLabels?,
) {
    if (BoardRenderStats.enabled) BoardRenderStats.draws++

    // 外框之外保持透明：页面底色透出来。先画木板正面厚度（屏幕坐标），再进棋盘面图层。
    drawBoardEdge(geometry, colors)

    // 棋盘面图层：外框、棋盘图、染色、落点、箭头都按平面坐标画，整体投影到屏幕
    // （正交 = 竖向压扁，透视 = 梯形）。
    inPlane(geometry, style) {
        drawBoardFrame(geometry, colors)
        if (art != null) {
            drawBoardImage(art, geometry)
        } else {
            drawPlaceholderBoard(geometry, colors)
        }
        // 外框带和棋盘之间的收边，画在棋盘图上面才看得见。
        drawRect(
            color = colors.frameEdge.copy(alpha = 0.55f),
            topLeft = Offset.Zero,
            size = Size(geometry.cell * 8f, geometry.cell * 8f),
            style = Stroke(width = 1f),
        )
        drawSquareTints(geometry, colors, selected, lastMove, overlay.marks, overlay.arrows, pulse)
        if (checkSquare != null && checkBrush != null) {
            val cell = geometry.cellPx.toFloat()
            val topLeft = geometry.planeTopLeft(checkSquare)
            clipRect(topLeft.x, topLeft.y, topLeft.x + cell, topLeft.y + cell) {
                drawCircle(
                    brush = checkBrush,
                    radius = style.checkRadius,
                    center = geometry.planeCenter(checkSquare),
                )
            }
        }
        if (selected != null) {
            drawLegalHints(geometry, colors, basePosition, selected, legalMoves, style)
        }
        if (drag != null && drag.moved) {
            drawDragTarget(geometry, colors, drag, legalMoves, style)
        }
        // 立体：箭头画在棋盘面上、从棋子下面过；平面（俯视 2D 棋子）和 chess.com 一样画在棋子上面。
        if (!geometry.flat) drawArrows(arrows, style)
    }

    drawGhosts(art, geometry, overlay.ghosts)

    val fadeAmount = fade?.alpha?.value ?: 1f
    if (fade != null) {
        drawAllPieces(art, geometry, fade.from, null, null, null, null, alpha = 1f - fadeAmount)
        drawAllPieces(art, geometry, basePosition, null, null, null, null, alpha = fadeAmount)
    } else {
        val hideFrom = moveAnim?.move?.from
        val hideTo = moveAnim?.move?.to
        val hideRook = moveAnim?.move?.rookTo
        drawAllPieces(art, geometry, basePosition, hideFrom, hideTo, hideRook, drag?.from, alpha = 1f)
    }

    if (moveAnim != null) {
        drawMoveAnimation(art, geometry, moveAnim)
    } else if (drag != null) {
        drawDragPiece(art, geometry, drag, basePosition.pieceAt(drag.from), dragReturn)
    }
    if (geometry.flat && arrows.isNotEmpty()) {
        inPlane(geometry, style) { drawArrows(arrows, style) }
    }

    if (showCoordinates && coords != null) {
        drawCoordinates(geometry, colors, coords)
    }
    if (labels != null) {
        drawSquareLabels(geometry, colors, selected, drag, labels)
    }
}

/** 在平面坐标里画：套上 [BoardGeometry.planeMatrix]。 */
private inline fun DrawScope.inPlane(geometry: BoardGeometry, style: BoardRenderStyle, block: DrawScope.() -> Unit) {
    drawIntoCanvas { canvas ->
        canvas.save()
        style.planeMatrix.setValues(geometry.planeMatrix)
        canvas.nativeCanvas.concat(style.planeMatrix)
        block()
        canvas.restore()
    }
}

/** 木板正面厚度：外框前沿往下的一条，上亮下暗（屏幕坐标，透视时也是梯形）。 */
private fun DrawScope.drawBoardEdge(geometry: BoardGeometry, colors: BoardColors) {
    val v = 8f + geometry.frameBottomSquares
    val u0 = -geometry.frameLeftSquares
    val u1 = 8f + geometry.frameRightSquares
    val h = -BoardGeometry.EDGE_SQUARES
    if (geometry.rowScale > 0.999f) return
    val a = geometry.project(u0, v)
    val b = geometry.project(u1, v)
    val c = geometry.project(u1, v, h)
    val d = geometry.project(u0, v, h)
    val path = Path().apply {
        moveTo(a.x, a.y - 2f); lineTo(b.x, b.y - 2f); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
    }
    drawPath(
        path,
        Brush.verticalGradient(
            0f to lerpColor(colors.frameBand, colors.frameEdge, 0.45f),
            1f to colors.frameEdge,
            startY = min(a.y, b.y),
            endY = max(c.y, d.y),
        ),
    )
}

private fun DrawScope.drawBoardFrame(geometry: BoardGeometry, colors: BoardColors) {
    // 不对称外框：左/下是放坐标的宽带，上/右是细边；只填这一圈，外面不画任何底色。
    val cell = geometry.cell
    val left = -geometry.frameLeftSquares * cell
    val top = -geometry.frameTopSquares * cell
    val right = (8f + geometry.frameRightSquares) * cell
    val bottom = (8f + geometry.frameBottomSquares) * cell
    val corner = CornerRadius((geometry.frameTopSquares * cell * 0.7f).coerceAtLeast(1f))
    drawRoundRect(
        color = colors.frameBand,
        topLeft = Offset(left, top),
        size = Size(right - left, bottom - top),
        cornerRadius = corner,
    )
    drawRoundRect(
        color = colors.frameEdge,
        topLeft = Offset(left, top),
        size = Size(right - left, bottom - top),
        cornerRadius = corner,
        style = Stroke(width = 1.5f),
    )
}

private fun DrawScope.drawBoardImage(art: BoardArt, geometry: BoardGeometry) {
    val dst = IntOffset.Zero
    val side = (geometry.cell * 8f).roundToInt()
    val dstSize = IntSize(side, side)
    if (geometry.flipped) {
        rotate(180f, pivot = Offset(side / 2f, side / 2f)) {
            drawImage(art.board, dstOffset = dst, dstSize = dstSize, filterQuality = FilterQuality.Medium)
        }
    } else {
        drawImage(art.board, dstOffset = dst, dstSize = dstSize, filterQuality = FilterQuality.Medium)
    }
}

/** 素材没加载完时的占位：用皮肤的背景 / 边框色画深浅格，不画棋子。 */
private fun DrawScope.drawPlaceholderBoard(geometry: BoardGeometry, colors: BoardColors) {
    val light = colors.background
    val dark = lerpColor(colors.background, colors.frame, 0.72f)
    val cell = geometry.cellPx.toFloat()
    for (row in 0..7) {
        for (col in 0..7) {
            val file = if (geometry.flipped) 7 - col else col
            val rank = if (geometry.flipped) row else 7 - row
            val squareDark = (file + rank) % 2 == 0
            drawRect(
                color = if (squareDark) dark else light,
                topLeft = Offset(col * cell, row * cell),
                size = Size(cell, cell),
            )
        }
    }
}

private fun DrawScope.drawSquareTints(
    geometry: BoardGeometry,
    colors: BoardColors,
    selected: String?,
    lastMove: String?,
    marks: List<SquareMark>,
    arrows: List<BoardArrow>,
    pulse: State<Float>?,
) {
    val cell = geometry.cellPx.toFloat()
    val size = Size(cell, cell)
    if (lastMove != null && lastMove.length >= 4) {
        val from = lastMove.substring(0, 2)
        val to = lastMove.substring(2, 4)
        if (squareIndex(from) >= 0) drawRect(colors.lastMove, geometry.planeTopLeft(from), size)
        if (squareIndex(to) >= 0) drawRect(colors.lastMove, geometry.planeTopLeft(to), size)
    }
    // 箭头两端的格子淡淡染一下：目标格上站着高子、箭头尖被挡住时也看得出落点。
    for (arrow in arrows) {
        val color = colors.markColor(arrow.kind)
        if (squareIndex(arrow.from) >= 0) {
            drawRect(color.copy(alpha = color.alpha * 0.45f), geometry.planeTopLeft(arrow.from), size)
        }
        if (squareIndex(arrow.to) >= 0) {
            drawRect(color.copy(alpha = color.alpha * 0.85f), geometry.planeTopLeft(arrow.to), size)
        }
    }
    for (mark in marks) {
        if (squareIndex(mark.square) < 0) continue
        val color = colors.markColor(mark.kind)
        val alpha = if (mark.pulse && pulse != null) color.alpha * (0.55f + 0.45f * pulse.value) else color.alpha
        drawRect(color.copy(alpha = alpha), geometry.planeTopLeft(mark.square), size)
    }
    if (selected != null && squareIndex(selected) >= 0) {
        drawRect(colors.selected, geometry.planeTopLeft(selected), size)
    }
}

/**
 * 静态棋子：两遍。第一遍所有阴影，第二遍按屏幕行从上到下画棋子。
 * hiddenX 的格子跳过（正在被动画 / 拖拽单独画）。
 */
private fun DrawScope.drawAllPieces(
    art: BoardArt?,
    geometry: BoardGeometry,
    position: BoardPosition,
    hideFrom: String?,
    hideTo: String?,
    hideRook: String?,
    hideDrag: String?,
    alpha: Float,
) {
    if (art == null) return
    val cell = geometry.cellPx.toFloat()
    val hideFromIdx = hideFrom?.let(::squareIndex) ?: -1
    val hideToIdx = hideTo?.let(::squareIndex) ?: -1
    val hideRookIdx = hideRook?.let(::squareIndex) ?: -1
    val hideDragIdx = hideDrag?.let(::squareIndex) ?: -1
    // 第一遍：所有阴影。
    for (row in 0..7) {
        for (col in 0..7) {
            val file = if (geometry.flipped) 7 - col else col
            val rank = if (geometry.flipped) row else 7 - row
            val index = rank * 8 + file
            if (index == hideFromIdx || index == hideToIdx || index == hideRookIdx || index == hideDragIdx) continue
            val piece = position.squares[index]
            if (piece == '.') continue
            val sprite = art.sprite(piece) ?: continue
            drawSpriteShadowOnly(
                art = art,
                sprite = sprite,
                anchorX = geometry.project(col + 0.5f, row + 0.5f).x,
                anchorY = geometry.project(col + 0.5f, row + 0.5f).y,
                scale = geometry.scaleAt(row + 0.5f),
                alpha = alpha,
            )
        }
    }
    // 第二遍：从远到近（屏幕上方先画），让后排高子压住前排。
    for (row in 0..7) {
        for (col in 0..7) {
            val file = if (geometry.flipped) 7 - col else col
            val rank = if (geometry.flipped) row else 7 - row
            val index = rank * 8 + file
            if (index == hideFromIdx || index == hideToIdx || index == hideRookIdx || index == hideDragIdx) continue
            val piece = position.squares[index]
            if (piece == '.') continue
            val sprite = art.sprite(piece) ?: continue
            drawSpritePiece(
                sprite = sprite,
                anchorX = geometry.project(col + 0.5f, row + 0.5f).x,
                anchorY = geometry.project(col + 0.5f, row + 0.5f).y,
                scale = geometry.scaleAt(row + 0.5f),
                alpha = alpha,
            )
        }
    }
}

private fun DrawScope.drawSpriteShadowOnly(
    art: BoardArt,
    sprite: PieceSprite,
    anchorX: Float,
    anchorY: Float,
    scale: Float,
    alpha: Float,
) {
    val shadow = sprite.shadow ?: return
    if (alpha <= 0.001f) return
    val width = art.spriteWidthPx * scale
    val height = art.spriteHeightPx * scale
    drawImage(
        shadow,
        dstOffset = IntOffset(
            (anchorX - sprite.anchorX * scale).roundToInt(),
            (anchorY - sprite.anchorY * scale).roundToInt(),
        ),
        dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
    )
}

private fun DrawScope.drawSpriteImage(
    art: BoardArt,
    sprite: PieceSprite,
    anchorX: Float,
    anchorY: Float,
    scale: Float,
    alpha: Float,
    shadowAlpha: Float,
) {
    val width = art.spriteWidthPx * scale
    val height = art.spriteHeightPx * scale
    val left = anchorX - sprite.anchorX * scale
    val top = anchorY - sprite.anchorY * scale
    val shadow = sprite.shadow
    if (shadow != null && shadowAlpha > 0.001f) {
        drawImage(
            shadow,
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
            alpha = shadowAlpha,
            filterQuality = FilterQuality.Low,
        )
    }
    drawSpritePiece(sprite, anchorX, anchorY, scale, alpha)
}

private fun DrawScope.drawSpritePiece(
    sprite: PieceSprite,
    anchorX: Float,
    anchorY: Float,
    scale: Float,
    alpha: Float,
) {
    if (alpha <= 0.001f) return
    val width = sprite.image.width * scale
    val height = sprite.image.height * scale
    drawImage(
        sprite.image,
        dstOffset = IntOffset(
            (anchorX - sprite.anchorX * scale).roundToInt(),
            (anchorY - sprite.anchorY * scale).roundToInt(),
        ),
        dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
    )
}

/** 动画 / 拖拽时按“底座锚点”画一子，不依赖格子。 */
private fun DrawScope.drawPieceAtAnchor(
    art: BoardArt,
    piece: Char,
    anchorX: Float,
    anchorY: Float,
    scale: Float,
    alpha: Float,
    shadowAlpha: Float,
) {
    val sprite = art.sprite(piece) ?: return
    drawSpriteImage(art, sprite, anchorX, anchorY, scale, alpha, shadowAlpha)
}

private fun DrawScope.drawGhosts(art: BoardArt?, geometry: BoardGeometry, ghosts: List<GhostPiece>) {
    if (art == null || ghosts.isEmpty()) return
    val cell = geometry.cellPx.toFloat()
    for (ghost in ghosts) {
        if (squareIndex(ghost.square) < 0) continue
        if (ghost.piece !in "pnbrqkPNBRQK") continue
        val topLeft = geometry.squareTopLeft(ghost.square)
        drawPieceAtAnchor(
            art = art,
            piece = ghost.piece,
            anchorX = geometry.squareCenter(ghost.square).x,
            anchorY = geometry.squareCenter(ghost.square).y,
            scale = geometry.scaleAt(ghost.square),
            alpha = 0.45f,
            shadowAlpha = 0.20f,
        )
    }
}

private fun DrawScope.drawMoveAnimation(art: BoardArt?, geometry: BoardGeometry, anim: ActiveMove) {
    if (art == null) return
    val move = anim.move
    val p = anim.slide.value.coerceIn(0f, 1f)
    val settle = anim.settle.value.coerceIn(0f, 1f)
    val cell = geometry.cellPx.toFloat()
    val anchorOffset = 0f

    // 被吃的子淡出并轻微缩小（吃过路兵时在旁边的格子）。
    val captured = move.captured
    val capturedSquare = move.capturedSquare
    if (captured != null && capturedSquare != null && squareIndex(capturedSquare) >= 0) {
        val center = geometry.squareCenter(capturedSquare)
        drawPieceAtAnchor(
            art = art,
            piece = captured,
            anchorX = center.x,
            anchorY = center.y + anchorOffset,
            scale = geometry.scaleAt(capturedSquare) * (1f - 0.12f * p),
            alpha = 1f - p,
            shadowAlpha = 0f,
        )
    }

    val from = geometry.squareCenter(move.from)
    val to = geometry.squareCenter(move.to)
    val center = lerp(from, to, p)
    val finished = p >= 0.999f
    val piece = if (finished && move.promotion != null) {
        if (move.piece.isUpperCase()) move.promotion.uppercaseChar() else move.promotion
    } else {
        move.piece
    }
    val depth = geometry.scaleAt(move.from) + (geometry.scaleAt(move.to) - geometry.scaleAt(move.from)) * p
    val scale = depth * (if (finished) 1.06f - 0.06f * settle else 1f)
    drawPieceAtAnchor(
        art = art,
        piece = piece,
        anchorX = center.x,
        anchorY = center.y + anchorOffset,
        scale = scale,
        alpha = 1f,
        shadowAlpha = 1f,
    )

    // 易位时车同时滑过去。
    val rookFrom = move.rookFrom
    val rookTo = move.rookTo
    if (rookFrom != null && rookTo != null) {
        val rc = lerp(geometry.squareCenter(rookFrom), geometry.squareCenter(rookTo), p)
        drawPieceAtAnchor(
            art = art,
            piece = if (move.piece.isUpperCase()) 'R' else 'r',
            anchorX = rc.x,
            anchorY = rc.y + anchorOffset,
            scale = geometry.scaleAt(rookTo),
            alpha = 1f,
            shadowAlpha = 1f,
        )
    }
}

private fun DrawScope.drawDragPiece(
    art: BoardArt?,
    geometry: BoardGeometry,
    drag: DragState,
    piece: Char,
    dragReturn: Animatable<Float, *>?,
) {
    if (art == null || piece == '.') return
    val cell = geometry.cellPx.toFloat()
    val home = geometry.squareCenter(drag.from)
    val returningFrom = drag.returningFrom
    val returnProgress = if (returningFrom != null && dragReturn != null) {
        dragReturn.value.coerceIn(0f, 1f)
    } else {
        0f
    }
    val position = if (returningFrom != null && dragReturn != null) {
        lerp(returningFrom, home, returnProgress)
    } else {
        drag.pointer
    }
    // 拿起：阴影留在原格、变大变淡；棋子跟手、放大 1.08、上浮约 0.12 格。
    val topLeft = geometry.squareTopLeft(drag.from)
    val homeAnchorY = home.y
    val depth = geometry.scaleAt(drag.from)
    val sprite = art.sprite(piece)
    if (sprite != null) {
        val shadowLeft = home.x - sprite.anchorX * 1.18f * depth
        val shadowTop = homeAnchorY - sprite.anchorY * 1.18f * depth
        val shadow = sprite.shadow
        if (shadow != null) {
            drawImage(
                shadow,
                dstOffset = IntOffset(shadowLeft.roundToInt(), shadowTop.roundToInt()),
                dstSize = IntSize(
                    (art.spriteWidthPx * 1.18f * depth).roundToInt().coerceAtLeast(1),
                    (art.spriteHeightPx * 1.18f * depth).roundToInt().coerceAtLeast(1),
                ),
                alpha = 0.55f,
                filterQuality = FilterQuality.Low,
            )
        }
    }
    drawPieceAtAnchor(
        art = art,
        piece = piece,
        anchorX = position.x,
        anchorY = position.y + cell * 0.06f,
        scale = depth * (1.08f - 0.08f * returnProgress),
        alpha = 1f,
        shadowAlpha = 0f,
    )
}

private fun DrawScope.drawLegalHints(
    geometry: BoardGeometry,
    colors: BoardColors,
    position: BoardPosition,
    selected: String,
    legalMoves: Map<String, List<String>>,
    style: BoardRenderStyle,
) {
    val moves = legalMoves[selected] ?: return
    val cell = geometry.cellPx.toFloat()
    val seen = HashSet<String>(moves.size)
    for (uci in moves) {
        if (uci.length < 4) continue
        val to = uci.substring(2, 4)
        if (squareIndex(to) < 0 || !seen.add(to)) continue
        val center = geometry.planeCenter(to)
        val occupied = position.pieceAt(to) != '.'
        if (occupied) {
            drawCircle(
                color = colors.legalDot,
                radius = style.ringRadius,
                center = center,
                style = style.ringStroke,
            )
        } else {
            drawCircle(color = colors.legalDot, radius = style.dotRadius, center = center)
        }
        // 吃过路兵的目标格是空的，给个稍大的小圈，和普通空位区分开。
        val piece = position.pieceAt(selected)
        if (!occupied && piece.lowercaseChar() == 'p' &&
            fileOf(selected) != fileOf(to) && uci.length == 4
        ) {
            drawCircle(
                color = colors.legalDot,
                radius = cell * 0.22f,
                center = center,
                style = Stroke(width = cell * 0.045f),
            )
        }
    }
}

private fun DrawScope.drawDragTarget(
    geometry: BoardGeometry,
    colors: BoardColors,
    drag: DragState,
    legalMoves: Map<String, List<String>>,
    style: BoardRenderStyle,
) {
    if (drag.returningFrom != null) return
    val target = geometry.squareAt(drag.pointer) ?: return
    val legal = legalMoves[drag.from]?.any { it.length >= 4 && it.substring(2, 4) == target } == true
    val color = if (legal) colors.hint else colors.threat
    val cell = geometry.cellPx.toFloat()
    val topLeft = geometry.planeTopLeft(target)
    drawRoundRect(
        color = color.copy(alpha = color.alpha * 0.35f),
        topLeft = topLeft,
        size = Size(cell, cell),
        cornerRadius = style.targetCorner,
    )
    drawRoundRect(
        color = color,
        topLeft = topLeft + Offset(cell * 0.03f, cell * 0.03f),
        size = Size(cell * 0.94f, cell * 0.94f),
        cornerRadius = style.targetCorner,
        style = style.targetStroke,
    )
}

/**
 * 箭头画在棋盘面上（棋子下面）。每个箭头单独 saveLayer，再按箭头颜色的 alpha 合成：
 * 多个箭头叠在一起时不会因为逐段半透明叠加而黑成一团。在棋子下面可以画得更实一些
 * （约 2.2 倍于格子染色的 alpha），像马克笔画在木头上。
 */
private fun DrawScope.drawArrows(arrows: List<ArrowVisual>, style: BoardRenderStyle) {
    if (arrows.isEmpty()) return
    drawIntoCanvas { canvas ->
        for (arrow in arrows) {
            style.arrowPaint.alpha = (arrow.color.alpha * 2.2f).coerceIn(0f, 0.85f)
            canvas.saveLayer(style.layerBounds, style.arrowPaint)
            val solid = arrow.color.copy(alpha = 1f)
            drawPath(arrow.line, solid, style = style.arrowStroke)
            drawPath(arrow.head, solid)
            canvas.restore()
        }
    }
}

/** 坐标：写在棋盘外框带上。左边每行中间 1～8，下边每列中间 a～h；翻转时跟着翻。 */
private fun DrawScope.drawCoordinates(geometry: BoardGeometry, colors: BoardColors, coords: CoordLayouts) {
    val leftU = -geometry.frameLeftSquares / 2f
    val bottomV = 8f + geometry.frameBottomSquares / 2f
    for (row in 0..7) {
        val rank = if (geometry.flipped) row + 1 else 8 - row
        val layout = coords.numbers[rank - 1]
        val c = geometry.project(leftU, row + 0.5f)
        val k = geometry.scaleAt(row + 0.5f)
        scale(k, pivot = c) {
            drawText(
                textLayoutResult = layout,
                color = colors.coordOnFrame,
                topLeft = Offset(c.x - layout.size.width / 2f, c.y - layout.size.height / 2f),
            )
        }
    }
    val k = geometry.scaleAt(bottomV)
    for (col in 0..7) {
        val file = if (geometry.flipped) 7 - col else col
        val layout = coords.letters[file]
        val c = geometry.project(col + 0.5f, bottomV)
        scale(k, pivot = c) {
            drawText(
                textLayoutResult = layout,
                color = colors.coordOnFrame,
                topLeft = Offset(c.x - layout.size.width / 2f, c.y - layout.size.height / 2f),
            )
        }
    }
}

/**
 * 拖动 / 选中时把格子名贴出来：
 * - 选中：贴在格子左上角；
 * - 拖动：贴在手指下目标格的上方（拖到顶行时落在外框带/顶部预留区里）。
 * 标签画在所有东西上面，保证不会被棋子或箭头盖住。
 */
private fun DrawScope.drawSquareLabels(
    geometry: BoardGeometry,
    colors: BoardColors,
    selected: String?,
    drag: DragState?,
    labels: SquareLabels,
) {
    val cell = geometry.cellPx.toFloat()
    val padX = cell * 0.05f
    val padY = cell * 0.03f
    val corner = CornerRadius(cell * 0.06f)
    val border = (cell * 0.012f).coerceAtLeast(1f)
    val maxLeft = size.width
    val maxTop = size.height

    fun drawBadge(layout: TextLayoutResult, left: Float, top: Float) {
        val w = layout.size.width + padX * 2f
        val h = layout.size.height + padY * 2f
        drawRoundRect(
            color = colors.frameBand.copy(alpha = 0.94f),
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = colors.frameEdge,
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = corner,
            style = Stroke(width = border),
        )
        drawText(
            textLayoutResult = layout,
            color = colors.coordOnFrame,
            topLeft = Offset(left + padX, top + padY),
        )
    }

    val showSelected = selected != null && (drag == null || !drag.moved)
    if (showSelected) {
        val index = squareIndex(selected)
        if (index >= 0) {
            val topLeft = geometry.squareTopLeft(selected)
            drawBadge(
                layout = labels.layouts[index],
                left = topLeft.x + cell * 0.05f,
                top = topLeft.y + cell * 0.03f,
            )
        }
    }

    if (drag != null && drag.moved && drag.returningFrom == null) {
        val target = geometry.squareAt(drag.pointer)
        if (target != null) {
            val index = squareIndex(target)
            val layout = labels.layouts[index]
            val w = layout.size.width + padX * 2f
            val h = layout.size.height + padY * 2f
            val topLeft = geometry.squareTopLeft(target)
            val left = (topLeft.x + (cell - w) / 2f).coerceIn(0f, (maxLeft - w).coerceAtLeast(0f))
            val top = (topLeft.y - h - cell * 0.04f).coerceIn(0f, (maxTop - h).coerceAtLeast(0f))
            drawBadge(layout, left, top)
        }
    }
}
