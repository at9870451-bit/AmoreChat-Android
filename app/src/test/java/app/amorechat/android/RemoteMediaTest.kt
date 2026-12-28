package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test

class RemoteMediaTest {
    @Test fun capabilitiesPreferInterfaceOverName() {
        val profile = ModelProfile(name = "普通", baseUrl = "https://example.invalid/v1",
            model = "plain-chat", thinking = false, search = false,
            capabilities = listOf("vision", "tts", "web_search", "reasoning"))
        assertEquals(listOf("图片", "音色", "搜索", "推理"), modelCapabilityLabels(profile))
    }

    @Test fun capabilitiesFallBackToModelName() {
        val image = ModelProfile(name = "生图", baseUrl = "https://example.invalid/v1",
            model = "gpt-image-1", thinking = false, search = false)
        assertTrue(modelCapabilityLabels(image).contains("图片"))
        val voice = ModelProfile(name = "语音", baseUrl = "https://example.invalid/v1",
            model = "cosyvoice-tts", thinking = false, search = false)
        assertTrue(modelCapabilityLabels(voice).contains("音色"))
    }

    @Test fun extractImageUrlsFromReply() {
        val urls = extractImageUrls("看图 ![猫](https://example.com/cat.png) 和 https://example.com/dog.jpg?w=1")
        assertEquals(listOf("https://example.com/cat.png", "https://example.com/dog.jpg?w=1"), urls)
    }

    @Test fun enabledWorldBooksAllInjectedWithoutTruncation() {
        val books = (1..20).map { WorldBook(name = "书$it", content = "内容$it", enabled = true) } +
            WorldBook(name = "关键词书", content = "关键词内容", enabled = true,
                keywords = "龙", constant = false)
        val text = ContextLibrary(worldBooks = books)
            .injectionText("无关问题", emptyList(), "now", 0L)
        assertNotNull(text)
        (1..20).forEach { assertTrue(text!!.contains("内容$it")) }
        assertTrue(text!!.contains("关键词内容"))
    }

    @Test fun personaVoiceAndProactiveRoundTrip() {
        val persona = PersonaProfile(name = "人设", voiceId = "female",
            proactiveVoice = true, proactiveVoiceFrequency = ProactiveFrequency.ALWAYS,
            proactiveImage = true, proactiveImageFrequency = ProactiveFrequency.OFTEN)
        val decoded = ContextLibrary.decode(
            ContextLibrary(personas = listOf(persona), selectedPersonaId = persona.id).encode())
        val restored = decoded.selectedPersona!!
        assertEquals("female", restored.voiceId)
        assertTrue(restored.proactiveVoice)
        assertEquals(ProactiveFrequency.ALWAYS, restored.proactiveVoiceFrequency)
        assertTrue(restored.proactiveImage)
        assertEquals(ProactiveFrequency.OFTEN, restored.proactiveImageFrequency)
    }
}
