package app.chessy.maia

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import kotlin.math.exp

data class MaiaMove(val uci: String, val prob: Float)

data class MaiaResult(
    val moves: List<MaiaMove>,   // 只含合法着法，按概率降序，概率和为 1（在合法着法上做 softmax / 归一化）
    val win: Float, val draw: Float, val loss: Float,   // 轮走方视角
)

/** policy / value 原始输出 → 业务结果。纯函数，方便 JVM 单元测试复用。 */
internal object MaiaDecoder {

    /** 在合法着法集合上做 softmax，返回按概率降序的着法概率表。 */
    fun decodePolicy(logitsMove: FloatArray, legalMoves: List<String>, whiteToMove: Boolean): List<MaiaMove> {
        val scored = DoubleArray(legalMoves.size)
        var max = Double.NEGATIVE_INFINITY
        for (i in legalMoves.indices) {
            val logit = logitsMove[MaiaEncoder.moveIndex(legalMoves[i], whiteToMove)].toDouble()
            scored[i] = logit
            if (logit > max) max = logit
        }
        var sum = 0.0
        for (i in scored.indices) {
            scored[i] = exp(scored[i] - max)
            sum += scored[i]
        }
        val out = ArrayList<MaiaMove>(legalMoves.size)
        for (i in legalMoves.indices) out += MaiaMove(legalMoves[i], (scored[i] / sum).toFloat())
        out.sortByDescending { it.prob }
        return out
    }

    /** value 输出顺序是 [loss, draw, win]，返回 (win, draw, loss) 轮走方视角。 */
    fun decodeWdl(logitsValue: FloatArray): Triple<Float, Float, Float> {
        val max = maxOf(logitsValue[0], logitsValue[1], logitsValue[2])
        val l = exp((logitsValue[0] - max).toDouble())
        val d = exp((logitsValue[1] - max).toDouble())
        val w = exp((logitsValue[2] - max).toDouble())
        val sum = (l + d + w).toFloat()
        return Triple((w.toFloat() / sum), (d.toFloat() / sum), (l.toFloat() / sum))
    }
}

/**
 * Maia-3 79M（fp16, 带历史局面输入）ONNX 推理封装。
 *
 * 模型文件：src/main/assets/maia/maia3-79m.fp16.history.onnx（约 156MB），
 * 由 engine-maia/scripts/fetch-model.sh 下载并校验 SHA-256，不进 Git。
 * ONNX 输入：history(float32, [B,64,96])、tokens(float32, [B,64,12]，图内未使用，
 * 仍按当前局面真实编码喂入)、elo_self、elo_oppo（float32, [B]）。
 */
class MaiaEngine(context: Context, private val threads: Int = 2) : Closeable {

    internal enum class Ep { CPU, XNNPACK }

    /** 测速对比用：切换执行提供器。必须在 load() 前设置。模拟器实测 XNNPACK 更快，默认用它。 */
    internal var executionProvider = Ep.XNNPACK

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    @Volatile
    var isLoaded: Boolean = false
        private set

