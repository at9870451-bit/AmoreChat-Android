package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class ContextJsonTest {
    @Test fun parsesCharacterCardV2() {
        val raw = """{"spec":"chara_card_v2","data":{"name":"合成角色","description":"简介","personality":"冷静","scenario":"房间","first_mes":"你好","system_prompt":"系统","post_history_instructions":"指令"}}"""
        val p = ContextJson.persona(raw)!!
        assertEquals("合成角色", p.name)
        assertEquals("简介", p.description)
        assertTrue(p.basic.contains("性格：冷静"))
        assertTrue(p.basic.contains("场景：房间"))
        assertEquals("系统", p.systemPrompt)
        assertEquals("指令", p.instruction)
    }
    @Test fun parsesWorldBookEntriesAndSkipsDisabledJsonRaw() {
        val raw = """{"name":"合成世界","entries":{"0":{"comment":"地点","key":["城"],"content":"城的描述"},"1":{"comment":"人物","key":"甲","content":"甲的描述"}}}"""
        val (name, text) = ContextJson.world(raw, "fallback")
        assertEquals("合成世界", name)
        assertTrue(text.contains("## 地点"))
        assertTrue(text.contains("触发词：城"))
        assertTrue(text.contains("城的描述"))
        assertTrue(text.contains("## 人物"))
        assertFalse(text.contains("\"entries\""))
    }
    @Test fun marketReadableUsesStructuredText() {
        val raw = """{"name":"角色","description":"说明","system_prompt":"系统"}"""
        val text = ContextJSONForTest.readable(raw)
        assertTrue(text.contains("名称：角色"))
        assertTrue(text.contains("系统提示词"))
        assertFalse(text.contains("\"name\""))
    }
}
private object ContextJSONForTest { fun readable(raw: String) = ContextJson.readable(raw) }
