package app.chessy.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import app.chessy.ui.board.BoardSkin
import app.chessy.ui.settings.AppSettings
import app.chessy.ui.sound.GameSounds

/** 全局设置（音效、触感、皮肤、坐标）由根组件提供，各页面只读。 */
val LocalAppSettings = staticCompositionLocalOf { AppSettings() }

/** 当前主题对应的棋盘皮肤。 */
val LocalBoardSkin = staticCompositionLocalOf { BoardSkin.WOOD }

/** 进程内唯一的音效播放器，根组件创建、各页面只调用。 */
val LocalSounds = staticCompositionLocalOf<GameSounds?> { null }

/** 宽屏（内屏）上表单类页面的最大内容宽度，避免卡片被拉满 860dp。 */
val ContentMaxWidth = 640.dp
