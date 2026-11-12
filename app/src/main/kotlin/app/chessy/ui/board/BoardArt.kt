package app.chessy.ui.board

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * 皮肤素材：解析 assets/art/<skin>/skin.json，在后台把 WebP 按实际格子像素预缩放成 ImageBitmap，
 * 按（皮肤 + 格子像素）缓存。绘制代码只拿现成的位图，draw 里不读 assets、不解码。
 *
 * 规则见 art/README.md 的「App 素材约定」：
 * 棋子缩放到宽 = widthSquares × 格宽，图上 (anchorX, anchorY) 落在（格子中心 x，
 * 格子上沿 + anchorYInSquare × 行高）；行高 = rowScale × 格宽（45° 正交时 sin45°）。
 * 阴影用同一变换先画。
 */

@Serializable
internal data class SkinSpec(
    val version: Int = 1,
    val skin: String = "",
    val board: BoardSpec,
    val sprite: SpriteSpec,
    val pieces: Map<String, PieceSpec>,
    val colors: Map<String, String> = emptyMap(),
)

@Serializable
internal data class BoardSpec(val file: String, val size: Int = 0)

@Serializable
internal data class SpriteSpec(
    val width: Int,
    val height: Int,
    val widthSquares: Float,
    val anchorYInSquare: Float,
    /** 棋盘面竖向压扁比例（= sin 仰角）；旧素材没有这个字段时是 1（俯视棋盘）。 */
    val rowScale: Float = 1f,
    /** 渲染棋子的相机仰角；没有时由 rowScale 反推。 */
    val elevationDeg: Float = 0f,
    /** 相机到棋盘中心的距离（格）；0 = 正交。 */
    val distanceSquares: Float = 0f,
)

@Serializable
internal data class PieceSpec(
    val file: String,
    val shadow: String? = null,
    val anchorX: Float,
    val anchorY: Float,
    val heightSquares: Float = 0f,
)

/**
 * 皮肤素材的运行时度量。`visibleHeadroomSquares` 是**可见**棋子头顶（alpha 包围盒）
 * 高出棋盘上沿多少格，取所有棋子里最大的。用它而不是整张图的透明边，35° 原型素材
 * 下算出来约 0.87 格；整张图会到 0.97，棋盘会被不必要地缩小。
 *
 * 素材/锚点变化时自动重算，组件顶部预留跟着变。
 */
internal class SkinMetrics(
    val spec: SkinSpec,
    val visibleHeadroomSquares: Float,
) {
    val rowScale: Float get() = spec.sprite.rowScale

    val elevationDeg: Float
        get() = spec.sprite.elevationDeg.takeIf { it > 0f }
            ?: Math.toDegrees(kotlin.math.asin(spec.sprite.rowScale.coerceIn(0f, 1f).toDouble())).toFloat()

    val distanceSquares: Float get() = spec.sprite.distanceSquares
}

internal object SkinMetricsCache {
    private val entries = HashMap<String, SkinMetrics>()

    fun peek(skin: BoardSkin): SkinMetrics? = synchronized(entries) { entries[skin.assetDir] }

    fun put(skin: BoardSkin, metrics: SkinMetrics) {
        synchronized(entries) { entries[skin.assetDir] = metrics }
    }
}

/** App 启动时调用：提前量好皮肤几何，棋盘第一帧就用最终尺寸（不跳）。 */
suspend fun preloadSkinMetrics(context: Context, skin: BoardSkin) {
    loadSkinMetrics(context.applicationContext, skin)
}

