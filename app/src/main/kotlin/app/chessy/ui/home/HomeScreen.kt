package app.chessy.ui.home

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.AppGraph
import app.chessy.update.AppUpdater
import app.chessy.core.Color
import app.chessy.game.SavedGameSummary
import app.chessy.ui.ContentMaxWidth
import app.chessy.ui.LocalBoardSkin
import app.chessy.ui.board.ChessBoard
import app.chessy.ui.common.PillButton
import app.chessy.ui.common.PlayerAvatar
import app.chessy.ui.theme.chessyPalette
import app.chessy.ui.theme.MonoNumberStyle

/** 首页展示用的小棋盘：意大利开局 4.c3 之后的固定局面，不可交互。 */
private const val DECORATION_FEN =
    "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/2P2N2/PP1P1PPP/RNBQK2R w KQkq - 0 5"

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenGame: () -> Unit,
    onNewGame: () -> Unit,
    onSettings: () -> Unit,
    onPractice: () -> Unit = {},
    /** 错题本里现在到期的题数；> 0 时练习卡片上写"错题 N 道到期"。 */
    dueReviews: Int = 0,
    /** 回到首页时重新统计一次练习数据（分数、到期错题）。 */
    onRefreshPractice: () -> Unit = {},
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        onRefreshPractice()
    }

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier
                .weight(1f)
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            HomHeader()
            Spacer(Modifier.height(22.dp))
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val summary = ui.summary
                if (summary != null) {
                    ContinueCard(
                        summary = summary,
                        busy = ui.resuming,
                        onClick = {
                            viewModel.continueGame(summary) {
                                onOpenGame()
                            }
                        },
                    )
                } else if (!ui.loading) {
                    EmptyCard()
                }
                PillButton(
                    text = "新对局",
                    onClick = onNewGame,
                    modifier = Modifier.fillMaxWidth().testTag("home_new_game"),
                    primary = true,
                    height = 50.dp,
                    fontSize = 15.sp,
                    leadingIcon = Icons.Filled.PlayArrow,
                )
                PracticeCard(dueReviews = dueReviews, onClick = onPractice)
            }
        }
        SettingsEntry(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(), onSettings)
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun HomHeader() {
    val p = chessyPalette()
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Chessy",
                color = p.textPrimary,
                style = androidx.compose.material3.MaterialTheme.typography.headlineLarge,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "和像真人的电脑下一局",
                color = p.textSecondary,
                fontSize = 13.sp,
            )
        }
        MiniBoard()
    }
}

/** 小棋盘装饰：深色木框里放一个固定局面。 */
@Composable
private fun MiniBoard() {
    val p = chessyPalette()
    Surface(
        color = p.frame,
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 3.dp,
        // 45° 棋盘横长，装饰框也跟着扁一点。
        modifier = Modifier.size(122.dp, 104.dp),
    ) {
        ChessBoard(
            fen = DECORATION_FEN,
            modifier = Modifier.padding(5.dp).fillMaxSize(),
            skin = LocalBoardSkin.current,
            showCoordinates = false,
            legalMoves = emptyMap(),
        )
    }
}

@Composable
private fun ContinueCard(summary: SavedGameSummary, busy: Boolean, onClick: () -> Unit) {
    val p = chessyPalette()
    Surface(
        color = p.raised,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, p.hairline, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .testTag("home_continue"),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayerAvatar(summary.opponent.name, size = 46.dp, fontSize = 20.sp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        summary.opponent.name,
                        color = p.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        summary.opponent.subtitle,
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
                SideChip(summary.humanColor)
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${summary.moveCount} 步 · ${timeAgo(summary.updatedAtMillis)}",
                    color = p.textTertiary,
                    style = MonoNumberStyle.copy(fontSize = 12.sp),
                )
                Spacer(Modifier.weight(1f))
                PillButton(
                    text = if (busy) "载入中…" else "继续对局",
                    onClick = onClick,
                    enabled = !busy,
                    primary = true,
                    height = 38.dp,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun SideChip(color: Color) {
    val p = chessyPalette()
    Surface(color = p.accentSoft, shape = RoundedCornerShape(8.dp)) {
        Text(
            if (color == Color.WHITE) "你执白" else "你执黑",
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            color = p.accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 练习入口：和"继续对局""新对局"同级，放在新对局下面；有到期错题时提示几道。 */
@Composable
private fun PracticeCard(dueReviews: Int, onClick: () -> Unit) {
    val p = chessyPalette()
    Surface(
        color = p.raised,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, p.hairline, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .testTag("home_practice"),
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = p.accent,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("练习", color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text("开局 · 中局 · 残局做题", color = p.textSecondary, fontSize = 12.sp)
            }
            if (dueReviews > 0) {
                Surface(color = p.dangerSoft, shape = RoundedCornerShape(8.dp)) {
                    Text(
                        "错题 $dueReviews 道到期",
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp).testTag("home_practice_due"),
                        color = p.danger,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Text("›", color = p.textTertiary, fontSize = 20.sp)
        }
    }
}

@Composable
private fun EmptyCard() {    val p = chessyPalette()
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, p.hairline, RoundedCornerShape(22.dp)),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("还没有对局", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "选一个对手，从第一局开始。电脑会像真人一样想棋，也会犯真人会犯的错。",
                color = p.textSecondary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun SettingsEntry(modifier: Modifier = Modifier, onSettings: () -> Unit) {
    val p = chessyPalette()
    Row(
        modifier
            .height(48.dp)
            .padding(horizontal = 24.dp)
            .clickable(onClick = onSettings)
            .testTag("home_settings"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Settings, contentDescription = null, Modifier.size(19.dp), tint = p.textSecondary)
        Spacer(Modifier.width(10.dp))
        Text("设置", color = p.textSecondary, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        val update by AppGraph.updater(LocalContext.current).state.collectAsStateWithLifecycle()
        (update as? AppUpdater.State.Available)?.let {
            Text(
                "有新版本 ${it.manifest.version}",
                color = p.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(end = 6.dp).testTag("home_update_badge"),
            )
        }
        Text("›", color = p.textTertiary, fontSize = 18.sp)
    }
}

/** "刚刚 / 12 分钟前 / 3 小时前 / 2 天前"。 */
private fun timeAgo(millis: Long): String {
    val delta = System.currentTimeMillis() - millis
    if (delta < 0) return "刚刚"
    val minutes = delta / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        minutes < 60 * 24 -> "${minutes / 60} 小时前"
        else -> "${minutes / (60 * 24)} 天前"
    }
}
