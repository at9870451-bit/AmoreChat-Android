package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import java.util.Locale

/** No production URL is fetched, no WebView/account/chat/ZIP fixture is read. */
class SettingsPolicyTest {
    @Test fun languageSelectionAndSystemResolution() {
        assertEquals("zh-Hans", Localization.resolve("system", Locale.forLanguageTag("zh-CN")))
        assertEquals("zh-Hant", Localization.resolve("system", Locale.forLanguageTag("zh-HK")))
        assertEquals("zh-Hant", Localization.resolve("system", Locale.forLanguageTag("zh-Hant-US")))
        assertEquals("zh-Hans", Localization.resolve("system", Locale.FRENCH))
        assertEquals("en", Localization.resolve("en", Locale.CHINESE))
        assertEquals("system", Localization.normalize("unknown"))
        assertEquals("Settings", Localization.translate("设置", "en"))
        assertEquals("設定", Localization.translate("设置", "zh-Hant"))
        assertEquals("not-a-ui-key", Localization.translate("not-a-ui-key", "en"))
    }
    @Test fun anonymousCacheOriginAndTimeBoundaries() {
        val now = 1_800_000_000_000L
        assertTrue(BackgroundRefreshPolicy.usable(BACKEND_ORIGIN, now, now))
        assertTrue(BackgroundRefreshPolicy.usable(BACKEND_ORIGIN, now - BackgroundRefreshPolicy.MAX_AGE_MS, now))
        assertFalse(BackgroundRefreshPolicy.usable(BACKEND_ORIGIN, now - BackgroundRefreshPolicy.MAX_AGE_MS - 1, now))
        assertFalse(BackgroundRefreshPolicy.usable(BACKEND_ORIGIN, now + 300_001, now))
        assertFalse(BackgroundRefreshPolicy.usable("https://example.invalid", now, now))
        assertFalse(BackgroundRefreshPolicy.usable(BACKEND_ORIGIN, 0, now))
    }
    @Test fun officialBridgeRequiresOriginAndMainFrame() {
        val origin = DeepSeekWebImportPolicy.ORIGIN
        assertTrue(DeepSeekWebImportPolicy.accepts("$origin/chat", origin, true))
        assertFalse(DeepSeekWebImportPolicy.accepts(origin, origin, false))
        listOf("http://chat.deepseek.com", "https://chat.deepseek.com.evil.invalid", "https://chat.deepseek.com.",
            "https://user@chat.deepseek.com", "https://chat.deepseek.com:444").forEach {
            assertFalse(DeepSeekWebImportPolicy.accepts(origin, it, true))
        }
    }
    @Test fun boundedSyntheticTransferRejectsReorderAndReplay() {
        val now = 100L
        val bytes = ByteArray(26).apply { this[0] = 0x50; this[1] = 0x4b; this[2] = 3; this[3] = 4 }
        val transfer = DeepSeekArchiveTransfer("synthetic", now)
        transfer.begin(bytes.size, now)
        val data = Base64.getEncoder().encodeToString(bytes)
        assertThrows(IllegalArgumentException::class.java) { transfer.chunk(1, 0, data, now) }
        assertThrows(IllegalArgumentException::class.java) { transfer.chunk(0, 1, data, now) }
        transfer.chunk(0, 0, data, now)
        assertArrayEquals(bytes, transfer.finish(now))
        assertThrows(IllegalArgumentException::class.java) { transfer.finish(now) }
    }
    @Test fun rejectsOversizeInvalidBase64AndExpiredOperation() {
        val transfer = DeepSeekArchiveTransfer("synthetic", 0)
        assertThrows(IllegalArgumentException::class.java) { transfer.begin(DeepSeekWebImportPolicy.MAX_BYTES + 1, 0) }
        transfer.begin(null, 0)
        assertThrows(IllegalArgumentException::class.java) { transfer.chunk(0, 0, "!!!!", 0) }
        assertThrows(IllegalArgumentException::class.java) { transfer.chunk(0, 0, "A".repeat(65_540), 0) }
        assertThrows(IllegalArgumentException::class.java) { transfer.checkTime(DeepSeekWebImportPolicy.DEADLINE_MS + 1) }
        transfer.discard()
    }
    @Test fun imagesOnlyAllowPublicPaths() {
        val path = "/api/v1/public/help-image/00000000-0000-0000-0000-000000000000.png"
        assertTrue(allowsPublicHelpImage(BACKEND_ORIGIN + path))
        assertFalse(allowsPublicHelpImage("https://example.invalid$path"))
        assertFalse(allowsPublicHelpImage(BACKEND_ORIGIN + path + "?token=synthetic"))
        assertFalse(allowsPublicHelpImage(BACKEND_ORIGIN + "/api/v1/auth/me"))
        assertFalse(allowsPublicHelpImage(BACKEND_ORIGIN + path.replace("help-image", "../help-image")))
    }
}
