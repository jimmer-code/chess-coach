package app.chessy

import android.content.Context
import app.chessy.game.FakeGameController
import app.chessy.game.GameController

/**
 * 简单的依赖装配（不用 DI 框架）。界面只通过这里拿 GameController。
 * 现在返回 FakeGameController；对局逻辑任务（T-7）把它换成真实实现，签名不变。
 */
object AppGraph {
    @Volatile private var controller: GameController? = null

    fun gameController(context: Context): GameController {
        controller?.let { return it }
        return synchronized(this) {
            controller ?: FakeGameController().also { controller = it }
        }
    }
}
