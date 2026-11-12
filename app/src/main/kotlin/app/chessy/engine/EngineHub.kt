package app.chessy.engine

import android.content.Context
import android.os.PowerManager
import app.chessy.maia.MaiaEngine
import app.chessy.maia.MaiaResult
import app.chessy.sf.StockfishEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 引擎总管（PLAN 9）：
 * - 持有一个 [MaiaEngine]，新对局 / 恢复对局时 [preload] 后台预加载；
 * - [onAppBackground] 60 秒后释放 Maia，60 秒内回前台由 [onAppForeground] 取消；
 * - Stockfish 懒加载：第一次调 [stockfish] 才启动，进后台立即停；
 * - 温控状态经 [thermalStatus] 上报（M2 教练层用，M1 只负责正确上报）。
 *
 * Maia 结果缓存直接用 MaiaEngine 内置的（history、selfElo、oppoElo）LRU，这里不再叠一层。
 */
class EngineHub(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val releaseDelayMs: Long = RELEASE_DELAY_MS,
) : EngineHost {

    private val appContext = context.applicationContext
    private val maia = MaiaEngine(appContext)

    private val sfMutex = Mutex()
    private var sf: StockfishEngine? = null

    private var loadJob: Job? = null
    private var releaseJob: Job? = null

    private val _thermalStatus = MutableStateFlow(PowerManager.THERMAL_STATUS_NONE)

    /** PowerManager 的温控等级（THERMAL_STATUS_*），M2 用它给 Stockfish 限额降档。 */
    val thermalStatus: StateFlow<Int> = _thermalStatus

    init {
        val pm = appContext.getSystemService(PowerManager::class.java)
        _thermalStatus.value = pm.currentThermalStatus
        pm.addThermalStatusListener(appContext.mainExecutor) { _thermalStatus.value = it }
    }

    override val isReady: Boolean get() = maia.isLoaded

    override fun preload() {
        if (maia.isLoaded) return
        if (loadJob?.isActive == true) return
        loadJob = scope.launch(Dispatchers.IO) { maia.load() }
    }

    override suspend fun awaitReady(): Boolean {
        preload()
        loadJob?.join()
        return maia.isLoaded
    }

    override suspend fun predict(
        history: List<String>,
        legalMoves: List<String>,
        selfElo: Int,
        oppoElo: Int,
    ): MaiaResult = maia.predict(history, legalMoves, selfElo, oppoElo)

    /** Stockfish 懒加载入口：第一次调用才启动进程。M1 没人调，给 M2 教练层留的。 */
    suspend fun stockfish(): StockfishEngine = sfMutex.withLock {
        val engine = sf ?: StockfishEngine(appContext).also { sf = it }
        engine.start()   // 幂等：已启动时直接返回
        engine
    }

    override fun onAppBackground() {
        releaseJob?.cancel()
        releaseJob = scope.launch(Dispatchers.IO) {
            delay(releaseDelayMs)
            maia.close()
        }
        // Stockfish 一进后台立即停（PLAN 9：严禁后台分析）
        val engine = sf
        sf = null
        if (engine != null) scope.launch(Dispatchers.IO) { engine.close() }
    }

    override fun onAppForeground() {
        releaseJob?.cancel()
        releaseJob = null
    }

    companion object {
        const val RELEASE_DELAY_MS = 60_000L
    }
}
