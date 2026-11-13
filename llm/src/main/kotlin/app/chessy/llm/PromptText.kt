package app.chessy.llm

/** [Prompts] 的实现。 */
internal object PromptText {

    private const val SYSTEM = "" +
        "你是耐心的国际象棋教练，讲解对象是刚学会规则的初学者。\n" +
        "只用下面给出的着法和棋格说话：着法照原样写成 SAN，不要自己走子，不要补充没给的子力位置，也不要写评估分数或任何数字。\n" +
        "最多讲 3 句话、120 个汉字以内，直接说重点；称学生为“你”，称电脑为“它”。\n" +
        "不确定就只复述事实里有的内容；不要用 Markdown，不要加标题或列表。"

    private const val PLAN = "" +
        "你是耐心的国际象棋教练，学生大约 1200 分。学生点了“提示”，已经看到推荐的这一步，现在问为什么，想要一个全局观。\n" +
        "只用下面给出的着法和棋格说话：着法照原样写成 SAN，不要自己走子，不要补充没给的子力位置，也不要写评估分数。\n" +
        "严格分三行输出，每行以固定开头起头：\n" +
        "这一步：一两句，这步棋直接做了什么、为什么现在走。\n" +
        "目标：先点明现在是开局、中局还是残局，再说这个阶段你的目标和做法（开局讲出子、易位、中心和这个开局的思路；中局讲计划、攻哪里、换不换子；残局讲王怎么用、通路兵、怎么收官或守和）。两三句。\n" +
        "接下来：用一两句串起引擎主线后面几步的意图。\n" +
        "全部加起来 260 个汉字以内；称学生为“你”，称电脑为“它”；不要用 Markdown、标题或列表符号。\n" +
        "“参考讲解”是离线模板写的，事实可信但话生硬，请在它的基础上讲得更自然、更有条理。"

    fun system(): String = SYSTEM

    fun system(style: ExplainStyle): String = if (style == ExplainStyle.PLAN) PLAN else SYSTEM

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
