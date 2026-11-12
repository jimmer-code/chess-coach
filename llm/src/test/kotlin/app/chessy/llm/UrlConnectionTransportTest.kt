package app.chessy.llm

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 用 JDK 自带的 HttpServer 真正走一遍 HTTP，验证 [UrlConnectionTransport]。 */
class UrlConnectionTransportTest {

    private val transport = UrlConnectionTransport()
    private var server: HttpServer? = null

    @AfterTest
    fun stopServer() {
        server?.stop(0)
        server = null
    }

    private fun startServer(handler: (HttpExchange) -> Unit): HttpServer {
        val started = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        started.createContext("/v1/chat/completions") { exchange ->
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        started.executor = Executors.newSingleThreadExecutor()
        started.start()
        server = started
        return started
    }

    private fun url(server: HttpServer) =
        "http://127.0.0.1:${server.address.port}/v1/chat/completions"

    @Test
    fun streams200Response() = runBlocking {
        var authorization: String? = null
        var receivedBody = ""
        var receivedAccept: String? = null
        val started = startServer { exchange ->
            authorization = exchange.requestHeaders.getFirst("Authorization")
            receivedAccept = exchange.requestHeaders.getFirst("Accept")
            receivedBody = exchange.requestBody.readBytes().toString(Charsets.UTF_8)

            val payload = buildString {
                append("data: ").append(SseFixtures.delta("Nf3")).append("\n\n")
                append("data: ").append(SseFixtures.delta(" 不错")).append("\n\n")
                append("data: [DONE]\n\n")
            }
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }

        val lines = transport.postStream(
            url = url(started),
            headers = mapOf(
                "Content-Type" to "application/json",
                "Authorization" to "Bearer local-test-key",
            ),
            body = """{"model":"x","stream":true}""",
            readTimeoutMs = 5_000,
        ).toList()

        assertEquals("Bearer local-test-key", authorization)
        assertEquals("text/event-stream", receivedAccept)
        assertEquals("""{"model":"x","stream":true}""", receivedBody)
        assertTrue(lines.any { it.contains("\"Nf3\"") }, "lines=$lines")
        assertTrue(lines.contains("data: [DONE]"), "lines=$lines")
    }

    @Test
    fun non200ThrowsHttpStatusExceptionWithBodyPrefix() {
        val started = startServer { exchange ->
            val body = "boom: upstream exploded".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(500, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val error = assertFailsWith<HttpStatusException> {
            runBlocking {
                transport.postStream(url(started), emptyMap(), "{}", 5_000).toList()
            }
        }
        assertEquals(500, error.code)
        assertTrue(error.message.orEmpty().contains("boom"), "message=${error.message}")
    }

    @Test
    fun connectionRefusedThrowsIOException() {
        val port = ServerSocket(0).use { it.localPort }

        assertFailsWith<IOException> {
            runBlocking {
                transport.postStream("http://127.0.0.1:$port/v1/chat/completions", emptyMap(), "{}", 1_000).toList()
            }
        }
    }
}
