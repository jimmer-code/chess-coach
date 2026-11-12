package app.chessy.llm

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LlmClientTest {

    // 1. 主通道 502 → 备用通道成功
    @Test
    fun primaryFailsWith502ThenBackupAnswers() = runBlocking {
        val transport = FakeTransport { call ->
            if (call.url.contains("primary.test")) throw HttpStatusException(502, "bad gateway")
            SseFixtures.stream("先出马 Nf3 是对的，", "这样能控制中心。")
        }
        val client = LlmClient(
            endpoints = listOf(endpoint("primary"), endpoint("backup")),
            transport = transport,
        )

        val result = client.explain(sampleRequest())

        val ok = assertIs<ExplainResult.Ok>(result, "result=$result")
        assertEquals("backup", ok.endpoint)
        assertEquals(false, ok.fromCache)
        assertEquals("先出马 Nf3 是对的，这样能控制中心。", ok.text)
        assertEquals(2, transport.calls.size)
    }

    // 2. 第一条回复出现允许列表外的着法 → 作废，换下一条通道
    @Test
    fun hallucinatedAnswerFallsBackToNextChannel() = runBlocking {
        val transport = FakeTransport { call ->
            if (call.url.contains("primary.test")) SseFixtures.stream("你该走 Qh5，直接赢。")
            else SseFixtures.stream("Nf3 能控制中心。")
        }
        val client = LlmClient(listOf(endpoint("primary"), endpoint("backup")), transport = transport)

        val result = client.explain(sampleRequest())

        val ok = assertIs<ExplainResult.Ok>(result, "result=$result")
        assertEquals("backup", ok.endpoint)
        assertEquals("Nf3 能控制中心。", ok.text)
    }

    // 3. 全部通道都幻觉 → hallucination
    @Test
    fun allChannelsHallucinate() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("应该走 Qh5。") }
        val client = LlmClient(listOf(endpoint("a"), endpoint("b")), transport = transport)

        val result = client.explain(sampleRequest())

        assertEquals(ExplainResult.Fallback("hallucination"), result)
        assertEquals(2, transport.calls.size)
    }

    // 3b. 提到没给的格子也算幻觉
    @Test
    fun unknownSquareIsHallucination() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("把马走到 d3 更好。") }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)

        assertEquals(ExplainResult.Fallback("hallucination"), client.explain(sampleRequest()))
    }

    // 4. 超时：整次调用 15 秒封顶；这里用 300ms，实测在时限后 0.5 秒内返回 offline
    @Test
    fun timeoutReturnsOfflineQuickly() = runBlocking {
        val transport = FakeTransport {
            delay(5_000)
            SseFixtures.stream("迟到的回答")
        }
        val client = LlmClient(listOf(endpoint("a")), timeoutMs = 300, transport = transport)

        val started = System.nanoTime()
        val result = client.explain(sampleRequest())
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertEquals(ExplainResult.Fallback("offline"), result)
        assertTrue(elapsedMs < 800, "返回太慢：${elapsedMs}ms")
    }

    // 5. Key 全空 → no_endpoint，且一个请求都不发
    @Test
    fun blankKeysDoNotSendAnything() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("不该被调用") }
        val client = LlmClient(
            listOf(endpoint("a", key = ""), endpoint("b", key = "   ")),
            transport = transport,
        )

        assertEquals(ExplainResult.Fallback("no_endpoint"), client.explain(sampleRequest()))
        assertEquals(0, transport.calls.size)
    }

    // 5b. Key 为空的通道被跳过，只用有 Key 的
    @Test
    fun channelWithoutKeyIsSkipped() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("Nf3 不错。") }
        val client = LlmClient(listOf(endpoint("a", key = ""), endpoint("b")), transport = transport)

        val result = client.explain(sampleRequest())

        assertTrue(result is ExplainResult.Ok)
        assertEquals(1, transport.calls.size)
        assertTrue(transport.calls.single().url.contains("b.test"))
    }

    // 6. 空回复 → empty
    @Test
    fun emptyAnswer() = runBlocking {
        val transport = FakeTransport { SseFixtures.raw("data: [DONE]") }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)

        assertEquals(ExplainResult.Fallback("empty"), client.explain(sampleRequest()))
    }

    // 6b. 只有空白的回复也算空
    @Test
    fun whitespaceOnlyAnswer() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("   ", "\n ") }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)

        assertEquals(ExplainResult.Fallback("empty"), client.explain(sampleRequest()))
    }

    // 7. 超过 200 字 → too_long
    @Test
    fun tooLongAnswer() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("好".repeat(201)) }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)

        assertEquals(ExplainResult.Fallback("too_long"), client.explain(sampleRequest()))
    }

    // 7b. 正好 200 字可以通过
    @Test
    fun exactly200CharsIsAccepted() = runBlocking {
        val text = "好".repeat(200)
        val transport = FakeTransport { SseFixtures.stream(text) }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)

        val result = client.explain(sampleRequest())

        val ok = assertIs<ExplainResult.Ok>(result, "result=$result")
        assertEquals(text, ok.text)
    }

    // 8. 缓存命中（内存）
    @Test
    fun memoryCacheHit() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("Nf3 能控制中心。") }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)
        val request = sampleRequest()

        val first = client.explain(request)
        val second = client.explain(request)

        val firstOk = assertIs<ExplainResult.Ok>(first, "first=$first")
        val secondOk = assertIs<ExplainResult.Ok>(second, "second=$second")
        assertTrue(!firstOk.fromCache)
        assertTrue(secondOk.fromCache)
        assertEquals(firstOk.text, secondOk.text)
        assertEquals("a", secondOk.endpoint)
        assertEquals(1, transport.calls.size)
    }

    // 9. 缓存命中（新实例读磁盘）
    @Test
    fun diskCacheIsReadByNewInstance() = runBlocking {
        val dir = Files.createTempDirectory("chessy-llm-cache").toFile()
        try {
            val first = LlmClient(listOf(endpoint("a")), cacheDir = dir, transport = FakeTransport {
                SseFixtures.stream("Nf3 能控制中心。")
            })
            val written = first.explain(sampleRequest())
            assertTrue(written is ExplainResult.Ok)

            val cacheFiles = dir.listFiles().orEmpty()
            assertTrue(cacheFiles.any { it.name.endsWith(".txt") }, "缓存文件：${cacheFiles.map { it.name }}")

            val secondTransport = FakeTransport { SseFixtures.stream("不该再问一次") }
            val second = LlmClient(listOf(endpoint("a")), cacheDir = dir, transport = secondTransport)
            val result = second.explain(sampleRequest())

            val ok = assertIs<ExplainResult.Ok>(result, "result=$result")
            assertTrue(ok.fromCache)
            assertEquals("a", ok.endpoint)
            assertEquals("Nf3 能控制中心。", ok.text)
            assertEquals(0, secondTransport.calls.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 9b. 磁盘缓存文件里不能有 Key
    @Test
    fun cacheFileHasNoKey() = runBlocking {
        val dir = Files.createTempDirectory("chessy-llm-cache").toFile()
        try {
            val key = "secret-key-should-not-leak"
            val client = LlmClient(listOf(endpoint("a", key = key)), cacheDir = dir, transport = FakeTransport {
                SseFixtures.stream("Nf3 能控制中心。")
            })
            client.explain(sampleRequest())

            val content = dir.listFiles().orEmpty().joinToString("\n") { it.readText() }
            assertTrue(content.isNotEmpty())
            assertTrue(!content.contains(key), "缓存文件里出现了 Key")
        } finally {
            dir.deleteRecursively()
        }
    }

    // 10. 失败结果不缓存：下一次还会再问
    @Test
    fun failureIsNotCached() = runBlocking {
        var attempt = 0
        val transport = FakeTransport {
            attempt++
            if (attempt == 1) SseFixtures.raw("data: [DONE]") else SseFixtures.stream("Nf3 能控制中心。")
        }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)
        val request = sampleRequest()

        assertEquals(ExplainResult.Fallback("empty"), client.explain(request))
        val second = client.explain(request)

        assertTrue(second is ExplainResult.Ok, "second=$second")
        assertEquals(2, transport.calls.size)
    }

    // 11. SSE 里混着心跳、坏行、reasoning_content、空 content 时也要拼对
    @Test
    fun sseIgnoresNoise() = runBlocking {
        val transport = FakeTransport {
            SseFixtures.raw(
                "",
                ": keep-alive",
                "event: message",
                "data:not-json-at-all",
                "data: " + SseFixtures.reasoning("让我想想……"),
                "data: " + SseFixtures.roleOnly(),
                "",
                "data: {\"choices\":[]}",
                "data: " + SseFixtures.delta("Nf3"),
                "data: " + SseFixtures.delta(" 能控制中心。"),
                "data: [DONE]",
                "data: " + SseFixtures.delta("这句要丢掉"),
            )
        }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)

        val result = client.explain(sampleRequest())

        assertEquals("Nf3 能控制中心。", assertIs<ExplainResult.Ok>(result, "result=$result").text)
    }

    // 12. 请求体、URL、头符合约定
    @Test
    fun requestShapeMatchesContract() = runBlocking {
        val transport = FakeTransport { SseFixtures.stream("Nf3 能控制中心。") }
        val client = LlmClient(listOf(endpoint("a", key = "real-key")), transport = transport)

        client.explain(sampleRequest())

        val call = transport.calls.single()
        assertEquals("https://a.test/v1/chat/completions", call.url)
        assertEquals("Bearer real-key", call.headers["Authorization"])
        assertEquals("application/json", call.headers["Content-Type"])
        assertEquals("text/event-stream", call.headers["Accept"])

        val body = Json.parseToJsonElement(call.body).jsonObject
        assertEquals("deepseek/deepseek-v4.1-flash", body["model"]!!.jsonPrimitive.content)
        assertEquals("true", body["stream"]!!.jsonPrimitive.content)
        assertEquals("0.3", body["temperature"]!!.jsonPrimitive.content)
        assertEquals("300", body["max_tokens"]!!.jsonPrimitive.content)
        val messages = body["messages"]!!.jsonArray
        assertEquals(2, messages.size)
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertTrue(messages[1].jsonObject["content"]!!.jsonPrimitive.content.contains(START_FEN))
    }

    // 13. 同一问题并发问两次：只发一次请求，两边都拿到结果
    @Test
    fun concurrentSameQuestionSendsOnce() = runBlocking {
        val transport = FakeTransport {
            delay(100)
            SseFixtures.stream("Nf3 能控制中心。")
        }
        val client = LlmClient(listOf(endpoint("a")), transport = transport)
        val request = sampleRequest()

        val results = listOf(
            async { client.explain(request) },
            async { client.explain(request) },
        ).awaitAll()

        assertTrue(results.all { it is ExplainResult.Ok }, "results=$results")
        assertEquals(1, transport.calls.size)
        assertTrue(results.any { (it as ExplainResult.Ok).fromCache })
    }
}
