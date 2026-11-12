package app.chessy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.chessy.ui.ChessyUi
import app.chessy.ui.settings.SettingsRepository

/**
 * 单 Activity 入口。折叠 / 展开（configChanges）不重建 Activity，对局和内部状态都保留。
 * 状态栏图标颜色由 ChessyUi 按主题设置；内容自己处理系统栏 insets。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val controller = AppGraph.gameController(applicationContext)
        val settings = SettingsRepository(applicationContext)
        setContent {
            ChessyUi(controller = controller, settings = settings)
        }
    }
}
