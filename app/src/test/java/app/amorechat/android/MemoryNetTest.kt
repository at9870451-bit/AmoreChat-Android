package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class MemoryNetTest {
    private fun session(vararg rows: Pair<String, String>) = ChatSession(
        id = "s1", updatedAt = 1_000_000L, personaId = "p1",
        messages = rows.mapIndexed { i, (role, text) ->
            ChatMessage(id = "m$i", role = role, content = text,
                createdAt = 1_000_000L + i * 1000L)
        })

    @Test fun buildsNodesAndEdges() {
        val net = MemoryNet.build(listOf(session(
            "user" to "我答应明天给你带「草莓蛋糕」，说好了。",
            "assistant" to "你欠我一顿饭，还记得吗？",
            "user" to "我最喜欢草莓蛋糕，讨厌香菜。")), personaName = "江砚秋")
        assertTrue(net.nodes.any { it.kind == "who" && it.label == "江砚秋" })
        assertTrue(net.nodes.any { it.kind == "category" && it.label == "承诺" })
        assertTrue(net.memories.size >= 3)
        assertTrue(net.edges.any { it.label == "承诺" })
        assertTrue(net.nodes.any { it.kind == "keyword" && it.label == "草莓蛋糕" })
        // 边两端都必须是存在的节点。
        val ids = net.nodes.map { it.id }.toSet()
        assertTrue(net.edges.all { it.from in ids && it.to in ids })
    }

    @Test fun relevantRecallPrefersTopicAndImportance() {
        val s = session(
            "user" to "我答应下次给你买草莓蛋糕。",
            "user" to "昨天去了公园散步。",
            "assistant" to "上次那天去了海边。")
        val picked = MemoryNet.relevant("草莓蛋糕什么时候买", listOf(s), limit = 1)
        assertEquals(1, picked.size)
        assertTrue(picked.first().text.contains("草莓蛋糕"))
        val text = MemoryNet.injectionText("草莓蛋糕", listOf(s), "江砚秋")!!
        assertTrue(text.contains("记忆网"))
        assertTrue(text.contains("承诺"))
    }

    @Test fun htmlIsSelfContainedAndEscaped() {
        val html = MemoryNet.html(listOf(session(
            "user" to "我答应给你带</script><b>蛋糕</b>，说好了。")))
        assertTrue(html.contains("<canvas"))
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
        assertFalse(html.contains("</script><b>"))
        assertTrue(html.contains("记忆网"))
    }

    @Test fun memoryDoesNotCrossPersona() {
        val mine = session("user" to "我答应给你带草莓蛋糕。")
        val other = mine.copy(id = "s2", personaId = "p2", messages = listOf(
            ChatMessage(id = "x", role = "user", content = "我答应给你买秘密礼物。",
                createdAt = 2_000_000L)))
        val picked = MemoryNet.relevant("秘密礼物", listOf(mine, other), personaId = "p1")
        assertTrue(picked.none { it.text.contains("秘密礼物") })
        assertTrue(MemoryNet.html(listOf(mine, other), personaId = "p1")
            .contains("秘密礼物").not())
    }

    @Test fun autoCompressBeforeLimitAndFit() {
        val settings = SummarySettings(contextKi = 10, threshold = 1.0, byCount = false)
        // 阈值填 1 也在 85% 自动压缩，不等真超限。
        assertFalse(ContextCompactor.shouldGenerateSummary(settings, 8600, 0))
        assertTrue(ContextCompactor.shouldGenerateSummary(settings, 8800, 0))
        val rows = (0 until 20).map {
            ChatMessage(id = "m$it", role = if (it % 2 == 0) "user" else "assistant",
                content = "文".repeat(2000))
        }
        val fitted = ContextCompactor.fitToCapacity(rows, capacity = 4096, reserveTokens = 512)
        assertTrue(fitted.size < rows.size)
        assertEquals(rows.last().id, fitted.last().id)
        assertTrue(ContextCompactor.estimate(fitted) <= 4096 - 512 + 4000)
        // 不超限时原样返回。
        assertEquals(rows.take(2), ContextCompactor.fitToCapacity(rows.take(2), 1_000_000))
    }
}
