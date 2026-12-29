package app.amorechat.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix29：人设里关掉语音输出后，全局 AI语音回复开着也不输出语音。 */
class PersonaVoiceOutputTest {
    private val off = PersonaProfile(name = "关", proactiveVoice = false)
    private val on = PersonaProfile(name = "开", proactiveVoice = true,
        proactiveVoiceFrequency = ProactiveFrequency.OCCASIONAL)

    @Test fun personaOffNeverVoicesEvenWhenGlobalOn() {
        assertFalse(personaVoiceHit(off, globalEveryReply = true, roll = 0.0))
        assertFalse(personaVoiceHit(off, globalEveryReply = false, roll = 0.0))
        assertFalse(personaVoiceOutputAllowed(off))
    }

    @Test fun personaOnGlobalOnEveryReply() {
        assertTrue(personaVoiceHit(on, globalEveryReply = true, roll = 0.99))
        assertTrue(personaVoiceOutputAllowed(on))
    }

    @Test fun personaOnGlobalOffUsesFrequency() {
        assertTrue(personaVoiceHit(on, globalEveryReply = false, roll = 0.1))
        assertFalse(personaVoiceHit(on, globalEveryReply = false, roll = 0.9))
    }

    @Test fun noPersonaFollowsGlobal() {
        assertTrue(personaVoiceHit(null, globalEveryReply = true, roll = 0.99))
        assertFalse(personaVoiceHit(null, globalEveryReply = false, roll = 0.0))
        assertTrue(personaVoiceOutputAllowed(null))
    }
}
