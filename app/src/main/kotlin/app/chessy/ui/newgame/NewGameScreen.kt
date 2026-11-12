package app.chessy.ui.newgame

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.game.AssistLevel
import app.chessy.game.SideChoice
import app.chessy.game.eloLevelName
import app.chessy.ui.ContentMaxWidth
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

@Composable
fun NewGameScreen(
    viewModel: NewGameViewModel,
    onBack: () -> Unit,
    onStarted: () -> Unit,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val p = chessyPalette()
    val settings = app.chessy.ui.LocalAppSettings.current
    val sounds = app.chessy.ui.LocalSounds.current

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .background(p.background),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().height(52.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChessyIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack)
            Text("新对局", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }

        Column(
            Modifier
                .weight(1f)
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            // 难度 / 分数
            SectionLabel("对手难度")
            Spacer(Modifier.height(10.dp))
            if (ui.adaptive) {
                AdaptivePanel(elo = viewModel.adaptiveElo(), games = ui.rating.games)
            } else {
                LevelPanel(
                    elo = ui.elo,
                    onEloChange = viewModel::setElo,
                    onEloChangeFinished = viewModel::persistElo,
                )
            }
            Spacer(Modifier.height(10.dp))
            AdaptiveSwitch(enabled = ui.adaptive, onToggle = viewModel::setAdaptive)
            Spacer(Modifier.height(26.dp))

            // 执子
            SectionLabel("你执哪一方")
            Spacer(Modifier.height(10.dp))
            SegmentedChoice(
                options = listOf(
                    SideChoice.WHITE to "执白",
                    SideChoice.BLACK to "执黑",
                    SideChoice.RANDOM to "随机",
                ),
                selected = ui.side,
                onSelect = viewModel::setSide,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(26.dp))

            // 辅助档位
            SectionLabel("辅助档位")
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistLevel.entries.forEach { level ->
                    AssistRow(
                        level = level,
                        selected = ui.assist == level,
                        onClick = { viewModel.setAssist(level) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "教练讲解、威胁提示和三级提示下个版本开放，现在先按这个档位记下来。",
                color = p.textTertiary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(20.dp))
        }

        Column(
            Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .background(p.background),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, p.background),
                        ),
                    ),
            )
            HairlineDivider()
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                PillButton(
                    text = "开始",
                    onClick = {
                        if (settings.sound) sounds?.play("game_start")
                        viewModel.start(onStarted)
                    },
                    modifier = Modifier.fillMaxWidth().testTag("new_game_start"),
                    primary = true,
                    height = 52.dp,
                    fontSize = 16.sp,
                )
            }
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
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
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
            Spacer(Modifier.height(10.dp))
            TierRow(elo = elo, onSelect = onEloChange)
            Spacer(Modifier.height(6.dp))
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
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(
                "根据你的战绩自动调整，对手约 $elo 分 · ${eloLevelName(elo)}",
                color = p.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(6.dp))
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
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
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

@Composable
private fun AssistRow(level: AssistLevel, selected: Boolean, onClick: () -> Unit) {
    val p = chessyPalette()
    val shape = RoundedCornerShape(14.dp)
    val title = when (level) {
        AssistLevel.FULL -> "全辅助"
        AssistLevel.MODERATE -> "适度"
        AssistLevel.OFF -> "关闭"
    }
    val description = when (level) {
        AssistLevel.FULL -> "开局讲解、威胁提示、三级提示都开着"
        AssistLevel.MODERATE -> "只在你要的时候提示"
        AssistLevel.OFF -> "纯对弈，不开教练"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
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
            Text(title, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(description, color = p.textSecondary, fontSize = 11.sp, maxLines = 1)
        }
    }
}
