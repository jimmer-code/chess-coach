package app.chessy.maia

import android.app.ActivityManager
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 模拟器测速：load() 耗时、首次与 20 次 predict 的平均/最大耗时、内存增量、
 * CPU 与 XNNPACK 执行提供器对比。结果打到 logcat（tag=MaiaBench）。
 */
@RunWith(AndroidJUnit4::class)
class MaiaBenchTest {

    private data class GoldenCase(
        val history: List<String>,
        val legalMoves: List<String>,
        val selfElo: Int,
        val oppoElo: Int,
    )

    private fun loadCase(id: String): GoldenCase {
        val context = InstrumentationRegistry.getInstrumentation().context
        val text = context.assets.open("maia_golden.json").bufferedReader().readText()
        val cases = JSONObject(text).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.getString("id") == id) {
                return GoldenCase(
                    (0 until c.getJSONArray("history").length()).map {
                        c.getJSONArray("history").getString(it)
                    },
                    (0 until c.getJSONArray("legalMoves").length()).map {
                        c.getJSONArray("legalMoves").getString(it)
                    },
                    c.getInt("selfElo"), c.getInt("oppoElo"),
                )
            }
        }
        error("golden 里找不到用例 $id")
    }

    private fun memSnapshot(): Triple<Long, Long, Long> {
        val context = InstrumentationRegistry.getInstrumentation().context
        val am = context.getSystemService(ActivityManager::class.java)
        val pss = am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))[0].totalPss * 1024L
        val javaHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        return Triple(javaHeap, Debug.getNativeHeapAllocatedSize(), pss)
    }

    private fun fmtMem(label: String, before: Triple<Long, Long, Long>, after: Triple<Long, Long, Long>) {
        fun mb(b: Long) = "%.1f".format(b / 1048576.0)
        log("$label: javaHeap=${mb(before.first)}→${mb(after.first)}MB " +
            "nativeHeap=${mb(before.second)}→${mb(after.second)}MB " +
            "pss=${mb(before.third)}→${mb(after.third)}MB " +
            "(Δpss=${mb(after.third - before.third)})")
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        println("$TAG: $msg")
    }

    private fun bench(ep: MaiaEngine.Ep, label: String): Pair<MaiaResult, LongArray> = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val c = loadCase("closed-spanish")
        val memBefore = memSnapshot()
        val engine = MaiaEngine(context, threads = 2)
        engine.executionProvider = ep

        val t0 = System.nanoTime()
        try {
            engine.load()
        } catch (e: Exception) {
            log("$label: load() 失败（${ep}）: ${e.message}")
            throw e
        }
        val loadMs = (System.nanoTime() - t0) / 1_000_000
        val memAfterLoad = memSnapshot()

        val times = LongArray(21)
        var result: MaiaResult? = null
        for (i in 0..20) {
            val t = System.nanoTime()
            // 每次换 key 会命中缓存，交替 Elo 保证真跑推理
            result = engine.predict(c.history, c.legalMoves, c.selfElo + i, c.oppoElo)
            times[i] = (System.nanoTime() - t) / 1_000_000
        }
        val memAfterPredict = memSnapshot()
        engine.close()

        val first = times[0]
        val rest = times.drop(1)
        log("$label: ep=$ep load=${loadMs}ms firstPredict=${first}ms " +
            "next20 avg=${rest.average().toInt()}ms min=${rest.min()}ms max=${rest.max()}ms")
        fmtMem("$label load→predict", memBefore, memAfterPredict)
        log("$label: top1=${result!!.moves[0].uci} p=${result.moves[0].prob} " +
            "wdl=(${result.win},${result.draw},${result.loss}) " +
            "entropy=${MaiaSampling.entropy(result)}")
        result to times
    }

    @Test
    fun benchmarkCpuAndXnnpack() = runBlocking {
        val (cpuResult, _) = bench(MaiaEngine.Ep.CPU, "cpu")
        var xnnpackResult: MaiaResult? = null
        try {
            xnnpackResult = bench(MaiaEngine.Ep.XNNPACK, "xnnpack").first
        } catch (e: Exception) {
            log("xnnpack: 不可用，跳过对比: $e")
        }
        if (xnnpackResult != null) {
            assertEquals("CPU 与 XNNPACK top1 应一致",
                cpuResult.moves[0].uci, xnnpackResult.moves[0].uci)
            log("compare: cpu top1=${cpuResult.moves[0].uci} p=${cpuResult.moves[0].prob} | " +
                "xnnpack top1=${xnnpackResult.moves[0].uci} p=${xnnpackResult.moves[0].prob}")
        }
        assertTrue(cpuResult.moves.isNotEmpty())
    }

    private companion object {
        const val TAG = "MaiaBench"
    }
}
