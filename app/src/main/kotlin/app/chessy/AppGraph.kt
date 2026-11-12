package app.chessy

import android.content.Context
import app.chessy.data.ChessyDatabase
import app.chessy.data.RoomGameStore
import app.chessy.engine.EngineHub
import app.chessy.game.GameController
import app.chessy.game.RealGameController

/**
 * 简单的依赖装配（不用 DI 框架）。界面只通过这里拿 GameController。
 * 返回真实控制器单例（用 applicationContext）；FakeGameController 留着给界面测试和预览用。
 */
object AppGraph {
    @Volatile private var controller: GameController? = null

    fun gameController(context: Context): GameController {
        controller?.let { return it }
        return synchronized(this) {
            controller ?: run {
                val app = context.applicationContext
                val engine = EngineHub(app)
                val store = RoomGameStore(ChessyDatabase.get(app))
                RealGameController(engine, store)
            }.also { controller = it }
        }
    }
}
