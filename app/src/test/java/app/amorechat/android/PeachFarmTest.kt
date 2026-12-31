package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix37 蜜桃农场 C+++Kotlin：模型决策解析 + HUD 解码（引擎玩法/存档在 C++ 核心自测 tests/selftest.cpp）。 */
class PeachFarmTest {
    @Test fun decisionParsesSayAndAction() {
        val decision = parsePeachFarmDecision("""{"say":"来啦","action":"follow"}""")
        assertEquals("来啦", decision?.say)
        assertEquals("follow", decision?.action)
        assertNull(decision?.moveX)
    }

    @Test fun decisionToleratesFencesAndProse() {
        val decision = parsePeachFarmDecision(
            "好的\n```json\n{\"say\":\"去喂鸡\",\"action\":\"feed\"}\n```")
        assertEquals("去喂鸡", decision?.say)
        assertEquals("feed", decision?.action)
    }

    @Test fun decisionActionOnlyAndSayOnly() {
        assertEquals("sleep", parsePeachFarmDecision(
            """{"say":"","action":"sleep"}""")?.action)
        val sayOnly = parsePeachFarmDecision("""{"say":"嗯","action":"dance"}""")
        assertEquals("嗯", sayOnly?.say)
        assertNull(sayOnly?.action) // 协议外 action 不下发
    }

    @Test fun decisionMoveNeedsBothCoords() {
        val move = parsePeachFarmDecision(
            """{"say":"","action":"idle","x":3.5,"z":-2}""")
        assertEquals(3.5, move?.moveX ?: 0.0, 0.0)
        assertEquals(-2.0, move?.moveZ ?: 0.0, 0.0)
        assertNull(parsePeachFarmDecision(
            """{"say":"走","action":"idle","x":3}""")?.moveX)
    }

    @Test fun decisionRejectsGarbageAndEmpty() {
        assertNull(parsePeachFarmDecision("我去干活啦"))
        assertNull(parsePeachFarmDecision("""{"say":"","action":""}"""))
        assertNull(parsePeachFarmDecision("""{"say":null,"action":null}"""))
        assertNull(parsePeachFarmDecision(""))
    }

    @Test fun allProtocolActionsAccepted() {
        for (action in listOf("farm", "feed", "home", "sit", "sleep", "follow", "idle"))
            assertEquals(action, parsePeachFarmDecision(
                """{"say":"","action":"$action"}""")?.action)
    }

    @Test fun decisionPromptCarriesTriggerStateAndDialogue() {
        val messages = peachFarmDecisionMessages(
            trigger = "player", taName = "小桃", near = true,
            taState = JSONObject("""{"x":1,"z":2,"action":"farm","coins":9,"day":4}"""),
            dialogue = listOf("用户" to "你在哪"),
        )
        assertEquals(2, messages.size)
        assertTrue(messages[0].content.contains("\"say\""))
        assertTrue(messages[0].content.contains("follow"))
        assertTrue(messages[1].content.contains("金币 9"))
        assertTrue(messages[1].content.contains("第 4 天"))
        assertTrue(messages[1].content.contains("用户：你在哪"))
        assertTrue(messages[1].content.contains("就在你身边"))
        val enter = peachFarmDecisionMessages(
            trigger = "enter", taName = "小桃", near = false,
            taState = null, dialogue = emptyList())
        assertTrue(enter[1].content.contains("刚刚来到蜜桃农场"))
    }
    @Test fun hudDecodesFromNative() {
        val floats = floatArrayOf(77f, 2f, 8.5f, 3f, 0.46f, 0.35f, 1f, 1f, 1f, 0f)
        val hud = farmHudFromNative(floats, "浇水", "草莓", "种下草莓啦", "来啦", false)
        assertEquals(77, hud.coins)
        assertEquals(2, hud.day)
        assertEquals("浇水", hud.actionLabel)
        assertEquals("草莓", hud.seedLabel)
        assertEquals("来啦", hud.bubble)
        assertTrue(hud.bubbleVisible)
        assertTrue(hud.nearTa)
        val empty = farmHudFromNative(floats, "", "玉米", "", "", true)
        assertNull(empty.actionLabel)
        assertNull(empty.toast)
        assertTrue(empty.firstPerson)
        assertTrue(!empty.vista)
        assertTrue(hud.vista)
        val near = farmHudFromNative(floats, "", "葡萄", "", "", false, vista = false)
        assertTrue(!near.vista && !near.firstPerson)
        assertEquals("葡萄", near.seedLabel)
    }
}