    /** (history, elo) → 结果的小 LRU 缓存。 */
    private val cache = object : LinkedHashMap<String, MaiaResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MaiaResult>?) = size > 64
    }

    /** 第一次调用时把 asset 里的模型解压到 filesDir（校验大小），再建 OrtSession。在后台线程调用。 */
    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock { ensureLoadedLocked() }
    }

    private fun ensureLoadedLocked() {
        if (isLoaded) return
        val modelFile = extractModel()
        val environment = OrtEnvironment.getEnvironment()
        try {
            session = createSession(environment, modelFile.absolutePath, executionProvider)
        } catch (e: Exception) {
            // 个别设备上 XNNPACK 可能建不起来，回退 CPU EP
            if (executionProvider != Ep.CPU) {
                session = createSession(environment, modelFile.absolutePath, Ep.CPU)
            } else {
                throw e
            }
        }
        env = environment
        isLoaded = true
    }

    private fun createSession(environment: OrtEnvironment, modelPath: String, ep: Ep): OrtSession =
        sessionOptions(ep).use { environment.createSession(modelPath, it) }

    private fun sessionOptions(ep: Ep) = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        if (ep == Ep.XNNPACK) {
            addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        }
    }

    private fun extractModel(): File {
        val dir = File(appContext.filesDir, "maia")
        dir.mkdirs()
        val dest = File(dir, MODEL_NAME)
        if (dest.isFile && dest.length() == MODEL_SIZE_BYTES) return dest
        dest.delete()
        val asset = try {
            appContext.assets.open("maia/$MODEL_NAME")
        } catch (e: IOException) {
            throw IllegalStateException(
                "Maia-3 模型缺失，请先运行 engine-maia/scripts/fetch-model.sh 下载模型", e
            )
        }
        asset.use { input -> dest.outputStream().use { input.copyTo(it) } }
        check(dest.length() == MODEL_SIZE_BYTES) {
            "Maia-3 模型解压后大小不对: ${dest.length()} != $MODEL_SIZE_BYTES，请重新运行 fetch-model.sh"
        }
        return dest
    }

    /**
     * @param history 从旧到新的 FEN 列表，最后一个是当前局面；最多取模型需要的 8 帧，
     * 不够时按官方实现的方式（重复最旧一帧）补齐。
     * @param legalMoves 当前局面的全部合法着法（UCI）。由调用方提供（以后来自 :core-chess）。
     */
    suspend fun predict(history: List<String>, legalMoves: List<String>, selfElo: Int, oppoElo: Int): MaiaResult =
        withContext(Dispatchers.Default) {
            require(history.isNotEmpty()) { "history 不能为空" }
            require(legalMoves.isNotEmpty()) { "legalMoves 不能为空" }
            val key = buildString {
                append(selfElo).append('/').append(oppoElo)
                for (fen in history.takeLast(MaiaEncoder.HISTORY_LEN)) append('|').append(fen)
            }
            synchronized(cache) { cache[key] }?.let { return@withContext it }
            val result = mutex.withLock {
                ensureLoadedLocked()
                val whiteToMove = MaiaFen.parse(history.last()).whiteToMove
                val tokens = MaiaEncoder.tokenize(history.last())
                val hist = MaiaEncoder.encodeHistory(history)
                val environment = env!!
                OnnxTensor.createTensor(environment, FloatBuffer.wrap(tokens), longArrayOf(1, 64, 12)).use { tokensTensor ->
                    OnnxTensor.createTensor(environment, FloatBuffer.wrap(hist), longArrayOf(1, 64, 96)).use { histTensor ->
                        OnnxTensor.createTensor(environment, FloatBuffer.wrap(floatArrayOf(selfElo.toFloat())), longArrayOf(1)).use { selfTensor ->
                            OnnxTensor.createTensor(environment, FloatBuffer.wrap(floatArrayOf(oppoElo.toFloat())), longArrayOf(1)).use { oppoTensor ->
                                val inputs = mapOf(
                                    "tokens" to tokensTensor,
                                    "history" to histTensor,
                                    "elo_self" to selfTensor,
                                    "elo_oppo" to oppoTensor,
                                )
                                session!!.run(inputs).use { output ->
                                    // 输出顺序即模型签名顺序：logits_move, logits_value
                                    val logitsMove = FloatArray(MaiaEncoder.MOVE_VOCAB).also {
                                        (output.get(0) as OnnxTensor).floatBuffer.get(it)
                                    }
                                    val logitsValue = FloatArray(3).also {
                                        (output.get(1) as OnnxTensor).floatBuffer.get(it)
                                    }
                                    val moves = MaiaDecoder.decodePolicy(logitsMove, legalMoves, whiteToMove)
                                    val (win, draw, loss) = MaiaDecoder.decodeWdl(logitsValue)
                                    MaiaResult(moves, win, draw, loss)
                                }
                            }
                        }
                    }
                }
            }
            synchronized(cache) { cache[key] = result }
            result
        }

    /**
     * 释放 OrtSession（进后台 60 秒后由 App 调用）。和 predict 共用同一把锁，
     * 正在推理时会等它结束（约 100ms）再释放，避免用到已关闭的 session。
     */
    override fun close() = runBlocking {
        mutex.withLock {
            session?.close()
            session = null
            env = null
            isLoaded = false
            synchronized(cache) { cache.clear() }
        }
    }

    internal companion object {
        const val MODEL_NAME = "maia3-79m.fp16.history.onnx"
        const val MODEL_SIZE_BYTES = 156141348L
    }
}