/** 后台解析 skin.json 并量出可见头顶高度；每个皮肤只算一次。 */
internal suspend fun loadSkinMetrics(context: Context, skin: BoardSkin): SkinMetrics =
    withContext(Dispatchers.IO) {
        SkinMetricsCache.peek(skin)?.let { return@withContext it }
        val spec = SkinSpecCache.get(context, skin)
        val sprite = spec.sprite
        val spriteHeightSquares = sprite.height.toFloat() / sprite.width * sprite.widthSquares
        val thumbW = (sprite.width / 4).coerceAtLeast(1)
        val thumbH = (sprite.height / 4).coerceAtLeast(1)
        var maxHead = 0f
        for ((key, piece) in spec.pieces) {
            if (key.length != 2) continue
            val thumb = decodeScaled(
                context,
                assetPath(skin, piece.file),
                sprite.width,
                sprite.height,
                thumbW,
                thumbH,
            )
            val bounds = PieceAlphaBoundsCache.compute(thumb)
            thumb.recycle()
            val sourceTop = bounds.top.toFloat() * sprite.height / thumb.height
            val topAboveAnchor = (piece.anchorY - sourceTop) / sprite.height * spriteHeightSquares
            val head = topAboveAnchor - sprite.anchorYInSquare * sprite.rowScale
            if (head > maxHead) maxHead = head
        }
        SkinMetrics(spec, maxHead.coerceAtLeast(0f)).also { SkinMetricsCache.put(skin, it) }
    }

/** 一套皮肤的颜色。值来自 skin.json 的 colors 段，解析一次。 */
@Immutable
data class BoardColors(
    val background: Color,
    val frame: Color,
    val frameEdge: Color,
    val coordOnLight: Color,
    val coordOnDark: Color,
    val tray: Color,
    val lastMove: Color,
    val selected: Color,
    val check: Color,
    val legalDot: Color,
    val threat: Color,
    val chance: Color,
    val hint: Color,
    val neutral: Color,
    /** 棋盘外框带的底色；skin.json 没有 frameBand 时用 frame。 */
    val frameBand: Color = frame,
    /** 外框上坐标文字的颜色；skin.json 没有 coordOnFrame 时用 coordOnDark。 */
    val coordOnFrame: Color = coordOnDark,
) {
    fun markColor(kind: MarkKind): Color = when (kind) {
        MarkKind.THREAT, MarkKind.DANGER -> threat
        MarkKind.CHANCE -> chance
        MarkKind.HINT -> hint
        MarkKind.GHOST, MarkKind.NEUTRAL -> neutral
    }

    companion object {
        /** 素材还没解析出来时的占位色，数值和两套 skin.json 一致。 */
        fun fallback(skin: BoardSkin): BoardColors = when (skin) {
            BoardSkin.WOOD, BoardSkin.WOOD_FLAT -> BoardColors(
                background = Color(0xFFF4EFE6), frame = Color(0xFF6B4F35), frameEdge = Color(0xFF3E2C1D),
                coordOnLight = Color(0xFF7A6248), coordOnDark = Color(0xFFEFE3CE), tray = Color(0xFF5A4430),
                lastMove = Color(0x66F5C24A), selected = Color(0x5A79B8E0), check = Color(0x66E04A3C),
                legalDot = Color(0x8C1E1A16), threat = Color(0x66D6402F), chance = Color(0x5AC99A2E),
                hint = Color(0x5A2FA98C), neutral = Color(0x556B5E50),
            )
            BoardSkin.DARK, BoardSkin.DARK_FLAT -> BoardColors(
                background = Color(0xFF141518), frame = Color(0xFF2A2D33), frameEdge = Color(0xFF0B0C0E),
                coordOnLight = Color(0xFF2A2A2A), coordOnDark = Color(0xFFC8CBD2), tray = Color(0xFF1E2126),
                lastMove = Color(0x66F5C24A), selected = Color(0x5A6EA8FF), check = Color(0x66FF5A55),
                legalDot = Color(0x66EDEDED), threat = Color(0x66FF6B57), chance = Color(0x5AFFC24A),
                hint = Color(0x5A4FD6BC), neutral = Color(0x5595A0AC),
            )
        }
    }
}

