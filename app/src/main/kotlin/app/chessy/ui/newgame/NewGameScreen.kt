package app.chessy.ui.newgame

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.game.AssistLevel
import app.chessy.game.SideChoice
import app.chessy.game.eloLevelName
import app.chessy.ui.ContentMaxWidth
import app.chessy.ui.LocalAppSettings
import app.chessy.ui.LocalSounds
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.HairlineDivider
import app.chessy.ui.common.PillButton
import app.chessy.ui.common.SectionLabel
import app.chessy.ui.common.SegmentedChoice
import app.chessy.ui.game.EloLevels
import app.chessy.ui.game.eloDescription
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette
import kotlin.math.roundToInt

/** 宽屏两栏布局的内容宽度上限（内屏 860dp，左右各留 20dp）。 */
private val WideContentMaxWidth = 820.dp

/**
 * 新对局页。宽屏（≥ 600dp）两栏：左 = 对手难度 + 自适应，右 = 执子 + 辅助；
 * 紧凑（外屏）单栏：辅助档位用三段选择 + 当前项一行说明，保证首屏看到全部选项。
 */
@Composable
fun NewGameScreen(
    viewModel: NewGameViewModel,
    onBack: () -> Unit,
    onStarted: () -> Unit,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val p = chessyPalette()
    val settings = LocalAppSettings.current
    val sounds = LocalSounds.current

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .background(p.background),
    ) {
        val wide = maxWidth >= 600.dp
        val contentMax = if (wide) WideContentMaxWidth else ContentMaxWidth

        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier
                    .widthIn(max = contentMax)
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
                Text("新对局", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }

            if (wide) {
                WideOptions(
                    ui = ui,
                    viewModel = viewModel,
                    contentMax = contentMax,
                    modifier = Modifier.weight(1f),
                )
            } else {
                CompactOptions(
                    ui = ui,
                    viewModel = viewModel,
                    contentMax = contentMax,
                    modifier = Modifier.weight(1f),
                )
            }

            StartBar(
                contentMax = contentMax,
                onStart = {
                    if (settings.sound) sounds?.play("game_start")
                    viewModel.start(onStarted)
                },
            )
        }
    }
}

/** 宽屏：左栏难度 + 自适应，右栏执子 + 辅助（三行带说明），开始按钮在底部横跨两栏。 */
@Composable
private fun WideOptions(
    ui: NewGameViewModel.Ui,
    viewModel: NewGameViewModel,
    contentMax: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .widthIn(max = contentMax)
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionLabel("对手难度")
            Spacer(Modifier.height(8.dp))
            if (ui.adaptive) {
                AdaptivePanel(elo = viewModel.adaptiveElo(), games = ui.rating.games)
            } else {
                LevelPanel(
                    elo = ui.elo,
                    onEloChange = viewModel::setElo,
                    onEloChangeFinished = viewModel::persistElo,
                )
            }
            Spacer(Modifier.height(8.dp))
            AdaptiveSwitch(enabled = ui.adaptive, onToggle = viewModel::setAdaptive)
            Spacer(Modifier.height(8.dp))
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionLabel("你执哪一方")
            Spacer(Modifier.height(8.dp))
            SideChoiceRow(selected = ui.side, onSelect = viewModel::setSide)
            Spacer(Modifier.height(20.dp))
            SectionLabel("辅助档位")
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistLevel.entries.forEach { level ->
                    AssistRow(
                        level = level,
                        selected = ui.assist == level,
                        onClick = { viewModel.setAssist(level) },
                        height = 56.dp,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "教练功能下个版本开放",
                color = chessyPalette().textTertiary,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
        }
    }
}

/** 紧凑：单栏，辅助档位改三段选择，只显示当前项的一行说明。 */
@Composable
private fun CompactOptions(
    ui: NewGameViewModel.Ui,
    viewModel: NewGameViewModel,
    contentMax: Dp,
    modifier: Modifier = Modifier,
) {
    val p = chessyPalette()
    Column(
        modifier
            .widthIn(max = contentMax)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        SectionLabel("对手难度")
        Spacer(Modifier.height(8.dp))
        if (ui.adaptive) {
            AdaptivePanel(elo = viewModel.adaptiveElo(), games = ui.rating.games)
        } else {
            LevelPanel(
                elo = ui.elo,
                onEloChange = viewModel::setElo,
                onEloChangeFinished = viewModel::persistElo,
            )
        }
        Spacer(Modifier.height(8.dp))
        AdaptiveSwitch(enabled = ui.adaptive, onToggle = viewModel::setAdaptive)

        Spacer(Modifier.height(16.dp))
        SectionLabel("你执哪一方")
        Spacer(Modifier.height(8.dp))
        SideChoiceRow(selected = ui.side, onSelect = viewModel::setSide)

        Spacer(Modifier.height(16.dp))
        SectionLabel("辅助档位")
        Spacer(Modifier.height(8.dp))
        SegmentedChoice(
            options = AssistLevel.entries.map { it to assistTitle(it) },
            selected = ui.assist,
            onSelect = viewModel::setAssist,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            assistDescription(ui.assist),
            color = p.textSecondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "教练功能下个版本开放",
            color = p.textTertiary,
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SideChoiceRow(selected: SideChoice, onSelect: (SideChoice) -> Unit) {
    SegmentedChoice(
        options = listOf(
            SideChoice.WHITE to "执白",
            SideChoice.BLACK to "执黑",
            SideChoice.RANDOM to "随机",
        ),
        selected = selected,
        onSelect = onSelect,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun StartBar(contentMax: Dp, onStart: () -> Unit) {
    val p = chessyPalette()
    Column(
        Modifier
            .widthIn(max = contentMax)
            .fillMaxWidth()
            .background(p.background),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, p.background))),
        )
        HairlineDivider()
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            PillButton(
                text = "开始",
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().testTag("new_game_start"),
                primary = true,
                height = 50.dp,
                fontSize = 16.sp,
            )
        }
    }
}

