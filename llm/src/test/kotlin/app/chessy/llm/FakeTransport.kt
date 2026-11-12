package app.chessy.llm

import kotlinx.serialization.json.JsonPrimitive
import java.util.Collections

/** 假传输层：不碰网络，由测试决定每个通道怎么回。 */
internal class FakeTransport(
    private val responder: suspend (Call) -> Sequence<String>,
) : HttpTransport {

    data class Call(
        val url: String,
        val headers: Map<String, String>,
        val body: String,
        val readTimeoutMs: Long,
    )

    private val recorded = Collections.synchronizedList(mutableListOf<Call>())

    val calls: List<Call> get() = synchronized(recorded) { recorded.toList() }

    override suspend fun postStream(
        url: String,
        headers: Map<String, String>,
        body: String,
        readTimeoutMs: Long,
    ): Sequence<String> {
        recorded += Call(url, headers, body, readTimeoutMs)
        return responder(Call(url, headers, body, readTimeoutMs))
    }
}

/** SSE 文本样例。 */
internal object SseFixtures {

    fun delta(content: String): String =
        """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":${JsonPrimitive(content)}},"finish_reason":null}]}"""

    fun reasoning(content: String): String =
        """{"id":"c1","choices":[{"index":0,"delta":{"reasoning_content":${JsonPrimitive(content)}}}]}"""

    fun roleOnly(): String = """{"id":"c1","choices":[{"index":0,"delta":{"role":"assistant","content":""}}]}"""

    /** 正常流：若干 content 块 + [DONE]。 */
    fun stream(vararg chunks: String): Sequence<String> = sequence {
        yield(": ping")
        yield("")
        for (chunk in chunks) {
            yield("data: " + delta(chunk))
            yield("")
        }
        yield("data: [DONE]")
    }

    fun raw(vararg lines: String): Sequence<String> = sequence {
        for (line in lines) yield(line)
    }
}

internal const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

internal fun endpoint(
    name: String,
    key: String = "test-key-$name",
    model: String = "deepseek/deepseek-v4.1-flash",
    host: String = "$name.test",
) = LlmEndpoint(name = name, baseUrl = "https://$host/v1", apiKey = key, model = model)

internal fun sampleRequest(
    allowedSan: Set<String> = setOf("Nf3", "Nc6", "Bb5"),
    question: String = "为什么先出马？",
) = ExplainRequest(
    fen = START_FEN,
    question = question,
    factsJson = """{"turn":"white","facts":[{"kind":"development","squares":["g1","f3"]}]}""",
    engineLines = listOf("Nf3 Nc6 Bb5"),
    allowedSan = allowedSan,
    viewer = "white",
)
