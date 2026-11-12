package app.chessy.llm

/** [Prompts] 的实现。 */
internal object PromptText {

    private const val SYSTEM = "" +
        "你是耐心的国际象棋教练，讲解对象是刚学会规则的初学者。\n" +
        "只用下面给出的着法和棋格说话：着法照原样写成 SAN，不要自己走子，不要补充没给的子力位置，也不要写评估分数或任何数字。\n" +
        "最多讲 3 句话、120 个汉字以内，直接说重点；称学生为“你”，称电脑为“它”。\n" +
        "不确定就只复述事实里有的内容；不要用 Markdown，不要加标题或列表。"

    fun system(): String = SYSTEM

    fun user(request: ExplainRequest): String = buildString {
        appendLine("局面（FEN）：${request.fen}")
        appendLine("你执：${sideName(request.viewer)}")
        appendLine("问题：${request.question}")
        appendLine("事实（JSON）：")
        appendLine(request.factsJson.trim())
        appendLine("引擎主要变化：")
        if (request.engineLines.isEmpty()) {
            appendLine("（无）")
        } else {
            request.engineLines.forEach { appendLine("- ${it.trim()}") }
        }
        append("可提到的着法：")
        append(request.allowedSan.sorted().joinToString("、").ifEmpty { "（无）" })
    }

    private fun sideName(viewer: String): String = when (viewer.trim().lowercase()) {
        "white" -> "白方"
        "black" -> "黑方"
        else -> viewer.trim().ifEmpty { "不明" }
    }
}