@Composable
private fun LevelPanel(elo: Int, onEloChange: (Int) -> Unit, onEloChangeFinished: () -> Unit) {
    val p = chessyPalette()
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, p.hairline, RoundedCornerShape(18.dp)),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "$elo",
                    color = p.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    style = MonoNumberStyle.copy(fontSize = 30.sp, lineHeight = 34.sp),
                )
                Text(
                    " 分 · ${eloLevelName(elo)}",
                    color = p.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    eloDescription(elo),
                    color = p.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 5.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            TierRow(elo = elo, onSelect = onEloChange)
            Spacer(Modifier.height(2.dp))
            LevelSlider(elo, onValueChange = onEloChange, onValueChangeFinished = onEloChangeFinished)
        }
    }
}

/** 一排 8 个难度档位；点一下跳分数，高亮跟着当前分数走。 */
@Composable
private fun TierRow(elo: Int, onSelect: (Int) -> Unit) {
    val p = chessyPalette()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        EloLevels.forEach { level ->
            val active = level == elo
            Box(
                Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) p.accent else p.sunken)
                    .clickable { onSelect(level) }
                    .testTag("tier_$level"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    eloLevelName(level),
                    color = if (active) p.onAccent else p.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LevelSlider(elo: Int, onValueChange: (Int) -> Unit, onValueChangeFinished: () -> Unit) {
    val p = chessyPalette()
    val interaction = remember { MutableInteractionSource() }
    Column {
        Slider(
            value = elo.toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 800f..2200f,
            interactionSource = interaction,
            colors = SliderDefaults.colors(
                thumbColor = p.accent,
                activeTrackColor = p.accent,
                inactiveTrackColor = p.sunken,
            ),
            thumb = {
                SliderDefaults.Thumb(
                    interactionSource = interaction,
                    colors = SliderDefaults.colors(thumbColor = p.accent),
                    enabled = true,
                    thumbSize = DpSize(20.dp, 20.dp),
                )
            },
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state,
                    modifier = Modifier.height(6.dp),
                    colors = SliderDefaults.colors(
                        activeTrackColor = p.accent,
                        inactiveTrackColor = p.sunken,
                    ),
                    enabled = true,
                )
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("800", color = p.textTertiary, style = MonoNumberStyle)
            Text("2200", color = p.textTertiary, style = MonoNumberStyle)
        }
    }
}

@Composable
private fun AdaptivePanel(elo: Int, games: Int) {
    val p = chessyPalette()
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, p.hairline, RoundedCornerShape(18.dp)),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                "根据你的战绩自动调整，对手约 $elo 分 · ${eloLevelName(elo)}",
                color = p.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (games == 0) "还没有计分的对局，先从 800 分起步。"
                else "已经下了 $games 局，赢强手会涨得更多。",
                color = p.textSecondary,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun AdaptiveSwitch(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val p = chessyPalette()
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, p.hairline, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .clickable { onToggle(!enabled) },
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("自适应难度", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("对手分跟着你的水平走", color = p.textTertiary, fontSize = 11.sp)
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = p.onAccent,
                    checkedTrackColor = p.accent,
                    uncheckedThumbColor = p.textTertiary,
                    uncheckedTrackColor = p.sunken,
                    uncheckedBorderColor = p.hairline,
                ),
            )
        }
    }
}

private fun assistTitle(level: AssistLevel): String = when (level) {
    AssistLevel.FULL -> "全辅助"
    AssistLevel.MODERATE -> "适度"
    AssistLevel.OFF -> "关闭"
}

private fun assistDescription(level: AssistLevel): String = when (level) {
    AssistLevel.FULL -> "开局讲解、威胁提示、三级提示全开"
    AssistLevel.MODERATE -> "只在你要的时候提示"
    AssistLevel.OFF -> "纯对弈，不开教练"
}

@Composable
private fun AssistRow(level: AssistLevel, selected: Boolean, onClick: () -> Unit, height: Dp = 52.dp) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(if (selected) p.accentSoft else p.surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) p.accent else p.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) p.accent else p.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(assistTitle(level), color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(assistDescription(level), color = p.textSecondary, fontSize = 11.sp, maxLines = 1)
        }
    }
}
