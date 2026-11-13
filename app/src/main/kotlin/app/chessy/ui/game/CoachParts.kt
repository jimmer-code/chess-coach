package app.chessy.ui.game

import app.chessy.game.WalkView
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import app.chessy.game.BubbleTone
import app.chessy.game.CoachUiState
import app.chessy.game.EvalView
import app.chessy.game.HintView
import app.chessy.game.IdeaCardView
import app.chessy.game.MoveVerdict
import app.chessy.game.OpeningBranch
import app.chessy.game.OpeningLine
import app.chessy.game.RuleCard
import app.chessy.game.RuleKind
import app.chessy.game.WhySource
import app.chessy.game.WhyView
import app.chessy.ui.common.PillButton
import app.chessy.ui.common.SectionLabel
import app.chessy.ui.common.ThinkingDots
import app.chessy.ui.theme.ChessyPalette
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette

/*
 * M2 教练界面：开局条 / 开局面板、局势条、教练气泡、三级提示卡、判语记号、"为什么？"面板、规则卡。
 * 数据全部来自 CoachUiState（game/CoachContract.kt），这里不做任何教学逻辑。
 */

/** 棋子两色：白 / 黑。木色主题下白子偏暖、黑子偏深棕；暗色主题下黑子更黑，靠描边区分。 */
private fun ChessyPalette.whiteSide(): Color = if (dark) Color(0xFFEDE5D5) else Color(0xFFFCF8EF)
private fun ChessyPalette.blackSide(): Color = if (dark) Color(0xFF23221E) else Color(0xFF3B2F24)

// ---------------------------------------------------------------- 开局条 / 开局面板

/** 外屏顶栏的开局条。点开底部开局面板；离开开局库后文字变淡。 */
@Composable
fun OpeningBar(opening: OpeningLine?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val inBook = opening?.inBook != false
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = opening != null, onClick = onClick)
                .testTag("opening_title")
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (inBook) p.accent else p.textTertiary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                opening?.title ?: "开局",
                modifier = Modifier.widthIn(max = 240.dp),
                color = if (inBook && opening != null) p.textPrimary else p.textTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (opening != null) {
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Filled.KeyboardArrowUp,
                    contentDescription = "开局面板",
                    modifier = Modifier.size(16.dp),
                    tint = p.textTertiary,
                )
            }
        }
    }
}

