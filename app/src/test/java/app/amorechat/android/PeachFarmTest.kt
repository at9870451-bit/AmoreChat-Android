package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix35 蜜桃农场：桥命令字段与模型决策解析（协议逐项核对）。 */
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

    @Test fun initCommandCarriesNameColorAndSave() {
        val init = peachFarmInitCommand("小桃", "#E83E7E", """{"coins":42,"day":3}""")
        assertEquals("init", init.getString("type"))
        assertEquals("小桃", init.getString("taName"))
        assertEquals("#E83E7E", init.getString("taColor"))
        assertEquals(42, init.getJSONObject("save").getInt("coins"))
        assertEquals(3, init.getJSONObject("save").getInt("day"))
    }

    @Test fun initCommandSaveNullWhenMissingOrBroken() {
        assertTrue(peachFarmInitCommand("TA", "#FF5C9A", null).isNull("save"))
        assertTrue(peachFarmInitCommand("TA", "#FF5C9A", "").isNull("save"))
        assertTrue(peachFarmInitCommand("TA", "#FF5C9A", "{broken").isNull("save"))
        // save 是字符串时原样下发字符串。
        assertEquals("abc", peachFarmInitCommand("TA", "#FF5C9A", "\"abc\"")
            .getString("save"))
    }

    @Test fun sayMoveActionVoiceCommandsMatchProtocol() {
        val say = peachFarmSayCommand("你好")
        assertEquals("say", say.getString("type"))
        assertEquals("你好", say.getString("text"))

        val move = peachFarmMoveToCommand(1.5, -2.5)
        assertEquals("moveTo", move.getString("type"))
        assertEquals(1.5, move.getDouble("x"), 0.0)
        assertEquals(-2.5, move.getDouble("z"), 0.0)

        val action = peachFarmActionCommand("farm")
        assertEquals("action", action.getString("type"))
        assertEquals("farm", action.getString("action"))

        assertTrue(peachFarmVoiceStateCommand(true).getBoolean("speaking"))
        assertFalse(peachFarmVoiceStateCommand(false).getBoolean("speaking"))
        assertEquals("voiceState",
            peachFarmVoiceStateCommand(true).getString("type"))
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
    }
}
