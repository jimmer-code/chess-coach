package app.chessy.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * [UrlConnectionTransport] 的实现。
 *
 * 只用 `java.net.HttpURLConnection`（Android 上没有 `java.net.http.HttpClient`）。
 * 打开连接、写请求体、读状态码都在 [Dispatchers.IO] 上做；响应体由返回的 [Sequence] 逐行读，
 * 调用方要在 IO 线程上消费（[LlmClient] 已经这么做）。
 * 协程被取消（例如 `withTimeout`）时立即 `disconnect()`，让阻塞的 `readLine()` 抛异常退出。
 */
internal object TransportIo {

    private const val HTTP_OK = 200

    suspend fun postStream(
        url: String,
        headers: Map<String, String>,
        body: String,
        readTimeoutMs: Long,
    ): Sequence<String> = withContext(Dispatchers.IO) {
        val timeout = readTimeoutMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeout
            readTimeout = timeout
            doInput = true
            doOutput = true
            useCaches = false
        }

        val merged = linkedMapOf("Accept" to "text/event-stream", "Content-Type" to "application/json")
        merged.putAll(headers)
        merged.forEach { (name, value) -> connection.setRequestProperty(name, value) }

        val cancelHandle = registerCancel(connection)
        try {
            val payload = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { stream ->
                stream.write(payload)
                stream.flush()
            }

            val code = connection.responseCode
            if (code != HTTP_OK) {
                val error = readErrorBody(connection).take(200)
                throw HttpStatusException(code, "HTTP $code: $error")
            }

            val reader = connection.inputStream.bufferedReader(Charsets.UTF_8)
            sequence {
                try {
                    while (true) {
                        val line = reader.readLine() ?: break
                        yield(line)
                    }
                } finally {
                    cancelHandle?.dispose()
                    runCatching { reader.close() }
                    runCatching { connection.disconnect() }
                }
            }
        } catch (t: Throwable) {
            cancelHandle?.dispose()
            runCatching { connection.disconnect() }
            throw t
        }
    }

    private fun readErrorBody(connection: HttpURLConnection): String = try {
        val stream = connection.errorStream ?: runCatching { connection.inputStream }.getOrNull()
        stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    } catch (e: IOException) {
        ""
    }

    /**
     * 挂到**外层**协程上：postStream 自己的 withContext 在返回 Sequence 时就结束了，
     * 取消要挂在消费这个 Sequence 的那个作用域上才有效。
     */
    private suspend fun registerCancel(connection: HttpURLConnection): DisposableHandle? {
        val job = coroutineContext[Job] ?: return null
        val scope = job.parent ?: job
        return scope.invokeOnCompletion {
            runCatching { connection.disconnect() }
        }
    }
}
