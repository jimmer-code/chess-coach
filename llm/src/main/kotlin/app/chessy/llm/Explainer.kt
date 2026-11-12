package app.chessy.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/** [LlmClient] 的内部实现：两条通道、SSE 解析、校验、缓存。 */
internal class Explainer(
    private val endpoints: List<LlmEndpoint>,
    private val cacheDir: File?,
    private val timeoutMs: Long,
    private val transport: HttpTransport,
) {

    /** 内存 LRU：accessOrder=true，超过 64 条淘汰最久没用的。 */
    private val memory = object : LinkedHashMap<String, CacheEntry>(CACHE_LIMIT * 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > CACHE_LIMIT
    }

    /** 每个问题一把锁：同一个键同时被问两次时，后者等前者写完缓存，不再发一次请求。 */
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun explain(request: ExplainRequest): ExplainResult {
        val active = endpoints.filter { it.apiKey.isNotBlank() }
        if (active.isEmpty()) return ExplainResult.Fallback("no_endpoint")

        val systemPrompt = Prompts.system()
        val userPrompt = Prompts.user(request)
        val questionKey = sha256(systemPrompt + "\n" + userPrompt)
        val lock = locks.computeIfAbsent(questionKey) { Mutex() }

        // 磁盘缓存也在 IO 线程上读，别在主线程碰文件。
        return withTimeoutOrNull(timeoutMs) {
            lock.withLock {
                withContext(Dispatchers.IO) { runAttempts(active, request, systemPrompt, userPrompt) }
            }
        } ?: ExplainResult.Fallback("offline")
    }

    private suspend fun runAttempts(
        active: List<LlmEndpoint>,
        request: ExplainRequest,
        systemPrompt: String,
        userPrompt: String,
    ): ExplainResult {
        // 缓存按 model + 完整提示词 命中；两个通道模型不同就各查各的。
        for (endpoint in active) {
            val key = cacheKey(endpoint.model, systemPrompt, userPrompt)
            lookup(key)?.let { return ExplainResult.Ok(it.text, it.endpoint, true) }
        }

        var lastReason = "offline"
        for (endpoint in active) {
            currentCoroutineContext().ensureActive()
            val key = cacheKey(endpoint.model, systemPrompt, userPrompt)
            when (val outcome = tryChannel(endpoint, request, systemPrompt, userPrompt, key)) {
                is ChannelResult.Success -> return ExplainResult.Ok(outcome.text, endpoint.name, false)
                is ChannelResult.Failure -> lastReason = outcome.reason
            }
        }
        return ExplainResult.Fallback(lastReason)
    }

    private suspend fun tryChannel(
        endpoint: LlmEndpoint,
        request: ExplainRequest,
        systemPrompt: String,
        userPrompt: String,
        key: String,
    ): ChannelResult = withContext(Dispatchers.IO) {
        val url = endpoint.baseUrl.trimEnd('/') + "/chat/completions"
        val headers = linkedMapOf(
            "Content-Type" to "application/json",
            "Accept" to "text/event-stream",
            "Authorization" to "Bearer ${endpoint.apiKey}",
        )
        val body = RequestJson.build(endpoint.model, systemPrompt, userPrompt)

        val raw = try {
            val lines = transport.postStream(url, headers, body, timeoutMs)
            val sb = StringBuilder()
            for (line in lines) {
                currentCoroutineContext().ensureActive()
                val payload = Sse.payloadOf(line) ?: continue
                if (payload == Sse.DONE) break
                Sse.contentOf(payload)?.let(sb::append)
            }
            sb.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            return@withContext ChannelResult.Failure("http_${e.code}")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            return@withContext ChannelResult.Failure("offline")
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return@withContext ChannelResult.Failure("offline")
        }

        val text = raw.trim()
        val reason = when {
            text.isEmpty() -> "empty"
            text.codePointCount(0, text.length) > MAX_CHARS -> "too_long"
            !SanGuard.isClean(text, request.allowedSan, allowedSquares(request)) -> "hallucination"
            else -> null
        }
        if (reason != null) {
            ChannelResult.Failure(reason)
        } else {
            store(key, CacheEntry(endpoint.name, text))
            ChannelResult.Success(text)
        }
    }

    /** 允许提到的格子：FEN 里有子的格 ∪ 提示词里出现过的格（allowedSan / 引擎变化 / factsJson）。 */
    private fun allowedSquares(request: ExplainRequest): Set<String> = buildSet {
        addAll(SquareSet.fromFen(request.fen))
        addAll(SquareSet.fromText(request.factsJson))
        request.allowedSan.forEach { addAll(SquareSet.fromText(it)) }
        request.engineLines.forEach { addAll(SquareSet.fromText(it)) }
    }

    private fun cacheKey(model: String, systemPrompt: String, userPrompt: String): String =
        sha256(model + "\n" + systemPrompt + "\n" + userPrompt)

    private fun lookup(key: String): CacheEntry? {
        synchronized(memory) { memory[key] }?.let { return it }
        val fromDisk = readFromDisk(key) ?: return null
        synchronized(memory) { memory[key] = fromDisk }
        return fromDisk
    }

    private fun store(key: String, entry: CacheEntry) {
        synchronized(memory) { memory[key] = entry }
        writeToDisk(key, entry)
    }

    private fun readFromDisk(key: String): CacheEntry? {
        val dir = cacheDir ?: return null
        val file = File(dir, "$key.txt")
        if (!file.isFile) return null
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val newline = raw.indexOf('\n')
            if (newline <= 0) return null
            val text = raw.substring(newline + 1).trim()
            if (text.isEmpty()) return null
            CacheEntry(raw.substring(0, newline).trim(), text)
        } catch (e: Exception) {
            null // 读不出来就当未命中
        }
    }

    private fun writeToDisk(key: String, entry: CacheEntry) {
        val dir = cacheDir ?: return
        try {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return
            val target = File(dir, "$key.txt")
            val tmp = File.createTempFile("$key.", ".tmp", dir) // 先写临时文件再改名，避免读一半
            tmp.writeText(entry.endpoint + "\n" + entry.text, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) tmp.delete()
            }
        } catch (e: Exception) {
            // 缓存写失败不影响讲解
        }
    }

    companion object {
        private const val CACHE_LIMIT = 64
        private const val MAX_CHARS = 200

        private val instances = WeakHashMap<LlmClient, Explainer>()

        /** `LlmClient` 的字段都是 val，缓存要跨调用保留，所以按实例挂一个 [Explainer]。 */
        fun forClient(
            client: LlmClient,
            endpoints: List<LlmEndpoint>,
            cacheDir: File?,
            timeoutMs: Long,
            transport: HttpTransport,
        ): Explainer = synchronized(instances) {
            instances.getOrPut(client) { Explainer(endpoints, cacheDir, timeoutMs, transport) }
        }

        private const val HEX = "0123456789abcdef"

        private fun sha256(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            val out = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xff
                out.append(HEX[v ushr 4]).append(HEX[v and 0x0f])
            }
            return out.toString()
        }
    }
}

