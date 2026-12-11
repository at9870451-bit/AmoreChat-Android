package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OperitThemeTest {
    @Test fun sparseMapsAndUnknownFieldsSurviveEdits() {
        val original=ThemeCodec.parseObject(JSONObject("""{"future":{"keep":42},"operit":{"booleans":{"use_system_theme":false},"futureGroup":{"keep":true}},"user_bubble":{"bg":"#112233"}}"""))
        val updated=original.operitSet("theme_mode","dark").operitSet("custom_primary_color",0x80FF0000.toInt())
        assertFalse(updated.operit.b("use_system_theme"))
        assertEquals("dark",updated.operit.s("theme_mode"))
        assertEquals("#FF000080",updated.operit.color("custom_primary_color"))
        assertEquals(42,updated.toJson().getJSONObject("future").getInt("keep"))
        assertTrue(updated.toJson().getJSONObject("operit").getJSONObject("futureGroup").getBoolean("keep"))
        assertEquals("#112233",original.userBubble.bg)
        assertFalse(original.toJson().getJSONObject("operit").has("strings"))
    }
    @Test fun draftDiscardResetAndSaveAreIsolated() {
        val baseline=ThemeConfig().operitSet("custom_chat_title","existing title")
            .operitSet("custom_ai_avatar_uri","owned-ai").operitSet("custom_user_avatar_uri","owned-user")
            .operitSet("custom_primary_color",0xFF123456.toInt())
        val draft=OperitThemeDraft(baseline)
        draft.draft=draft.draft.operitSet("chat_input_floating",true)
        assertTrue(draft.dirty)
        assertFalse(baseline.operit.b("chat_input_floating"))
        draft.discard();assertEquals(baseline,draft.draft);assertFalse(draft.dirty)
        draft.reset();assertTrue(draft.dirty)
        assertEquals("existing title",draft.draft.operit.s("custom_chat_title"))
        assertEquals("owned-ai",draft.draft.operit.s("custom_ai_avatar_uri"))
        assertEquals("",draft.draft.operit.s("custom_user_avatar_uri"))
        assertNull(draft.draft.operit.i("custom_primary_color"))
        draft.saved();assertFalse(draft.dirty)
    }
    @Test fun pickerTicketsCannotModifyDifferentTargetsOrDisposedDrafts() {
        val first=OperitThemeSession("persona-A",ThemeConfig())
        val second=OperitThemeSession("persona-B",ThemeConfig())
        val ticket=first.ticket("background_image_uri","image")
        assertTrue(first.accepts(ticket));assertFalse(second.accepts(ticket))
        first.reset();assertFalse(first.accepts(ticket))
        val next=first.ticket("custom_font_path","font")
        first.close();assertFalse(first.accepts(next))
    }
    @Test fun glassAndImagesAreMutuallyExclusiveAndResetKeepsFutureKeys() {
        var config=ThemeConfig().operitSet("bubble_user_use_image",true)
        config=config.operitSet("bubble_user_bubble_water_glass",true)
        assertFalse(config.operit.b("bubble_user_use_image"))
        config=config.operitSet("bubble_user_bubble_liquid_glass",true)
        assertFalse(config.operit.b("bubble_user_bubble_water_glass"))
        config=config.operitSet("bubble_user_use_image",true)
        assertFalse(config.operit.b("bubble_user_bubble_liquid_glass"))
        val unknown=ThemeCodec.parseObject(JSONObject("""{"operit":{"booleans":{"future":true},"futureGroup":{"keep":42}}}"""))
        val reset=unknown.operitReset().toJson().getJSONObject("operit")
        assertTrue(reset.getJSONObject("booleans").getBoolean("future"))
        assertEquals(42,reset.getJSONObject("futureGroup").getInt("keep"))
    }
    @Test fun referencedResourcesInUnknownFieldsAndArraysAreNotDeleted() {
        val ref="operitasset://00000000-0000-4000-8000-000000000001.png"
        val other="operitasset://00000000-0000-4000-8000-000000000002.png"
        val config=ThemeCodec.parseObject(JSONObject().put("unknown",org.json.JSONArray().put(ref)))
        assertEquals(setOf(ref),operitAssetReferences(config))
        assertEquals(setOf(other),operitUnreferenced(setOf(ref,other),listOf(config)))
    }
}