/** 一张棋子图（或阴影图）在目标尺寸下的位图和锚点。 */
class PieceSprite(
    val image: ImageBitmap,
    val shadow: ImageBitmap?,
    val anchorX: Float,
    val anchorY: Float,
    val heightSquares: Float,
)

/** 已经按某个格子像素预缩放好的一套皮肤素材。 */
class BoardArt(
    val skin: BoardSkin,
    val cellPx: Int,
    val colors: BoardColors,
    val board: ImageBitmap,
    val spriteWidthPx: Int,
    val spriteHeightPx: Int,
    val anchorYInSquare: Float,
    val rowScale: Float,
    val sprites: Map<Char, PieceSprite>,
) {
    val boardSizePx: Int get() = cellPx * 8

    /** 压扁后的棋盘图高度（像素）。 */
    val boardHeightPx: Int get() = board.height

    /** 找不到某个棋子时退回兵图，保证界面不空。 */
    fun sprite(piece: Char): PieceSprite? = sprites[piece] ?: sprites[if (piece.isUpperCase()) 'P' else 'p']
}

/** skin.json 里的文件路径：以 / 开头的相对 assets/art/（平面皮肤借用立体皮肤的棋盘图），否则相对皮肤目录。 */
internal fun assetPath(skin: BoardSkin, file: String): String =
    if (file.startsWith("/")) "art$file" else "art/${skin.assetDir}/$file"

private val skinJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal object SkinSpecCache {
    private val cache = HashMap<String, SkinSpec>()

    fun peek(skin: BoardSkin): SkinSpec? = synchronized(cache) { cache[skin.assetDir] }

    suspend fun get(context: Context, skin: BoardSkin): SkinSpec = synchronized(cache) {
        cache[skin.assetDir]
    } ?: withContext(Dispatchers.IO) {
        val text = context.assets.open("art/${skin.assetDir}/skin.json")
            .bufferedReader().use { it.readText() }
        val spec = skinJson.decodeFromString<SkinSpec>(text)
        synchronized(cache) { cache[skin.assetDir] = spec }
        spec
    }

}

internal object BoardArtCache {
    private const val MAX_ENTRIES = 3
    private val entries = LinkedHashMap<String, BoardArt>(8, 0.75f, true)

    private fun key(skin: BoardSkin, cellPx: Int) = "${skin.assetDir}:$cellPx"

    fun peek(skin: BoardSkin, cellPx: Int): BoardArt? = synchronized(entries) { entries[key(skin, cellPx)] }

    fun put(art: BoardArt) {
        synchronized(entries) {
            entries[key(art.skin, art.cellPx)] = art
            // 折叠 / 展开换尺寸时把旧尺寸从缓存里去掉；位图交给 GC。
            // 不在绘制途中 recycle，避免还有一帧引用着旧位图时崩掉。
            while (entries.size > MAX_ENTRIES) {
                val eldest = entries.keys.iterator()
                if (!eldest.hasNext()) break
                eldest.next()
                eldest.remove()
            }
        }
    }

    internal fun clearForTest() = synchronized(entries) { entries.clear() }
}

