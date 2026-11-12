package app.chessy

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.chessy.ui.board.BoardSkin
import app.chessy.ui.board.preloadSkinMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application 入口。对局逻辑任务在这里做启动时的后台预热（例如加载 Maia）。
 * App 进后台 / 回前台经 ProcessLifecycleOwner 统一转给对局控制器（界面不直接调）。
 */
class ChessyApp : Application() {

    private val foregroundObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            AppGraph.gameController(this@ChessyApp).onAppForeground()
        }

        override fun onStop(owner: LifecycleOwner) {
            AppGraph.gameController(this@ChessyApp).onAppBackground()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(foregroundObserver)
        AppGraph.updater(this).check(quiet = true)
        // 启动时先把两套皮肤的棋盘几何（棋子头顶高度）量好，打开对局页时棋盘第一帧就是最终尺寸，不会跳。
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            BoardSkin.entries.forEach { skin ->
                runCatching { preloadSkinMetrics(this@ChessyApp, skin) }
            }
        }
    }
}
