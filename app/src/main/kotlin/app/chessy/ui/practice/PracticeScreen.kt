package app.chessy.ui.practice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.practice.PracticeController
import app.chessy.practice.PracticeEntry
import app.chessy.practice.PracticeHome
import app.chessy.practice.PracticeMode
import app.chessy.practice.PracticeSection
import app.chessy.practice.OpeningDrillHome
import app.chessy.puzzles.PuzzlePhase
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette

/** 开局一节默认显示的分类数；多了收在"展开全部"后面（开局大类可能有几十个）。 */
private const val OPENING_COLLAPSED = 6

/**
 * 练习页（PLAN ⑧）：顶部题目分和今日统计，两张入口大卡（每日 10 题、错题本），
 * 下面开局 / 中局 / 残局三节分类格子。数据全部来自 [PracticeController.home]，
 * 这里不做任何判题 / 选题逻辑。竖排一列；内屏横放左边分数和入口卡、右边三节。
 */
@Composable
fun PracticeScreen(
    controller: PracticeController,
    onBack: () -> Unit,
    onStart: (PracticeMode) -> Unit,
    openingHome: OpeningDrillHome? = null,
    onOpeningRoutes: () -> Unit = {},
) {
    val home by controller.home.collectAsStateWithLifecycle()
    // 每次进入（含从做题页返回）重新统计分数、到期错题和各分类的进度。
    LaunchedEffect(controller) { controller.refreshHome() }
    val p = chessyPalette()

    Box(Modifier.fillMaxSize().background(p.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp && maxWidth > maxHeight
            if (wide) WidePractice(home, onBack, onStart, openingHome, onOpeningRoutes) else CompactPractice(home, onBack, onStart, openingHome, onOpeningRoutes)
        }
    }
}

