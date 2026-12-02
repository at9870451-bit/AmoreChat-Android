package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class LocalizationTest {
    @Test fun englishTraditionalAndSystemLanguageResolveImmediately() {
        assertEquals("zh-Hans",Localization.resolve("system",Locale.US))
        assertEquals("zh-Hant",Localization.resolve("system",Locale.TAIWAN))
        assertEquals("zh-Hans",Localization.resolve("system",Locale.CHINA))
        assertEquals("system",Localization.normalize("unknown"))
        assertEquals("Settings",Localization.translate("设置","en"))
        assertFalse(Localization.translate("设置","zh-Hant")=="设置")
        assertEquals("API Key",Localization.translate("API Key","en"))
    }
    @Test fun commonStaticLabelsTranslateWithoutRewritingUnknownUserText() {
        for(key in listOf("账号管理","数据管理","深度思考","智能搜索","复制完整消息","拍照","停止朗读","导出聊天备份")) {
            assertTrue(Localization.english.containsKey(key))
            assertTrue(Localization.traditional.containsKey(key))
            assertFalse(Localization.translate(key,"en")==key)
        }
        val userText="这是用户原文：Hello 🌏 $1234 /token/keep"
        assertEquals(userText,Localization.translate(userText,"en"))
        assertEquals(userText,Localization.translate(userText,"zh-Hant"))
    }
}