internal data class CacheEntry(val endpoint: String, val text: String)

internal sealed interface ChannelResult {
    data class Success(val text: String) : ChannelResult
    data class Failure(val reason: String) : ChannelResult
}

/** 请求体（OpenAI 兼容的 Chat Completions）。 */
internal object RequestJson {
    fun build(model: String, systemPrompt: String, userPrompt: String): String = buildJsonObject {
        put("model", model)
        put("stream", true)
        put("temperature", 0.3)
        put("max_tokens", 300)
        put(
            "messages",
            buildJsonArray {
                add(message("system", systemPrompt))
                add(message("user", userPrompt))
            },
        )
    }.toString()

    private fun message(role: String, content: String) = buildJsonObject {
        put("role", role)
        put("content", content)
    }
}

/** SSE 行解析。只认 `data:` 开头的行；其它行（心跳、event:、空行）忽略。 */
internal object Sse {
    const val DONE = "[DONE]"

    fun payloadOf(line: String): String? {
        val trimmed = line.trimEnd('\r')
        if (!trimmed.startsWith("data:")) return null
        return trimmed.substring(5).trim()
    }

    /** 取 `choices[0].delta.content`；没有 content（心跳、角色块、reasoning_content）或解析失败返回 null。 */
    fun contentOf(payload: String): String? = try {
        val delta = Json.parseToJsonElement(payload)
            .jsonObject["choices"]
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("delta")
        val primitive = delta?.jsonObject?.get("content") as? JsonPrimitive
        if (primitive != null && primitive.isString) primitive.content.ifEmpty { null } else null
    } catch (e: Exception) {
        null // 坏行跳过，不影响整条回复
    }
}
