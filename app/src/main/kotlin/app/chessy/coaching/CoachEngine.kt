package app.chessy.coaching

import app.chessy.engine.EngineHost
import app.chessy.sf.SfResult
import kotlinx.coroutines.flow.StateFlow

/**
 * Stockfish 分析的抽象（T-14）：包住 `EngineHub.stockfish()`，测试用假实现喂固定结果。
 * 实现方自己保证"新的 analyze 会停掉还在跑的旧分析"（StockfishEngine 内部已做）。
 */
interface Analyzer {
    suspend fun analyze(fen: String, nodes: Long, multiPv: Int): SfResult
}

/**
 * 教练控制器需要的全部引擎能力：
 * - [EngineHost]：Maia 预测（开局地图的走法概率）+ 生命周期；
 * - [Analyzer]：Stockfish 分析（局势条、判语、提示、为什么）；
 * - [thermalStatus]：PowerManager 温控等级（THERMAL_STATUS_*），用于给分析降档/停档；
 * - [inForeground]：App 是否在前台——EngineHub 在 onAppBackground/onAppForeground 里更新，
 *   教练据此取消在跑的分析和讲解（EngineHub 同时会关掉 Stockfish 进程）。
 *
 * 生产实现是 EngineHub；单元测试用一个同时实现这些能力的假引擎。
 */
interface CoachEngine : EngineHost, Analyzer {
    val thermalStatus: StateFlow<Int>
    val inForeground: StateFlow<Boolean>

    /**
     * 练习页在用 Stockfish 判题时为 true：教练暂停后台分析，免得两边互相抢占
     * （StockfishEngine 新的 analyze 会取消旧的）。默认永远 false。
     */
    val coachPaused: StateFlow<Boolean> get() = NEVER_PAUSED
}

private val NEVER_PAUSED: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
