package app.chessy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chessy.AppGraph
import app.chessy.BuildConfig
import app.chessy.update.AppUpdater
import app.chessy.ui.common.PillButton
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.chessy.ui.ContentMaxWidth
import app.chessy.ui.common.ChessyIconButton
import app.chessy.ui.common.HairlineDivider
import app.chessy.ui.common.SectionLabel
import app.chessy.ui.common.SegmentedChoice
import app.chessy.ui.common.SettingRow
import app.chessy.ui.theme.MonoNumberStyle
import app.chessy.ui.theme.chessyPalette

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val p = chessyPalette()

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
            Text("设置", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }

        Column(
            Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            SectionLabel("声音与触感")
            Spacer(Modifier.height(8.dp))
            SettingsGroup {
                SettingRow("音效", subtitle = "走子、吃子、将军、终局", modifier = Modifier.fillMaxWidth()) {
                    Toggle(settings.sound, viewModel::setSound)
                }
                HairlineDivider(Modifier.padding(horizontal = 16.dp))
                SettingRow("触感", subtitle = "拿子、落子、非法着法的轻震动", modifier = Modifier.fillMaxWidth()) {
                    Toggle(settings.haptics, viewModel::setHaptics)
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("棋盘")
            Spacer(Modifier.height(8.dp))
            SettingsGroup {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text("棋盘皮肤", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    SegmentedChoice(
                        options = listOf(
                            SkinMode.SYSTEM to "跟随系统",
                            SkinMode.WOOD to "木质",
                            SkinMode.DARK to "暗色",
                        ),
                        selected = settings.skin,
                        onSelect = viewModel::setSkin,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when (settings.skin) {
                            SkinMode.SYSTEM -> "亮色用木质棋盘，暗色用哑光暗色棋盘。"
                            SkinMode.WOOD -> "始终使用暖色木质棋盘。"
                            SkinMode.DARK -> "始终使用深色近黑的哑光棋盘。"
                        },
                        color = p.textTertiary,
                        fontSize = 11.sp,
                    )
                }
                HairlineDivider(Modifier.padding(horizontal = 16.dp))
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("board_style")) {
                    Text("棋盘样式", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    SegmentedChoice(
                        options = listOf(
                            BoardStyle.THREE_D to "立体",
                            BoardStyle.FLAT to "平面",
                        ),
                        selected = settings.boardStyle,
                        onSelect = viewModel::setBoardStyle,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when (settings.boardStyle) {
                            BoardStyle.THREE_D -> "3D 渲染的木质棋子，斜着看棋盘，像真棋摆在桌上。"
                            BoardStyle.FLAT -> "俯视的平面棋盘和 2D 棋子，看得最清楚。"
                        },
                        color = p.textTertiary,
                        fontSize = 11.sp,
                    )
                }
                HairlineDivider(Modifier.padding(horizontal = 16.dp))
                SettingRow("显示坐标", subtitle = "棋盘边缘标出 a～h、1～8") {
                    Toggle(settings.showCoordinates, viewModel::setShowCoordinates)
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("教练")
            Spacer(Modifier.height(8.dp))
            SettingsGroup {
                SettingRow("显示评估数字", subtitle = "局势条旁显示 +1.3 这样的数字") {
                    Toggle(settings.showEvalNumbers, viewModel::setShowEvalNumbers)
                }
                HairlineDivider(Modifier.padding(horizontal = 16.dp))
                SettingRow("联网讲解（DeepSeek）", subtitle = "关掉后“为什么？”只用离线讲解") {
                    Toggle(settings.allowOnlineExplain, viewModel::setAllowOnlineExplain)
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("更新")
            Spacer(Modifier.height(8.dp))
            SettingsGroup { UpdateSection() }

            Spacer(Modifier.height(26.dp))
            SectionLabel("关于")
            Spacer(Modifier.height(8.dp))
            SettingsGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Chessy", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            color = p.textSecondary,
                            style = MonoNumberStyle,
                        )
                    }
                    Text(
                        "开源许可：本 App 以 AGPL-3.0 发布，包含 Stockfish、Maia-3 等，详见 THIRD_PARTY_LICENSES。",
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    Text(
                        "用 Maia-3 预测真人风格着法，Stockfish 做教练。全部离线运行。",
                        color = p.textTertiary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun UpdateSection() {
    val p = chessyPalette()
    val updater = AppGraph.updater(LocalContext.current)
    val state by updater.state.collectAsStateWithLifecycle()
    val busy = state is AppUpdater.State.Checking || state is AppUpdater.State.Downloading ||
        state is AppUpdater.State.Installing
    Column(Modifier.padding(16.dp).testTag("update_section"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("在线更新", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    updateStatusText(state, updater.configured),
                    color = if (state is AppUpdater.State.Failed) p.danger else p.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.testTag("update_status"),
                )
            }
            Spacer(Modifier.width(12.dp))
            val available = state as? AppUpdater.State.Available
            PillButton(
                text = if (available != null) "更新" else "检查更新",
                onClick = { if (available != null) updater.download() else updater.check() },
                enabled = updater.configured && !busy,
                primary = available != null,
                height = 36.dp,
                modifier = Modifier.testTag("update_button"),
            )
        }
        when (val s = state) {
            is AppUpdater.State.Downloading -> LinearProgressIndicator(
                progress = { if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
                color = p.accent,
                trackColor = p.sunken,
            )
            is AppUpdater.State.Available -> if (s.manifest.notes.isNotBlank()) {
                Text(s.manifest.notes, color = p.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            }
            else -> {}
        }
    }
}

private fun updateStatusText(state: AppUpdater.State, configured: Boolean): String = if (!configured) {
    "这个安装包没有配置更新地址"
} else when (state) {
    AppUpdater.State.Idle -> "当前 ${BuildConfig.VERSION_NAME}"
    AppUpdater.State.Checking -> "正在检查……"
    AppUpdater.State.UpToDate -> "已是最新版本 ${BuildConfig.VERSION_NAME}"
    is AppUpdater.State.Available ->
        "有新版本 ${state.manifest.version}，" + (if (state.delta) "增量更新 " else "完整安装包 ") + mb(state.downloadBytes)
    is AppUpdater.State.Downloading ->
        (if (state.delta) "下载增量包 " else "下载安装包 ") + "${mb(state.done)} / ${mb(state.total)}"
    AppUpdater.State.Installing -> "已交给系统安装，按提示确认即可"
    is AppUpdater.State.Failed -> state.message
}

private fun mb(bytes: Long): String =
    if (bytes < 10L * 1048576) "%.1f MB".format(maxOf(bytes, 104858L) / 1048576.0) else "%.0f MB".format(bytes / 1048576.0)

@Composable
private fun SettingsGroup(content: @Composable () -> Unit) {
    val p = chessyPalette()
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, p.hairline, RoundedCornerShape(18.dp)),
    ) {
        Column { content() }
    }
}

@Composable
private fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = chessyPalette()
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = p.onAccent,
            checkedTrackColor = p.accent,
            uncheckedThumbColor = p.textTertiary,
            uncheckedTrackColor = p.sunken,
            uncheckedBorderColor = p.hairline,
        ),
    )
}
