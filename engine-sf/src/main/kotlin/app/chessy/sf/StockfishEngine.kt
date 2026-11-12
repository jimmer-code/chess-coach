package app.chessy.sf

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Stockfish 的 UCI 封装。
 *
 * 运行方式：Stockfish 被编成**可执行文件**，以 `libstockfish.so` 的名字随 jniLibs 打包，
 * 系统把它解压到 `nativeLibraryDir` 后，这里用 `ProcessBuilder` 起一个独立进程，走管道收发 UCI 文本。
 *
 * 用法：
 * ```
 * val engine = StockfishEngine(context)
 * engine.start()
 * val r = engine.analyze(fen, nodes = 1_000_000, multiPv = 3)
 * engine.close()
 * ```
 *
 * 省电约定：只在 [analyze] 里计算，按节点数限额，算完 Stockfish 自己停；[close] 发 `quit`。
 */
class StockfishEngine(
    context: Context,
    val threads: Int = 2,
    val hashMb: Int = 64,
) : Closeable {

    private val appContext: Context = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()
    private val analyzeMutex = Mutex()

    /** 保护下面这些可变状态；也是写管道的锁。 */
    private val lock = Any()

    private var process: Process? = null
    private var stdin: BufferedWriter? = null
    private var readerJob: Job? = null
    private var stderrJob: Job? = null
    @Volatile private var started = false
    @Volatile private var closed = false

    /** 当前正在分析的调用所在的协程，用来实现"新的 analyze 先停掉旧的"。 */
    private var runningJob: Job? = null

    private var uciOkWaiter: CompletableDeferred<Unit>? = null
    private var readyOkWaiter: CompletableDeferred<Unit>? = null
    private var bestMoveWaiter: CompletableDeferred<String>? = null

    private val accumulator = InfoAccumulator()
    private var activeMultiPv = 1
    private var activeThreads = threads

    /** 启动 Engine、握手 `uci`、设好 `Threads` / `Hash` 并 `isready`。重复调用是安全的。 */
    suspend fun start() = startMutex.withLock {
        check(!closed) { "StockfishEngine 已经 close()，不能再用" }
        if (started && process?.isAlive == true) return@withLock
        teardownProcess()

        val binary = binaryFile()
        check(binary.isFile) {
            "找不到 Stockfish 可执行文件：${binary.absolutePath}。" +
                "原生库必须以 libstockfish.so 打进 jniLibs 并解压到 nativeLibraryDir" +
                "（app 的 packaging.jniLibs.useLegacyPackaging = true）。"
        }
        if (!binary.canExecute() && !binary.setExecutable(true)) {
            throw IOException("Stockfish 没有执行权限：${binary.absolutePath}")
        }

        val proc = ProcessBuilder(binary.absolutePath)
            .redirectErrorStream(false)
            .start()
        synchronized(lock) {
            process = proc
            stdin = proc.outputStream.bufferedWriter()
            started = true
        }

        readerJob = scope.launch {
            try {
                proc.inputStream.bufferedReader().forEachLine { onLine(it) }
            } catch (_: IOException) {
                // 进程被关掉时读管道会抛 IOException，属于正常退出路径
            } finally {
                onStreamClosed()
            }
        }
        // 必须持续把 stderr 读空，否则管道写满后 Stockfish 会卡住
        stderrJob = scope.launch {
            try {
                proc.errorStream.bufferedReader().forEachLine { /* 丢弃 */ }
            } catch (_: IOException) {
            }
        }

        val uciOk = CompletableDeferred<Unit>()
        synchronized(lock) { uciOkWaiter = uciOk }
        send("uci")
        withTimeout(HANDSHAKE_TIMEOUT_MS) { uciOk.await() }

        send("setoption name Threads value $threads")
        send("setoption name Hash value $hashMb")
        send("setoption name MultiPV value 1")
        activeThreads = threads
        activeMultiPv = 1
        awaitReady()
    }

    /**
     * 按节点数限额分析 [fen]，返回最佳着法和最多 [multiPv] 条主要变化。
     *
     * 协程被取消时：发 `stop`、等收到 `bestmove`（引擎回到空闲）后再把 CancellationException 抛出去，
     * 所以紧接着的下一次 [analyze] 不会读到上一次的残留输出。
     */
    suspend fun analyze(fen: String, nodes: Long, multiPv: Int = 1): SfResult {
        check(!closed) { "StockfishEngine 已经 close()，不能再用" }
        check(started && process?.isAlive == true) { "StockfishEngine 还没 start()，或者进程已经退出" }
        require(nodes > 0) { "nodes 必须大于 0" }
        require(multiPv >= 1) { "multiPv 必须大于等于 1" }

        val self = currentCoroutineContext()[Job]
        // 新的分析先把旧的停掉；旧调用会在自己的 finally 里释放 analyzeMutex
        synchronized(lock) { runningJob }?.takeIf { it !== self }?.cancel()

        return analyzeMutex.withLock {
            synchronized(lock) { runningJob = self }
            try {
                runSearch(fen, nodes, multiPv)
            } finally {
                synchronized(lock) {
                    if (runningJob === self) runningJob = null
                }
            }
        }
    }

    /** 停止当前分析。不是 suspend：只把 `stop` 写进管道，正在等的 [analyze] 会收到 bestmove 并返回。 */
    fun stop() {
        if (closed) return
        try {
            send("stop")
        } catch (_: IOException) {
            // 进程已经没了就不用停了
        }
    }

    /** 新对局：清空置换表等内部状态。 */
    suspend fun newGame() {
        check(started && process?.isAlive == true) { "StockfishEngine 还没 start()" }
        analyzeMutex.withLock {
            send("ucinewgame")
            awaitReady()
        }
    }

    /** 改线程数（温控降档用），等 `readyok` 后返回。 */
    suspend fun setThreads(n: Int) {
        require(n >= 1) { "threads 必须大于等于 1" }
        check(started && process?.isAlive == true) { "StockfishEngine 还没 start()" }
        analyzeMutex.withLock {
            if (n == activeThreads) return@withLock
            send("setoption name Threads value $n")
            awaitReady()
            activeThreads = n
        }
    }

    /** 发 `quit` 并等进程退出；等不到就强杀。可重复调用。 */
    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }
        val proc: Process?
        synchronized(lock) { proc = process }
        try {
            send("quit")
        } catch (_: IOException) {
        }
        try {
            stdin?.close()
        } catch (_: IOException) {
        }
        val exited = proc?.let {
            try {
                it.waitFor(SHUTDOWN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        } ?: true
        if (!exited) {
            proc?.destroyForcibly()
            proc?.let {
                try {
                    it.waitFor(SHUTDOWN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        scope.cancel()
        synchronized(lock) {
            process = null
            stdin = null
            readerJob = null
            stderrJob = null
            started = false
        }
    }

    // ---- 内部实现 ----

    private suspend fun runSearch(fen: String, nodes: Long, multiPv: Int): SfResult {
        val bestMove = CompletableDeferred<String>()
        synchronized(lock) {
            accumulator.clear()
            bestMoveWaiter = bestMove
        }

        val mpv = multiPv.coerceAtLeast(1)
        if (mpv != activeMultiPv) {
            send("setoption name MultiPV value $mpv")
            awaitReady()
            activeMultiPv = mpv
        }

        send("position fen $fen")
        val startNs = System.nanoTime()
        send("go nodes $nodes")

        val move = try {
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) { bestMove.await() }
        } catch (e: CancellationException) {
            stopAndWaitIdle(bestMove)
            throw e
        }

        if (move == null) {
            // 超时：保证引擎回到空闲，别留着后台在算
            stopAndWaitIdle(bestMove)
            throw IOException("Stockfish 在 ${SEARCH_TIMEOUT_MS}ms 内没有返回 bestmove（fen=$fen）")
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        val lines: List<SfLine>
        val totalNodes: Long
        synchronized(lock) {
            lines = accumulator.lines(mpv)
            totalNodes = accumulator.nodes
            bestMoveWaiter = null
        }
        return SfResult(bestMove = move, lines = lines, nodes = totalNodes, timeMs = elapsedMs)
    }

    /** 发 stop 并等到 bestmove（或超时），保证引擎回到空闲。取消也算在内。 */
    private suspend fun stopAndWaitIdle(waiter: CompletableDeferred<String>) {
        withContext(NonCancellable) {
            try {
                send("stop")
            } catch (_: IOException) {
                return@withContext
            }
            withTimeoutOrNull(STOP_TIMEOUT_MS) { waiter.await() }
            synchronized(lock) {
                if (bestMoveWaiter === waiter) bestMoveWaiter = null
            }
        }
    }

    private suspend fun awaitReady() {
        val waiter = CompletableDeferred<Unit>()
        synchronized(lock) { readyOkWaiter = waiter }
        send("isready")
        withTimeout(HANDSHAKE_TIMEOUT_MS) { waiter.await() }
    }

    private fun send(command: String) {
        val writer = synchronized(lock) {
            stdin ?: throw IOException("Stockfish 进程还没启动")
        }
        synchronized(writer) {
            writer.write(command)
            writer.write("\n")
            writer.flush()
        }
    }

    private fun onLine(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) return
        when {
            line == "uciok" -> synchronized(lock) { uciOkWaiter }?.complete(Unit)
            line == "readyok" -> synchronized(lock) { readyOkWaiter }?.complete(Unit)
            line.startsWith("bestmove") -> {
                val move = UciParser.parseBestMove(line)
                synchronized(lock) { bestMoveWaiter }?.complete(move)
            }
            line.startsWith("info") -> {
                val info = UciParser.parseInfo(line) ?: return
                synchronized(lock) {
                    // 只保留每个 multipv 最后一条完整的 info
                    accumulator.accept(info)
                }
            }
            // 其它行（`Stockfish 19 ...` 之类的版本横幅）忽略
        }
    }

    /** 读管道结束：进程退出了，把所有等待者叫醒，避免协程永久挂住。 */
    private fun onStreamClosed() {
        synchronized(lock) {
            uciOkWaiter?.completeExceptionally(IOException("Stockfish 进程已退出"))
            readyOkWaiter?.completeExceptionally(IOException("Stockfish 进程已退出"))
            bestMoveWaiter?.completeExceptionally(IOException("Stockfish 进程已退出"))
            uciOkWaiter = null
            readyOkWaiter = null
            bestMoveWaiter = null
            if (!closed) started = false
        }
    }

    private fun teardownProcess() {
        val old = synchronized(lock) {
            val p = process
            process = null
            stdin = null
            started = false
            p
        }
        old?.destroyForcibly()
    }

    private fun binaryFile(): File = File(appContext.applicationInfo.nativeLibraryDir, BINARY_NAME)

    companion object {
        /** 打包名：jniLibs/arm64-v8a/libstockfish.so，内容是可执行文件。 */
        const val BINARY_NAME = "libstockfish.so"

        private const val HANDSHAKE_TIMEOUT_MS = 10_000L
        private const val STOP_TIMEOUT_MS = 3_000L
        private const val SHUTDOWN_TIMEOUT_MS = 2_000L

        /** 单次 analyze 的兜底上限，正常按节点数限额时远远到不了。 */
        private const val SEARCH_TIMEOUT_MS = 60_000L
    }
}
