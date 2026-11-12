package app.chessy

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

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
    }
}