/** 后台加载一套皮肤；同一个（皮肤, 格子像素）只解码一次。 */
internal suspend fun loadBoardArt(context: Context, skin: BoardSkin, cellPx: Int): BoardArt =
    withContext(Dispatchers.IO) {
        BoardArtCache.peek(skin, cellPx)?.let { return@withContext it }
        val spec = SkinSpecCache.get(context, skin)
        val spriteW = (spec.sprite.widthSquares * cellPx).roundToInt().coerceAtLeast(8)
        val spriteH = (spriteW * spec.sprite.height.toFloat() / spec.sprite.width).roundToInt().coerceAtLeast(8)

        val boardPx = (cellPx * 8).coerceAtLeast(8)
        // 俯视的棋盘图按正方形解码，绘制时套平面→屏幕的投影矩阵。
        val board = decodeScaled(
            context, assetPath(skin, spec.board.file),
            spec.board.size.coerceAtLeast(1), spec.board.size.coerceAtLeast(1), boardPx, boardPx,
        ).asImageBitmap()

        val scaleX = spriteW.toFloat() / spec.sprite.width
        val scaleY = spriteH.toFloat() / spec.sprite.height
        val shadows = HashMap<String, ImageBitmap>()
        val sprites = HashMap<Char, PieceSprite>()
        for ((key, piece) in spec.pieces) {
            if (key.length != 2) continue
            val pieceChar = if (key[0] == 'w') key[1].uppercaseChar() else key[1].lowercaseChar()
            val bitmap = decodeScaled(
                context, assetPath(skin, piece.file),
                spec.sprite.width, spec.sprite.height, spriteW, spriteH,
            )
            // 棋盘素材已经在内存里，顺带把托盘要用的 alpha 包围盒算好（缩略尺寸，很快）。
            PieceAlphaBoundsCache.putIfAbsent(
                skin = skin,
                piece = pieceChar,
                bounds = PieceAlphaBoundsCache.toSource(
                    bounds = PieceAlphaBoundsCache.compute(bitmap),
                    scaleX = spec.sprite.width.toFloat() / bitmap.width,
                    scaleY = spec.sprite.height.toFloat() / bitmap.height,
                    width = spec.sprite.width,
                    height = spec.sprite.height,
                ),
            )
            val image = bitmap.asImageBitmap()
            val shadowPath = piece.shadow
            val shadow = if (shadowPath == null) null else shadows.getOrPut(shadowPath) {
                decodeScaled(
                    context, assetPath(skin, shadowPath),
                    spec.sprite.width, spec.sprite.height, spriteW, spriteH,
                ).asImageBitmap()
            }
            sprites[pieceChar] = PieceSprite(
                image = image,
                shadow = shadow,
                anchorX = piece.anchorX * scaleX,
                anchorY = piece.anchorY * scaleY,
                heightSquares = piece.heightSquares,
            )
        }

        BoardArt(
            skin = skin,
            cellPx = cellPx,
            colors = spec.colors.toBoardColors(skin),
            board = board,
            spriteWidthPx = spriteW,
            spriteHeightPx = spriteH,
            anchorYInSquare = spec.sprite.anchorYInSquare,
            rowScale = spec.sprite.rowScale,
            sprites = sprites,
        ).also { BoardArtCache.put(it) }
    }

private fun Map<String, String>.toBoardColors(skin: BoardSkin): BoardColors {
    val d = BoardColors.fallback(skin)
    fun c(key: String, def: Color) = this[key]?.let(::parseColor) ?: def
    return BoardColors(
        background = c("background", d.background),
        frame = c("frame", d.frame),
        frameEdge = c("frameEdge", d.frameEdge),
        coordOnLight = c("coordOnLight", d.coordOnLight),
        coordOnDark = c("coordOnDark", d.coordOnDark),
        tray = c("tray", d.tray),
        lastMove = c("lastMove", d.lastMove),
        selected = c("selected", d.selected),
        check = c("check", d.check),
        legalDot = c("legalDot", d.legalDot),
        threat = c("threat", d.threat),
        chance = c("chance", d.chance),
        hint = c("hint", d.hint),
        neutral = c("neutral", d.neutral),
        frameBand = c("frameBand", d.frameBand),
        coordOnFrame = c("coordOnFrame", d.coordOnFrame),
    )
}

/** #RRGGBB 或 #AARRGGBB。解析失败返回不透明白色。 */
internal fun parseColor(hex: String): Color {
    val text = hex.trim().removePrefix("#")
    val argb = when (text.length) {
        8 -> text.toLongOrNull(16)
        6 -> 0xFF000000L or (text.toLongOrNull(16) ?: 0L)
        else -> null
    } ?: return Color.White
    return Color(argb.toInt())
}

