package app.amorechat.android

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * fix38 amore_core 下沉：公开行为与原 Kotlin 实现逐项一致。
 * JVM 单测无 native 库时走回退实现，真机走 C++，两条路同断言。
 */
class AmoreCoreTest {
    @Test fun tokenEstimateMatchesOriginalFormula() {
        assertEquals(0, ContextCompactor.tokens(""))
        assertEquals(1, ContextCompactor.tokens("hello"))
        assertEquals(6, ContextCompactor.tokens("你好世界"))
        assertEquals(1, ContextCompactor.tokens("a😀b"))
        assertEquals(250, ContextCompactor.tokens("a".repeat(1000)))
    }

    @Test fun summaryCleanStripsThinkPairsOnly() {
        assertEquals("正文", OperitSummaryPrompt.clean("<THINKING>x</Thinking>正文"))
        assertEquals("<think>未闭合", OperitSummaryPrompt.clean("<think>未闭合"))
        assertEquals("外</think>尾",
            OperitSummaryPrompt.clean("<think><think>内</think>外</think>尾"))
    }

    @Test fun markdownImportSplitsTurns() {
        val session = MarkdownHistory.session(
            "# 标题\n\n**用户**：你好\n助手: 回复\n", "chat.md", "s1") { "m$it" }
        assertEquals("标题", session.title)
        assertEquals(2, session.messages.size)
        assertEquals("user", session.messages[0].role)
        assertEquals("你好", session.messages[0].content)
        assertEquals("assistant", session.messages[1].role)
    }

    @Test fun latexPrepareSegments() {
        val prepared = LatexTextSugar.prepare("a \\(\\textcolor{#f00}{\\scriptsize 你好}\\) b")
        assertEquals(1, prepared.segments.size)
        val style = prepared.segments.values.single()
        assertEquals("你好", style.text)
        assertEquals(0.75f, style.scale)
    }

    @Test fun streamingHidesPartialMarker() {
        assertEquals("正文[", PhoneLock.visibleStreamingText("正文[[锁手"))
        assertEquals("正文[普通", PhoneLock.visibleStreamingText("正文[普通"))
    }
}
