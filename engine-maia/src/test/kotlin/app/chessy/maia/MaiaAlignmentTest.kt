package app.chessy.maia

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URLClassLoader
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 端到端对齐：Kotlin 编码 + ONNX（桌面版 onnxruntime，跑安卓同一个模型文件）
 * + Kotlin 解码，对比官方 PyTorch 79M 参考输出（maia_golden.json）。
 *
 * 桌面版 ORT 通过独立的 URLClassLoader 加载：安卓 AAR 的 ai.onnxruntime.*
 * 类也在测试 classpath 上，隔离加载避免类冲突和错误的 native 库。
 */
class MaiaAlignmentTest {

    /** 桌面版 ORT 的最小反射封装：只暴露「跑一遍模型，取两个 float 输出」。 */
    private class DesktopOrt(modelPath: String) : AutoCloseable {
        private val loader: URLClassLoader
        private val env: Any
        private val session: Any
        private val tensorClass: Class<*>

        init {
            val jar = (System.getProperty("java.class.path") ?: fail("java.class.path 为空"))
                .split(File.pathSeparatorChar)
                .map(::File)
                .firstOrNull {
                    it.name.startsWith("onnxruntime-") && it.name.endsWith(".jar") &&
                        !it.name.contains("android")
                    }
                ?: fail("测试 classpath 上找不到桌面版 onnxruntime jar")
            loader = URLClassLoader(arrayOf(jar.toURI().toURL()), null)
            env = loader.loadClass("ai.onnxruntime.OrtEnvironment")
                .getMethod("getEnvironment").invoke(null)!!
            session = env.javaClass.getMethod("createSession", String::class.java)
                .invoke(env, modelPath)!!
            tensorClass = loader.loadClass("ai.onnxruntime.OnnxTensor")
        }

        fun run(history: FloatArray, tokens: FloatArray, selfElo: Int, oppoElo: Int): Pair<FloatArray, FloatArray> {
            val create = tensorClass.getMethod(
                "createTensor",
                env.javaClass,
                FloatBuffer::class.java, LongArray::class.java,
            )
            fun mk(data: FloatArray, shape: LongArray) = create.invoke(
                null, env, FloatBuffer.wrap(data), shape,
            )!!
            val tensors = mutableListOf<Any>()
            var output: Any? = null
            try {
                tensors += mk(tokens, longArrayOf(1, 64, 12))
                tensors += mk(history, longArrayOf(1, 64, 96))
                tensors += mk(floatArrayOf(selfElo.toFloat()), longArrayOf(1))
                tensors += mk(floatArrayOf(oppoElo.toFloat()), longArrayOf(1))
                @Suppress("UNCHECKED_CAST")
                val inputs = mapOf(
                    "tokens" to tensors[0],
                    "history" to tensors[1],
                    "elo_self" to tensors[2],
                    "elo_oppo" to tensors[3],
                )
                output = session.javaClass.getMethod("run", Map::class.java).invoke(session, inputs)
                // Result.get(String) 返回 Optional<OnnxValue>；张量本体是 OnnxTensor
                val getByName = output!!.javaClass.getMethod("get", String::class.java)
                fun logits(name: String, n: Int): FloatArray {
                    val opt = getByName.invoke(output, name)
                    val tensor = (opt as java.util.Optional<*>).orElse(null)
                        ?: fail("ONNX 输出缺少 $name")
                    val buf = tensorClass.getMethod("getFloatBuffer").invoke(tensor) as FloatBuffer
                    val arr = FloatArray(n)
                    buf.get(arr)
                    return arr
                }
                return logits("logits_move", MaiaEncoder.MOVE_VOCAB) to logits("logits_value", 3)
            } finally {
                (output as? AutoCloseable)?.close()
                tensors.forEach { it.javaClass.getMethod("close").invoke(it) }
            }
        }

        override fun close() {
            session.javaClass.getMethod("close").invoke(session)
            loader.close()
        }
    }

    private fun modelFile(): File {
        val candidates = listOf(
            File("src/main/assets/maia/${MaiaEngine.MODEL_NAME}"),
            File("engine-maia/src/main/assets/maia/${MaiaEngine.MODEL_NAME}"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: fail("模型文件不存在，请先运行 engine-maia/scripts/fetch-model.sh 下载 ${MaiaEngine.MODEL_NAME}")
    }

    @Test
    fun `kotlin pipeline matches pytorch reference within tolerance`() {
        val golden = Json.parseToJsonElement(
            requireNotNull(javaClass.classLoader!!.getResource("maia_golden.json")) {
                "缺少 maia_golden.json，先运行 tools/gen_golden.py"
            }.readText(),
        ).jsonObject["cases"]!!.jsonArray

        @Suppress("UNCHECKED_CAST")
        DesktopOrt(modelFile().absolutePath).use { ort ->
            var maxPolicyErr = 0.0
            var maxWdlErr = 0.0
            for (case in golden) {
                val obj = case.jsonObject
                val id = obj["id"]!!.jsonPrimitive.content
                val history = obj["history"]!!.jsonArray.map { it.jsonPrimitive.content }
                val legalMoves = obj["legalMoves"]!!.jsonArray.map { it.jsonPrimitive.content }
                val selfElo = obj["selfElo"]!!.jsonPrimitive.int
                val oppoElo = obj["oppoElo"]!!.jsonPrimitive.int

                val board = MaiaFen.parse(history.last())
                val (logitsMove, logitsValue) = ort.run(
                    MaiaEncoder.encodeHistory(history),
                    MaiaEncoder.tokenize(history.last()),
                    selfElo, oppoElo,
                )
                val moves = MaiaDecoder.decodePolicy(logitsMove, legalMoves, board.whiteToMove)
                val (win, draw, loss) = MaiaDecoder.decodeWdl(logitsValue)

                val expectedTop = obj["topMoves"]!!.jsonArray.map {
                    it.jsonObject["uci"]!!.jsonPrimitive.content to
                        it.jsonObject["prob"]!!.jsonPrimitive.double
                }
                // 每条记录 top-1 着法必须相同
                assertEquals(expectedTop.first().first, moves.first().uci, "$id top-1 不一致")

                // 前 5 个着法的概率绝对误差 < 0.02
                val ourProbs = moves.associate { it.uci to it.prob.toDouble() }
                for ((uci, p) in expectedTop.take(5)) {
                    val err = abs((ourProbs[uci] ?: 0.0) - p)
                    maxPolicyErr = maxOf(maxPolicyErr, err)
                    assertTrue(err < 0.02, "$id 着法 $uci 概率误差 $err（参考 $p，实际 ${ourProbs[uci]}）")
                }

                for ((name, actual, expected) in listOf(
                    Triple("win", win.toDouble(), obj["win"]!!.jsonPrimitive.double),
                    Triple("draw", draw.toDouble(), obj["draw"]!!.jsonPrimitive.double),
                    Triple("loss", loss.toDouble(), obj["loss"]!!.jsonPrimitive.double),
                )) {
                    val err = abs(actual - expected)
                    maxWdlErr = maxOf(maxWdlErr, err)
                    assertTrue(err < 0.02, "$id WDL $name 误差 $err")
                }

                // 概率和为 1，只含合法着法，降序
                assertEquals(1f, moves.sumOf { it.prob.toDouble() }.toFloat(), 1e-5f, "$id 概率和不为 1")
                assertTrue(moves.zipWithNext().all { (a, b) -> a.prob >= b.prob }, "$id 未按概率降序")
            }
            println("对齐完成：${golden.size} 条，maxPolicyErr=$maxPolicyErr, maxWdlErr=$maxWdlErr")
        }
    }
}