@Composable
private fun CompactPractice(
    home: PracticeHome,
    onBack: () -> Unit,
    onStart: (PracticeMode) -> Unit,
    openingHome: OpeningDrillHome?,
    onOpeningRoutes: () -> Unit,
) {
    Column(Modifier.fillMaxSize().testTag("practice_screen")) {
        PracticeTopBar(onBack)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
            ScoreHeader(home)
            Spacer(Modifier.height(14.dp))
            OpeningTrainingCard(openingHome, Modifier.fillMaxWidth().height(104.dp), onOpeningRoutes)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DailyCard(home, Modifier.weight(1f).height(118.dp), onStart)
                ReviewCard(home, Modifier.weight(1f).height(118.dp), onStart)
            }
            Spacer(Modifier.height(20.dp))
            Sections(home, columns = 2, onStart)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun WidePractice(
    home: PracticeHome,
    onBack: () -> Unit,
    onStart: (PracticeMode) -> Unit,
    openingHome: OpeningDrillHome?,
    onOpeningRoutes: () -> Unit,
) {
    Row(Modifier.fillMaxSize().testTag("practice_screen").padding(horizontal = 20.dp, vertical = 12.dp)) {
        Column(Modifier.width(300.dp).fillMaxHeight()) {
            PracticeTopBar(onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                ScoreHeader(home, big = true)
                Spacer(Modifier.height(16.dp))
                OpeningTrainingCard(openingHome, Modifier.fillMaxWidth().height(98.dp), onOpeningRoutes)
                Spacer(Modifier.height(12.dp))
                DailyCard(home, Modifier.fillMaxWidth().height(108.dp), onStart)
                Spacer(Modifier.height(12.dp))
                ReviewCard(home, Modifier.fillMaxWidth().height(108.dp), onStart)
                Spacer(Modifier.height(16.dp))
                Text(
                    "每天 10 题三个阶段混合；做错的题会按 1、3、7、21 天再回来。",
                    color = chessyPalette().textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        Spacer(Modifier.width(28.dp))
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
        ) {
            Sections(home, columns = 3, onStart)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PracticeTopBar(onBack: () -> Unit) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
        Spacer(Modifier.width(4.dp))
        Text("练习", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ScoreHeader(home: PracticeHome, big: Boolean = false) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column {
            Text("题目分", color = p.textTertiary, fontSize = 10.sp, letterSpacing = 0.6.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${home.rating}",
                    modifier = Modifier.testTag("practice_rating"),
                    color = p.textPrimary,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = if (big) 32.sp else 28.sp,
                    ),
                    maxLines = 1,
                )
                if (home.ratedCount < 20) {
                    Spacer(Modifier.width(8.dp))
                    Surface(color = p.accentSoft, shape = RoundedCornerShape(7.dp)) {
                        Text(
                            "定级中",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp).testTag("practice_provisional"),
                            color = p.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text("今天", color = p.textTertiary, fontSize = 10.sp, letterSpacing = 0.6.sp)
            Spacer(Modifier.height(3.dp))
            Text(
                "做对 ${home.solvedToday} · 做了 ${home.attemptedToday} 道",
                modifier = Modifier.testTag("practice_today"),
                color = p.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}

/** 首页练习卡片用的大入口卡：每日 10 题。 */
@Composable
private fun DailyCard(home: PracticeHome, modifier: Modifier, onStart: (PracticeMode) -> Unit) {
    val p = chessyPalette()
    val done = home.dailyTotal > 0 && home.dailyDone >= home.dailyTotal
    val fraction = if (home.dailyTotal > 0) home.dailyDone.toFloat() / home.dailyTotal else 0f
    Surface(
        color = p.raised,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 2.dp,
        modifier = modifier
            .border(1.dp, p.hairline, RoundedCornerShape(18.dp))
            .clickable { onStart(PracticeMode.Daily) }
            .testTag("practice_daily"),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("每日 10 题", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text("›", color = p.textTertiary, fontSize = 18.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${home.dailyDone} / ${home.dailyTotal}",
                modifier = Modifier.testTag("practice_daily_progress"),
                color = p.textPrimary,
                style = MonoNumberStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                if (done) "今天做完了" else "今天已做 ${home.dailyDone} 道",
                color = if (done) p.positive else p.textSecondary,
                fontSize = 11.sp,
                fontWeight = if (done) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            ThinBar(fraction, p.accent)
        }
    }
}

@Composable
private fun OpeningTrainingCard(home: OpeningDrillHome?, modifier: Modifier, onClick: () -> Unit) {
    val p = chessyPalette()
    val due = home?.dueCount ?: 0
    val trained = home?.trainedCount ?: 0
    Surface(
        color = p.raised,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 2.dp,
        modifier = modifier
            .border(1.dp, p.hairline, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("practice_opening_routes"),
    ) {
        Row(Modifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("路线训练", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        due > 0 -> "$due 条到期复习"
                        trained == 0 -> "从意大利开局开始"
                        else -> "已练 $trained 条"
                    },
                    color = if (due > 0) p.accent else p.textSecondary, fontSize = 12.sp,
                )
                Spacer(Modifier.height(3.dp))
                Text("先跟着箭头走一遍，再凭记忆走出来", color = p.textTertiary, fontSize = 10.sp)
            }
            Text("›", color = p.textTertiary, fontSize = 18.sp)
        }
    }
}

/** 错题本入口卡：到期数 / 总数。没到期时也能进，控制器会给 EMPTY。 */
@Composable
private fun ReviewCard(home: PracticeHome, modifier: Modifier, onStart: (PracticeMode) -> Unit) {
    val p = chessyPalette()
    Surface(
        color = p.raised,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 2.dp,
        modifier = modifier
            .border(1.dp, p.hairline, RoundedCornerShape(18.dp))
            .clickable { onStart(PracticeMode.Review) }
            .testTag("practice_review"),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("错题本", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text("›", color = p.textTertiary, fontSize = 18.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${home.dueReviews} / ${home.reviewTotal}",
                modifier = Modifier.testTag("practice_review_progress"),
                color = p.textPrimary,
                style = MonoNumberStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                if (home.dueReviews > 0) "${home.dueReviews} 道到期 · 共 ${home.reviewTotal} 道"
                else if (home.reviewTotal > 0) "现在没有到期的 · 共 ${home.reviewTotal} 道"
                else "还没有错题",
                color = if (home.dueReviews > 0) p.accent else p.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            ThinBar(
                fraction = if (home.reviewTotal > 0) home.dueReviews.toFloat() / home.reviewTotal else 0f,
                color = p.accent,
            )
        }
    }
}

@Composable
private fun Sections(home: PracticeHome, columns: Int, onStart: (PracticeMode) -> Unit) {
    val p = chessyPalette()
    if (home.loading && home.sections.isEmpty()) {
        Row(
            Modifier.fillMaxWidth().height(120.dp).testTag("practice_loading"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), color = p.accent, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("正在整理题目…", color = p.textSecondary, fontSize = 12.sp)
        }
        return
    }
    if (home.sections.isEmpty()) {
        Text("题库还没准备好。", color = p.textSecondary, fontSize = 12.sp)
        return
    }
    home.sections.forEachIndexed { index, section ->
        if (index > 0) Spacer(Modifier.height(16.dp))
        SectionBlock(section, columns, onStart)
    }
}

@Composable
private fun SectionBlock(section: PracticeSection, columns: Int, onStart: (PracticeMode) -> Unit) {
    val p = chessyPalette()
    val collapsible = section.phase == PuzzlePhase.OPENING && section.entries.size > OPENING_COLLAPSED
    var expanded by remember(section.phase) { mutableStateOf(false) }
    val shown = if (collapsible && !expanded) section.entries.take(OPENING_COLLAPSED) else section.entries

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(16.dp).clip(RoundedCornerShape(2.dp)).background(p.accent))
            Spacer(Modifier.width(8.dp))
            Text(section.title, color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("${section.entries.size} 类", color = p.textTertiary, fontSize = 10.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(section.subtitle, color = p.textSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            shown.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { entry ->
                        EntryCard(entry, Modifier.weight(1f), onStart)
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (collapsible) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (expanded) "收起" else "展开全部（${section.entries.size} 类）",
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .testTag("practice_expand_opening"),
                color = p.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun EntryCard(entry: PracticeEntry, modifier: Modifier, onStart: (PracticeMode) -> Unit) {
    val p = chessyPalette()
    val fraction = if (entry.total > 0) entry.solved.toFloat() / entry.total else 0f
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .height(72.dp)
            .border(1.dp, p.hairline, RoundedCornerShape(12.dp))
            .clickable { onStart(entry.mode) }
            .testTag("practice_entry_${entryKey(entry.mode)}"),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 11.dp, vertical = 8.dp)) {
            Text(
                entry.title,
                color = p.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                entry.subtitle ?: " ",
                color = p.textTertiary,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${entry.solved}/${entry.total}",
                    color = p.textSecondary,
                    style = MonoNumberStyle.copy(fontSize = 10.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) { ThinBar(fraction, p.accent, height = 3.dp) }
            }
        }
    }
}

@Composable
private fun ThinBar(fraction: Float, color: Color, height: Dp = 4.dp) {
    val p = chessyPalette()
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(2.dp))
            .background(p.hairline),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(color),
        )
    }
}

/** 分类格子的 testTag 后缀：分类用题库分类键，开局大类用第一个 OpeningTag。 */
internal fun entryKey(mode: PracticeMode): String = when (mode) {
    is PracticeMode.Category -> mode.key
    is PracticeMode.Opening -> mode.family
    PracticeMode.Daily -> "daily"
    PracticeMode.Review -> "review"
}
