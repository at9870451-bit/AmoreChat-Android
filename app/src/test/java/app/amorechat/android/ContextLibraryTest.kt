package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class ContextLibraryTest {
    private fun session(id: String, text: String, personaId: String = "") = ChatSession(
        id = id, messages = listOf(ChatMessage(role = "user", content = text)),
        personaId = personaId
    )

    @Test fun injectionUsesEnabledWorldBooksAndPersona() {
        val persona = PersonaProfile(
            name = "合成人设", basic = "基础设定", systemPrompt = "系统提示",
            instruction = "执行指令", memoryEnabled = true, recallPast = true,
            memoryCount = 2, worldBookCount = 2,
            globalInjectionType = GlobalInjectionType.TONE,
        )
        val library = ContextLibrary(
            personas = listOf(persona),
            worldBooks = listOf(
                WorldBook(name = "启用书", description = "简介", content = "可见世界内容", enabled = true),
                WorldBook(name = "停用书", content = "不可见内容", enabled = false),
            ),
            selectedPersonaId = persona.id,
        )
        val text = library.injectionText("龙", listOf(session("old", "关于龙的历史对话", persona.id)), "now", 0L)
        assertNotNull(text)
        assertTrue(text!!.contains("合成人设"))
        assertTrue(text.contains("人设（语气）"))
        assertTrue(text.contains("可见世界内容"))
        assertFalse(text.contains("不可见内容"))
        assertTrue(text.contains("关于龙的历史对话"))
    }

    @Test fun memoryAndCurrentTimeAreOptional() {
        val persona = PersonaProfile(name = "简版", memoryEnabled = false,
            appendTime = false, worldBookCount = 0)
        val library = ContextLibrary(personas = listOf(persona), selectedPersonaId = persona.id,
            worldBooks = listOf(WorldBook(name = "书", content = "内容")))
        val text = library.injectionText("问题", listOf(session("old", "旧对话")), "now", 1L)
        assertNotNull(text)
        assertFalse(text!!.contains("旧对话"))
        assertFalse(text.contains("当前时间"))
        // 启用的世界书每轮必注入：旧 worldBookCount=0 不再静默丢书。
        assertTrue(text.contains("内容"))
    }

    @Test fun corruptEntriesFailDecodeInsteadOfDropping() {
        assertTrue(ContextLibrary.decode("{\"personas\":[42]}").decodeFailed)
        assertTrue(ContextLibrary.decode("{\"worldBooks\":{}}").decodeFailed)
        assertTrue(ContextLibrary.decode(
            "{\"personas\":[{\"id\":\"a\"},{\"id\":\"a\"}]}").decodeFailed)
    }

    @Test fun encodeDecodeKeepsFieldsAndSelection() {
        val p = PersonaProfile(name = "保存人设", memoryEnabled = true, recallPast = true,
            memoryCount = 7, worldBookCount = 3, globalInjectionType = GlobalInjectionType.INSTRUCTION,
            autonomousChatEnabled = true, autonomousChatInterval = AutonomousInterval.HALF_HOUR,
            autonomousCustomMinutes = 45, autonomousChatCustomMinutes = 7,
            phoneLockEnabled = true,
            phoneLockAllowedPackages = listOf("com.tencent.mm", "com.example.app"))
        val library = ContextLibrary(listOf(p), listOf(WorldBook(name = "书", content = "正文", enabled = false)), p.id)
        val decoded = ContextLibrary.decode(library.encode())
        assertEquals(1, decoded.personas.size)
        assertEquals(p.id, decoded.selectedPersonaId)
        assertEquals(7, decoded.selectedPersona!!.memoryCount)
        assertEquals(GlobalInjectionType.INSTRUCTION, decoded.selectedPersona!!.globalInjectionType)
        assertTrue(decoded.selectedPersona!!.autonomousChatEnabled)
        assertEquals(AutonomousInterval.HALF_HOUR, decoded.selectedPersona!!.autonomousChatInterval)
        // 自定义间隔往返不丢，且盖过预设档位生效。
        assertEquals(45, decoded.selectedPersona!!.autonomousCustomMinutes)
        assertEquals(7, decoded.selectedPersona!!.autonomousChatCustomMinutes)
        assertEquals(45, decoded.selectedPersona!!.autonomousIntervalMinutes)
        assertEquals(7, decoded.selectedPersona!!.autonomousChatIntervalMinutes)
        assertTrue(decoded.selectedPersona!!.phoneLockEnabled)
        assertEquals(listOf("com.tencent.mm", "com.example.app"),
            decoded.selectedPersona!!.phoneLockAllowedPackages)
        assertFalse(decoded.worldBooks.single().enabled)
    }

    @Test fun customIntervalLabelAndClamp() {
        assertEquals("7分钟", autonomousIntervalLabel(7))
        assertEquals("2小时", autonomousIntervalLabel(120))
        assertEquals("1小时30分钟", autonomousIntervalLabel(90))
        assertEquals("2天", autonomousIntervalLabel(2880))
        // 没填自定义用预设；超上限钳到 7 天。
        assertEquals(180, PersonaProfile().autonomousChatIntervalMinutes)
        assertEquals(PersonaProfile.MAX_CUSTOM_MINUTES,
            PersonaProfile(autonomousChatCustomMinutes = 999999)
                .autonomousChatIntervalMinutes)
    }
}