/** 内屏右侧面板顶部的"开局"卡片。点一下在面板里展开开局树，不盖住棋盘。 */
@Composable
fun OpeningCard(
    opening: OpeningLine?,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = chessyPalette()
    val inBook = opening?.inBook != false
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("opening_card")
            .border(1.dp, p.hairline, RoundedCornerShape(14.dp))
            .clickable(enabled = opening != null, onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("开局", color = p.textTertiary, fontSize = 10.sp, letterSpacing = 0.6.sp)
                Spacer(Modifier.weight(1f))
                if (opening != null) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起开局" else "展开开局",
                        modifier = Modifier.size(18.dp),
                        tint = p.textTertiary,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                opening?.title ?: "开局",
                color = if (inBook && opening != null) p.textPrimary else p.textTertiary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 开局面板内容：当前开局 + ECO、你这一等级常走的下一步、思路卡。
 * 外屏放进底部面板（外层滚动），内屏放进右侧面板的展开区域。
 */
@Composable
fun OpeningPanelContent(
    opening: OpeningLine?,
    branches: List<OpeningBranch>,
    modifier: Modifier = Modifier,
) {
    val p = chessyPalette()
    Column(modifier.fillMaxWidth().testTag("opening_panel").padding(horizontal = 18.dp, vertical = 2.dp)) {
        if (opening == null) {
            Text("还没有开局信息", color = p.textSecondary, fontSize = 13.sp)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                opening.title,
                modifier = Modifier.weight(1f),
                color = p.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            opening.eco?.let { eco ->
                Spacer(Modifier.width(8.dp))
                Text(
                    eco,
                    color = p.accent,
                    style = MonoNumberStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(p.accentSoft)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (!opening.inBook) {
            Spacer(Modifier.height(4.dp))
            Text(
                "已离开开局库。下面是最后一个已知开局的思路，供你参考。",
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }

        if (branches.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            SectionLabel("你这个等级的棋手常这么走")
            Spacer(Modifier.height(6.dp))
            branches.forEachIndexed { index, branch -> BranchRow(index, branch) }
        }

        val idea = opening.idea
        if (idea != null) {
            Spacer(Modifier.height(18.dp))
            IdeaCard(idea)
        } else if (opening.inBook && branches.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("这个开局还没有思路卡。", color = p.textTertiary, fontSize = 11.sp)
        }
    }
}

@Composable
private fun BranchRow(index: Int, branch: OpeningBranch) {
    val p = chessyPalette()
    Row(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .testTag("opening_branch_$index"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            branch.san,
            modifier = Modifier.width(52.dp),
            color = p.textPrimary,
            style = MonoNumberStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(p.sunken),
        ) {
            Box(
                Modifier
                    .fillMaxWidth((branch.percent / 100f).coerceIn(0.04f, 1f))
                    .fillMaxHeight()
                    .background(p.accent),
            )
        }
        Text(
            "${branch.percent}%",
            modifier = Modifier.width(40.dp).padding(start = 6.dp),
            color = p.textSecondary,
            style = MonoNumberStyle.copy(fontSize = 10.sp),
            maxLines = 1,
        )
        Text(
            branch.nameZh ?: "—",
            modifier = Modifier.width(96.dp),
            color = if (branch.nameZh != null) p.textSecondary else p.textTertiary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (branch.hasIdeaCard) {
            Icon(
                Icons.Filled.Bookmark,
                contentDescription = "有思路卡",
                modifier = Modifier.size(12.dp),
                tint = p.accent,
            )
        }
    }
}

@Composable
private fun IdeaCard(idea: IdeaCardView) {
    val p = chessyPalette()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .border(1.dp, p.hairline, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        SectionLabel("思路")
        Spacer(Modifier.height(5.dp))
        Text(idea.summary, color = p.textPrimary, fontSize = 12.sp, lineHeight = 18.sp)
        if (idea.ideas.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            idea.ideas.forEach { BulletLine(it, p.textSecondary) }
        }
        if (idea.traps.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("新手常见陷阱", color = p.danger, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(3.dp))
            idea.traps.forEach { BulletLine(it, p.textSecondary) }
        }
    }
}

@Composable
private fun BulletLine(text: String, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text("·", color = color, fontSize = 12.sp, lineHeight = 17.sp)
        Spacer(Modifier.width(5.dp))
        Text(text, color = color, fontSize = 11.sp, lineHeight = 17.sp)
    }
}

// ---------------------------------------------------------------- 局势条

/** 人方视角的胜率。两段颜色：人方一段用他自己的棋色，对手一段用相反的棋色。 */
@Composable
private fun evalFraction(eval: EvalView?): Float {
    val target = if (eval == null) 0.5f else eval.winChance.coerceIn(0.03f, 0.97f)
    val fraction by animateFloatAsState(targetValue = target, animationSpec = tween(360), label = "eval-fraction")
    return fraction
}

/** 外屏：对手条和棋盘之间的 4dp 横条，人方份额从左往右。 */
@Composable
fun EvalStrip(
    eval: EvalView?,
    humanColor: ChessColor,
    modifier: Modifier = Modifier,
) {
    val p = chessyPalette()
    val fraction = evalFraction(eval)
    val shape = RoundedCornerShape(2.dp)
    val human = if (humanColor == ChessColor.WHITE) p.whiteSide() else p.blackSide()
    val opponent = if (humanColor == ChessColor.WHITE) p.blackSide() else p.whiteSide()
    Box(
        modifier
            .clip(shape)
            .background(p.sunken)
            .border(0.5.dp, p.hairline, shape)
            .testTag("eval_bar"),
    ) {
        if (eval == null) {
            Box(Modifier.fillMaxSize().background(p.textTertiary.copy(alpha = 0.45f)))
        } else {
            Box(Modifier.fillMaxSize().background(opponent))
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(human))
            // 中线刻度：一眼看出谁多谁少
            Box(Modifier.align(Alignment.Center).width(1.5.dp).fillMaxHeight().background(p.accent))
        }
    }
}

/** 内屏：棋盘旁边的竖条，人方份额从下往上。 */
@Composable
fun EvalBarVertical(eval: EvalView?, humanColor: ChessColor, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    val fraction = evalFraction(eval)
    val shape = RoundedCornerShape(4.dp)
    val human = if (humanColor == ChessColor.WHITE) p.whiteSide() else p.blackSide()
    val opponent = if (humanColor == ChessColor.WHITE) p.blackSide() else p.whiteSide()
    Box(
        modifier
            .clip(shape)
            .background(p.sunken)
            .border(0.5.dp, p.hairline, shape)
            .testTag("eval_bar"),
    ) {
        if (eval == null) {
            Box(Modifier.fillMaxSize().background(p.textTertiary.copy(alpha = 0.45f)))
        } else {
            Box(Modifier.fillMaxSize().background(opponent))
            Box(Modifier.fillMaxWidth().fillMaxHeight(fraction).align(Alignment.BottomCenter).background(human))
        }
    }
}

/** "势均力敌"+"-0.4"。showNumbers 关掉时 numberText 为 null，只显示文字。 */
@Composable
fun EvalWords(eval: EvalView?, modifier: Modifier = Modifier) {
    val p = chessyPalette()
    if (eval == null) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(p.accent))
        Spacer(Modifier.width(5.dp))
        Text(
            eval.words,
            color = p.textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        eval.numberText?.let { number ->
            Spacer(Modifier.width(5.dp))
            Text(number, color = p.textTertiary, style = MonoNumberStyle.copy(fontSize = 10.sp), maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------- 教练气泡 / 提示卡

/**
 * 教练气泡。有教练的话时用 coach.bubble.text，否则退回 M1 的"它走了什么 / 轮到你了"。
 * 语调只用一个小圆点和文字颜色表示，不整块染色。
 */
@Composable
fun CoachBubbleView(
    coach: CoachUiState,
    fallbackText: String,
    onWhy: () -> Unit,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    val p = chessyPalette()
    val bubble = coach.bubble
    val tone = bubble?.tone ?: BubbleTone.INFO
    val toneColor = when (tone) {
        BubbleTone.INFO -> p.accent
        BubbleTone.WARN -> p.danger
        BubbleTone.PRAISE -> p.positive
    }
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("coach_bubble")
            .border(1.dp, p.hairline, RoundedCornerShape(12.dp)),
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 11.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(toneColor))
            Spacer(Modifier.width(9.dp))
            Text(
                bubble?.text ?: fallbackText,
                modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                color = p.textPrimary,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (coach.enabled && bubble?.ply != null) {
                Spacer(Modifier.width(2.dp))
                Text(
                    "为什么？",
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onWhy)
                        .testTag("btn_why")
                        .padding(horizontal = 7.dp, vertical = 6.dp),
                    color = p.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 提示卡：点一次提示就直接给出最好的一步（棋盘上同时画箭头）和原因。 */
@Composable
fun HintCard(
    hint: HintView,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onWhy: () -> Unit = {},
    maxLines: Int = 2,
) {
    val p = chessyPalette()
    val why = hint.why
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("hint_card")
            .border(1.dp, p.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
    ) {
        // 不用 fillMaxSize：Surface 会把固定高度传下来（外屏 50dp 槽位），侧栏里则按内容高度。
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hint.pending) {
                CircularProgressIndicator(Modifier.size(14.dp).testTag("hint_pending"), color = p.accent, strokeWidth = 2.dp)
            } else {
                Icon(Icons.Filled.Lightbulb, null, Modifier.size(16.dp), tint = p.accent)
            }
            Spacer(Modifier.width(8.dp))
            run {
                Text(
                    hint.text,
                    modifier = Modifier.weight(1f).padding(vertical = 2.dp).testTag("hint_text"),
                    color = p.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 16.sp,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                )
                if (why != null) {
                    Text(
                        "为什么",
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(p.accent.copy(alpha = 0.16f))
                            .clickable(onClick = onWhy)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("hint_why"),
                        color = p.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose)
                    .testTag("hint_close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, "收起提示", Modifier.size(15.dp), tint = p.textTertiary)
            }
        }
    }
}

/**
 * 提示"为什么"的讲解卡：标题 + 一两句话，右上角翻页（‹ 2/6 ›）和关闭；点正文也翻到下一页。
 * 翻页时棋盘跟着换到这一页的局面（由 GameScreen 处理）。
 */
@Composable
fun WalkCard(
    walk: WalkView,
    index: Int,
    onIndex: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 3,
    /** false = 不画卡片上的小翻页箭头（做题页用下面的大按钮翻页）。 */
    showNav: Boolean = true,
) {
    val p = chessyPalette()
    val n = walk.steps.size
    val page = walk.steps[index.coerceIn(0, n - 1)]
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("walk_card")
            .border(1.dp, p.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 3.dp, top = 2.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    page.title,
                    modifier = Modifier.weight(1f).testTag("walk_title"),
                    color = p.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showNav) {
                    WalkNav(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一页", index > 0, "walk_prev") { onIndex(index - 1) }
                }
                Text("${index + 1}/$n", color = p.textTertiary, fontSize = 11.sp, modifier = Modifier.testTag("walk_count"))
                if (showNav) {
                    WalkNav(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一页", index < n - 1, "walk_next") { onIndex(index + 1) }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClose).testTag("walk_close"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, "结束讲解", Modifier.size(16.dp), tint = p.textTertiary)
                }
            }
            Text(
                page.text,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = index < n - 1) { onIndex(index + 1) }
                    .padding(end = 9.dp)
                    .testTag("walk_text"),
                color = p.textPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WalkNav(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val p = chessyPalette()
    Box(
        Modifier.size(32.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = if (enabled) p.accent else p.textTertiary.copy(alpha = 0.4f))
    }
}

// ---------------------------------------------------------------- 判语

/** 着法列表里人方每一步后面的小记号。GOOD 只给一个很淡的点，BEST 用 ✓。 */
fun verdictMark(verdict: MoveVerdict): String = when (verdict) {
    MoveVerdict.BEST -> "✓"
    MoveVerdict.GOOD -> "·"
    MoveVerdict.INACCURACY -> "?!"
    MoveVerdict.MISTAKE -> "?"
    MoveVerdict.BLUNDER -> "??"
}

@Composable
fun verdictColor(verdict: MoveVerdict): Color {
    val p = chessyPalette()
    return when (verdict) {
        MoveVerdict.BEST -> p.positive
        MoveVerdict.GOOD -> p.textTertiary
        MoveVerdict.INACCURACY -> if (p.dark) Color(0xFFD8B25E) else Color(0xFFA97A25)
        MoveVerdict.MISTAKE -> if (p.dark) Color(0xFFE0915A) else Color(0xFFC1682F)
        MoveVerdict.BLUNDER -> p.danger
    }
}

// ---------------------------------------------------------------- 底部面板 / 规则卡

/**
 * 底部面板（自绘，不用 ModalBottomSheet：这样和结束卡片同一套风格，也在同一个窗口里）。
 * 有遮罩，点遮罩或关闭按钮收起。
 */
@Composable
fun CoachBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = chessyPalette()
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (p.dark) 0.55f else 0.32f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .testTag("sheet_scrim"),
        )
        Surface(
            color = p.raised,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            shadowElevation = 16.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .testTag("coach_sheet"),
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = 9.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(p.hairline))
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 6.dp, bottom = 24.dp),
                    content = content,
                )
            }
        }
    }
}

/** "为什么？"面板内容。loading 时三点动画，出文字后下面标来源。 */
@Composable
fun WhyPanelContent(why: WhyView, onClose: () -> Unit) {
    val p = chessyPalette()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("为什么？")
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose)
                    .testTag("why_close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, "关闭讲解", Modifier.size(17.dp), tint = p.textTertiary)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            why.question,
            modifier = Modifier.testTag("why_question"),
            color = p.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 22.sp,
        )
        Spacer(Modifier.height(12.dp))
        if (why.loading) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("why_loading")) {
                ThinkingDots(p.accent)
                Spacer(Modifier.width(9.dp))
                Text("教练正在想…", color = p.textSecondary, fontSize = 12.sp)
            }
        } else {
            Text(
                why.text ?: "",
                modifier = Modifier.testTag("why_text"),
                color = p.textPrimary,
                fontSize = 13.sp,
                lineHeight = 21.sp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (why.source == WhySource.ONLINE) "教练讲解（联网）" else "离线讲解",
                modifier = Modifier.testTag("why_source"),
                color = p.textTertiary,
                fontSize = 10.sp,
            )
        }
    }
}

/** 规则卡：第一次遇到易位 / 吃过路兵 / 升变时弹一次。 */
@Composable
fun RuleCardOverlay(card: RuleCard, onDismiss: () -> Unit) {
    val p = chessyPalette()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = p.raised,
            shape = RoundedCornerShape(22.dp),
            shadowElevation = 12.dp,
            modifier = Modifier
                .padding(28.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .testTag("rule_card")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("小规则")
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, "关闭", Modifier.size(16.dp), tint = p.textTertiary)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(card.title, color = p.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(card.body, color = p.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(12.dp))
                RuleDiagram(card.kind)
                Spacer(Modifier.height(16.dp))
                PillButton(
                    text = "知道了",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().testTag("rule_ok"),
                    primary = true,
                    height = 44.dp,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

/** 文字示意（不画图）：三张卡各一行。 */
@Composable
private fun RuleDiagram(kind: RuleKind) {
    val p = chessyPalette()
    val line = when (kind) {
        RuleKind.CASTLING -> "王 e1 → g1，车 h1 → f1（或长易位：王 e1 → c1，车 a1 → d1）"
        RuleKind.EN_PASSANT -> "你的兵 e5 ↘ d6，吃掉旁边 d5 上的兵"
        RuleKind.PROMOTION -> "兵 e7 → e8，选一个：后 / 车 / 象 / 马"
    }
    Text(
        line,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(p.sunken)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        color = p.textSecondary,
        style = MonoNumberStyle.copy(fontSize = 11.sp, lineHeight = 17.sp),
    )
}
