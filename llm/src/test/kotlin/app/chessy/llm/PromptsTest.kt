package app.chessy.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PromptsTest {

    @Test
    fun systemPromptStatesTheRules() {
        val system = Prompts.system()

        assertTrue(system.contains("教练"))
        assertTrue(system.contains("初学者"))
        assertTrue(system.contains("3 句"))
        assertTrue(system.contains("120 个汉字"))
        assertTrue(system.contains("SAN"))
        assertTrue(system.contains("不要用 Markdown"))
        assertTrue(system.contains("你"))
        assertTrue(system.contains("它"))
    }

    @Test
    fun userPromptListsEveryInput() {
        val request = sampleRequest()
        val user = Prompts.user(request)

        assertTrue(user.contains(request.fen))
        assertTrue(user.contains(request.question))
        assertTrue(user.contains(request.factsJson))
        assertTrue(user.contains("Nf3 Nc6 Bb5"))
        assertTrue(user.contains("白方"))
        request.allowedSan.forEach { san -> assertTrue(user.contains(san), "缺少着法 $san") }
    }

    @Test
    fun blackViewerAndNoEngineLines() {
        val user = Prompts.user(
            sampleRequestSafe().copy(viewer = "black", engineLines = emptyList()),
        )

        assertTrue(user.contains("黑方"))
        assertTrue(user.contains("（无）"))
    }

    private fun sampleRequestSafe() = sampleRequest()
}
