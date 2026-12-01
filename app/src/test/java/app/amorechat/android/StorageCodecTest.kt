package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Pure envelope-payload tests; Android Keystore/AtomicFile need device instrumentation in CI. */
class StorageCodecTest {
    @Test fun encryptedPayloadCodecKeepsExactAccountIntegersAndFlags() {
        val session = AuthSession("SYNTHETIC_TOKEN_NOT_A_CREDENTIAL", "SYNTHETIC_REFRESH", Long.MAX_VALUE,
            Account(Long.MAX_VALUE, "synthetic", Long.MIN_VALUE, "synthetic-code", Int.MAX_VALUE, false), true, true)
        val encoded = SecretCodec.encode(session)
        val parsed = Wire.obj(Wire.parse(encoded.toString().toByteArray(), 1024 * 1024))
        assertEquals(session, SecretCodec.decode(parsed))
        assertFalse(encoded.has("password"))
        assertFalse(encoded.getJSONObject("account").has("password"))
    }
    @Test fun nullRefreshTokenRoundTrips() {
        val s = AuthSession("synthetic", null, 0, Account(1, "synthetic", 0, "", 0))
        assertEquals(s, SecretCodec.decode(SecretCodec.encode(s)))
    }
    @Test fun malformedPayloadHasNoRawParserMessageOrCause() {
        try {
            Wire.safe("secret_unavailable") { SecretCodec.decode(JSONObject("""{"token":"RAW_SYNTHETIC_TOKEN","account":{"inviteCount":9223372036854775807}}""")) }
            fail("expected AppFailure")
        } catch (e: AppFailure) {
            assertFalse(e.message.contains("RAW_SYNTHETIC_TOKEN"))
            assertNull(e.cause)
        }
    }
}
