package app.chessy.llm

import java.io.File

/*
 * :llm 的公开接口（Claude 维护，签名和字段含义不能改；需要更多参数时加在末尾并给默认值）。
 * 纯 JVM（Android 上也能跑：HTTP 只用 java.net.HttpURLConnection，不用 java.net.http）。
 * Key 由 App 从 BuildConfig 传进来；本模块不读文件里的 Key，也不打日志输出 Key。
 */

/** 一条 OpenAI 兼容的 Chat Completions 通道。[baseUrl] 形如 "https://host/v1"，请求发到 "$baseUrl/chat/completions"。 */
data class LlmEndpoint(
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
) {
    override fun toString(): String = "LlmEndpoint(name=$name, baseUrl=$baseUrl, model=$model)" // 不打印 Key
}

data class ExplainRequest(
    /** 当前局面 FEN（讲解针对的局面）。 */
    val fen: String,
    /** 要讲的问题，中文，例如 "为什么 h3 不好？" 或 "它走 Bc5 想干什么？"。 */
    val question: String,
    /** :coach 的 Explain.factsJson(...) 输出。 */
    val factsJson: String,
    /** Stockfish 主要变化，SAN 空格分隔，例如 ["Nf3 Nc6 Bb5", "d4 exd4"]；可空。 */
    val engineLines: List<String> = emptyList(),
    /**
     * 回复里允许出现的 SAN。由调用方给出（= factsJson 和 engineLines 里出现过的合法 SAN）。
     * 回复里出现任何不在集合里的 SAN 视为幻觉，整条回复作废。
     */
    val allowedSan: Set<String>,
    /** 人方颜色，"white" / "black"，提示词里用来称呼"你"。 */
    val viewer: String,
    /** SHORT = 一两句讲解（≤ 200 字）；PLAN = 提示的"为什么"，分"这一步 / 目标 / 接下来"三段（≤ 360 字）。 */
    val style: ExplainStyle = ExplainStyle.SHORT,
)

enum class ExplainStyle { SHORT, PLAN }

sealed interface ExplainResult {
    /** [text] 已通过校验；[endpoint] 是实际回答的通道名（缓存命中时为原通道名）。 */
    data class Ok(val text: String, val endpoint: String, val fromCache: Boolean) : ExplainResult

    /**
     * 用不了，调用方改用模板讲解。[reason]：
     * "offline"（所有通道都连不上或超时）、"http_<code>"、"empty"、"hallucination"（出现了不允许的 SAN）、
     * "too_long"（超过 200 字）、"no_endpoint"（没有配置 Key）。多条通道都失败时给最后一条的原因。
     */
    data class Fallback(val reason: String) : ExplainResult
}

/**
 * 讲解客户端。
 * - 按 [endpoints] 顺序尝试：第一条失败（连不上、超时、非 200、空回复、校验不过）就试下一条。
 * - 流式请求（stream=true，SSE）；[timeoutMs] 是**整次调用**的总时限（所有通道合计），到点立即返回 Fallback("offline")。
 * - 结果校验通过才缓存。缓存键 = SHA-256(model + 完整提示词)；内存 LRU 64 条，[cacheDir] 非空时同时写文件（每条一个文件）。
 * - apiKey 为空的通道直接跳过；全部为空返回 Fallback("no_endpoint")，不发请求。
 * - 线程安全；[explain] 可以被取消（协程取消时断开连接）。
 */
class LlmClient(
    private val endpoints: List<LlmEndpoint>,
    private val cacheDir: File? = null,
    private val timeoutMs: Long = 15_000,
    private val transport: HttpTransport = UrlConnectionTransport(),
) {
    private val impl = Explainer(endpoints, cacheDir, timeoutMs, transport)

    suspend fun explain(request: ExplainRequest): ExplainResult = impl.explain(request)
}

/** 可替换的 HTTP 层（测试用假实现）。返回 SSE 的逐行文本；非 200 抛 [HttpStatusException]。 */
interface HttpTransport {
    /** POST JSON，返回响应体的行序列（调用方逐行读，读完或取消时关闭）。 */
    suspend fun postStream(url: String, headers: Map<String, String>, body: String, readTimeoutMs: Long): Sequence<String>
}

class HttpStatusException(val code: Int, message: String) : Exception(message)

/** 默认实现：HttpURLConnection。 */
class UrlConnectionTransport : HttpTransport {
    override suspend fun postStream(
        url: String,
        headers: Map<String, String>,
        body: String,
        readTimeoutMs: Long,
    ): Sequence<String> = TransportIo.postStream(url, headers, body, readTimeoutMs)
}

/** 提示词。单独公开，方便测试和调整。 */
object Prompts {
    /** 系统提示：面向国际象棋初学者的中文教练；≤ 3 句、≤ 120 个汉字；只能用输入里出现过的着法（原样写 SAN）；不写分数数字；不编造棋子位置。 */
    fun system(): String = PromptText.system()

    fun system(style: ExplainStyle): String = PromptText.system(style)

    /** 用户消息：把 [ExplainRequest] 的各项拼成结构化文本。 */
    fun user(request: ExplainRequest): String = PromptText.user(request)
}

/** 防幻觉校验。 */
object SanGuard {
    /**
     * 从中文文本里找出所有着法记号：带棋子字母的（"Nf3"、"Qxf7#"）、带吃子的（"exd5"）、易位（"O-O"、"O-O-O"）、
     * 升变（"e8=Q"）、带 +/# 的兵步（"d5+"）。**单独的格子名（"e4"、"f7"）不算着法**，由 [squareTokens] 另外处理。
     * 只认 ASCII 记号，前后不能紧挨字母或数字（"Nf3" 算，"ANf3x" 不算）。
     */
    fun sanTokens(text: String): List<String> = SanGrammar.sanTokens(text)

    /** 文本里单独出现的格子名（a1～h8，前后不紧挨字母数字），不含已经属于 [sanTokens] 的部分。 */
    fun squareTokens(text: String): List<String> = SanGrammar.squareTokens(text)

    /**
     * 校验通过 = 所有着法记号（去掉 + # ! ? 后比较）都在 [allowedSan] 里（同样去掉这些符号后比较），
     * 并且所有单独的格子名都在 [allowedSquares] 里。
     * [LlmClient] 调用时 allowedSquares = FEN 里有子的格 ∪ allowedSan 里出现的格 ∪ factsJson 里出现的格。
     */
    fun isClean(text: String, allowedSan: Set<String>, allowedSquares: Set<String>): Boolean =
        SanGrammar.isClean(text, allowedSan, allowedSquares)
}