/** 解码并按目标像素缩放（保持宽高比由调用方保证）。target 和源尺寸相同时不复制。 */
private fun decodeScaled(
    context: Context,
    path: String,
    srcWidth: Int,
    srcHeight: Int,
    targetWidth: Int,
    targetHeight: Int,
): Bitmap {
    var sample = 1
    while (srcWidth / (sample * 2) >= targetWidth && srcHeight / (sample * 2) >= targetHeight) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inScaled = false
    }
    val raw = context.assets.open(path).use { BitmapFactory.decodeStream(it, null, opts) }
        ?: error("无法解码棋盘素材 $path")
    if (raw.width == targetWidth && raw.height == targetHeight) return raw
    val scaled = Bitmap.createScaledBitmap(raw, targetWidth, targetHeight, true)
    if (scaled !== raw) raw.recycle()
    return scaled
}

// ---- PieceIcon 用的单张棋子图（托盘、升变选择器） ----

internal object PieceIconCache {
    private const val MAX_ENTRIES = 32
    private val entries = LinkedHashMap<String, ImageBitmap>(32, 0.75f, true)

    /** 键是给定框的尺寸，不是缩放后的图片尺寸；同一位置重组不会重复解码。 */
    fun peek(skin: BoardSkin, piece: Char, boxW: Int, boxH: Int): ImageBitmap? =
        synchronized(entries) { entries["${skin.assetDir}:$piece:$boxW:$boxH"] }

    fun put(skin: BoardSkin, piece: Char, boxW: Int, boxH: Int, image: ImageBitmap) {
        synchronized(entries) {
            entries["${skin.assetDir}:$piece:$boxW:$boxH"] = image
            while (entries.size > MAX_ENTRIES) {
                val it = entries.keys.iterator()
                if (!it.hasNext()) break
                it.next()
                it.remove()
            }
        }
    }
}

/**
 * 单张棋子的 alpha 包围盒（阈值 20），每种（皮肤, 棋子）只算一次。
 * 托盘 / 升变选择器的图按这个盒裁掉透明边，避免素材四周的大片透明让棋子显得小。
 */
internal object PieceAlphaBoundsCache {
    private const val THRESHOLD = 20
    private val entries = HashMap<String, Rect>()
    private val lock = Any()

    private fun key(skin: BoardSkin, piece: Char) = "${skin.assetDir}:$piece"

    fun peek(skin: BoardSkin, piece: Char): Rect? = synchronized(lock) { entries[key(skin, piece)] }

    fun put(skin: BoardSkin, piece: Char, bounds: Rect) {
        synchronized(lock) { entries[key(skin, piece)] = bounds }
    }

    /** 只在还没有值时写入（棋盘加载和托盘加载可能并发）。 */
    fun putIfAbsent(skin: BoardSkin, piece: Char, bounds: Rect) {
        synchronized(lock) {
            if (!entries.containsKey(key(skin, piece))) entries[key(skin, piece)] = bounds
        }
    }

    /**
     * 把缩略图上的包围盒换算回素材原始像素，四周各放 1px（缩略图阈值会略紧）。
     * scaleX/scaleY 是“原始像素 / 缩略图像素”，所以是乘不是除。
     */
    fun toSource(bounds: Rect, scaleX: Float, scaleY: Float, width: Int, height: Int): Rect {
        val left = floor(bounds.left * scaleX).toInt() - 1
        val top = floor(bounds.top * scaleY).toInt() - 1
        val right = ceil(bounds.right * scaleX).toInt() + 1
        val bottom = ceil(bounds.bottom * scaleY).toInt() + 1
        return Rect(
            left.coerceIn(0, width - 1),
            top.coerceIn(0, height - 1),
            right.coerceIn(1, width),
            bottom.coerceIn(1, height),
        )
    }

    /** 扫描 alpha 通道；全透明时退回整张图。 */
    fun compute(bitmap: Bitmap): Rect {
        val width = bitmap.width
        val height = bitmap.height
        val row = IntArray(width)
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width) {
                if ((row[x] ushr 24) > THRESHOLD) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        return if (right < left) Rect(0, 0, width, height) else Rect(left, top, right + 1, bottom + 1)
    }
}

