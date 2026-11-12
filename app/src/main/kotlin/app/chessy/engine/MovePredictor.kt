package app.chessy.engine

import app.chessy.maia.MaiaResult

/**
 * 走法预测（Maia）。生产实现是 [EngineHub]；单元测试用假实现喂固定分布。
 *
 * @param history 从旧到新的 FEN 列表，最后一个是当前局面（同 MaiaEngine.predict）
 * @param legalMoves 当前局面全部合法着法（UCI）
 * @param selfElo 轮走方的等级分
 * @param oppoElo 对手的等级分
 */
interface MovePredictor {
    suspend fun predict(
        history: List<String>,
        legalMoves: List<String>,
        selfElo: Int,
        oppoElo: Int,
    ): MaiaResult
}

/**
 * 引擎的生命周期入口：后台预加载、等待就绪、前后台释放。
 * 控制器只依赖这个接口，方便测试；生产实现是 [EngineHub]。
 */
interface EngineHost : MovePredictor {
    /** 引擎此刻是否可用（同步判断；不可用且轮到电脑时 UI 显示 LOADING）。 */
    val isReady: Boolean

    /** 后台预加载模型，幂等；已加载或正在加载时什么都不做。 */
    fun preload()

    /** 挂起直到引擎可用；加载失败返回 false（调用方决定何时重试）。 */
    suspend fun awaitReady(): Boolean

    /** App 进后台：安排延迟释放 Maia、立即停 Stockfish（若已启动）。 */
    fun onAppBackground()

    /** App 回前台：取消还没执行的释放。 */
    fun onAppForeground()
}