/** 解码一张棋子图，裁掉 alpha 透明边后等比缩进给定框（不拉伸）；缓存按给定框尺寸。 */
internal suspend fun loadPieceIcon(
    context: Context,
    skin: BoardSkin,
    piece: Char,
    boxWidth: Int,
    boxHeight: Int,
): ImageBitmap? = withContext(Dispatchers.IO) {
    if (piece !in "pnbrqkPNBRQK" || boxWidth <= 0 || boxHeight <= 0) return@withContext null
    PieceIconCache.peek(skin, piece, boxWidth, boxHeight)?.let { return@withContext it }
    val spec = SkinSpecCache.get(context, skin)
    val pieceSpec = spec.pieces[if (piece.isUpperCase()) "w${piece.uppercaseChar()}" else "b${piece.uppercaseChar()}"]
        ?: return@withContext null

    // 包围盒在 1/4 缩略图上算（约 12k 像素，不用扫整张 384×486）；棋盘素材加载时已经算过就直接用。
    var bounds = PieceAlphaBoundsCache.peek(skin, piece)
    if (bounds == null) {
        val thumbW = (spec.sprite.width / 4).coerceAtLeast(1)
        val thumbH = (spec.sprite.height / 4).coerceAtLeast(1)
        val thumb = decodeScaled(
            context, assetPath(skin, pieceSpec.file),
            spec.sprite.width, spec.sprite.height, thumbW, thumbH,
        )
        val fromThumb = PieceAlphaBoundsCache.toSource(
            bounds = PieceAlphaBoundsCache.compute(thumb),
            scaleX = spec.sprite.width.toFloat() / thumb.width,
            scaleY = spec.sprite.height.toFloat() / thumb.height,
            width = spec.sprite.width,
            height = spec.sprite.height,
        )
        thumb.recycle()
        PieceAlphaBoundsCache.putIfAbsent(skin, piece, fromThumb)
        bounds = fromThumb
    }

    val full = decodeScaled(
        context, assetPath(skin, pieceSpec.file),
        spec.sprite.width, spec.sprite.height, spec.sprite.width, spec.sprite.height,
    )
    val left = bounds.left.coerceIn(0, full.width - 1)
    val top = bounds.top.coerceIn(0, full.height - 1)
    val right = bounds.right.coerceIn(left + 1, full.width)
    val bottom = bounds.bottom.coerceIn(top + 1, full.height)
    val crop = if (left == 0 && top == 0 && right == full.width && bottom == full.height) {
        full
    } else {
        Bitmap.createBitmap(full, left, top, right - left, bottom - top)
    }
    if (crop !== full) full.recycle()

    val scale = minOf(boxWidth.toFloat() / crop.width, boxHeight.toFloat() / crop.height)
    val fitW = (crop.width * scale).roundToInt().coerceIn(1, boxWidth)
    val fitH = (crop.height * scale).roundToInt().coerceIn(1, boxHeight)
    val scaled = if (fitW == crop.width && fitH == crop.height) {
        crop
    } else {
        Bitmap.createScaledBitmap(crop, fitW, fitH, true)
    }
    if (scaled !== crop) crop.recycle()
    val image = scaled.asImageBitmap()
    PieceIconCache.put(skin, piece, boxWidth, boxHeight, image)
    image
}

/** 占位用的 Unicode 字形。 */
internal fun glyph(piece: Char): String = when (piece) {
    'K' -> "♔"; 'Q' -> "♕"; 'R' -> "♖"; 'B' -> "♗"; 'N' -> "♘"; 'P' -> "♙"
    'k' -> "♚"; 'q' -> "♛"; 'r' -> "♜"; 'b' -> "♝"; 'n' -> "♞"; else -> "♟"
}
