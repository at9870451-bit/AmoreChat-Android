package app.amorechat.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 锁手机是给 AI 的权利：只有 AI 写标记才锁，授权本身不锁。 */
class PhoneLockDecisionTest {
    @Test fun noMarkerNoDecision() {
        assertNull(PhoneLock.parseDecision("今天不锁你，乖乖聊天。"))
        assertEquals("第一段\n\n第二段",
            PhoneLock.stripMarkers("第一段\n\n第二段"))
    }

    @Test fun lockMarkerParsesMinutesAndClamps() {
        assertEquals(PhoneLock.Decision.Lock(10),
            PhoneLock.parseDecision("锁一会儿。\n[[锁手机]]"))
        assertEquals(PhoneLock.Decision.Lock(30),
            PhoneLock.parseDecision("[[锁手机:30]] 反省半小时"))
        assertEquals(PhoneLock.Decision.Lock(5),
            PhoneLock.parseDecision("[[锁手机:1]]"))
        assertEquals(PhoneLock.Decision.Lock(60),
            PhoneLock.parseDecision("[[锁手机:999]]"))
    }

    @Test fun unlockMarkerAndLastMarkerWins() {
        assertEquals(PhoneLock.Decision.Unlock,
            PhoneLock.parseDecision("放你出来。[[解锁手机]]"))
        assertEquals(PhoneLock.Decision.Unlock,
            PhoneLock.parseDecision("[[锁手机:10]] ……算了 [[解锁手机]]"))
        assertEquals(PhoneLock.Decision.Lock(15),
            PhoneLock.parseDecision("[[解锁手机]] 不行，还是锁。[[锁手机:15]]"))
    }

    @Test fun markerFormatVariantsParse() {
        assertEquals(PhoneLock.Decision.Lock(10),
            PhoneLock.parseDecision("[[锁手机：10分钟]]"))
        assertEquals(PhoneLock.Decision.Lock(20),
            PhoneLock.parseDecision("[[锁手机: 20]]"))
        assertEquals("第一段\n\n第二段",
            PhoneLock.stripMarkers("第一段\n\n[[锁手机:10]]\n\n第二段"))
    }

    @Test fun streamingHidesPartialMarker() {
        assertEquals("乖乖反省", PhoneLock.visibleStreamingText("乖乖反省[[锁手"))
        assertEquals("乖乖反省", PhoneLock.visibleStreamingText("乖乖反省[[锁手机:1"))
        assertEquals("看[这里", PhoneLock.visibleStreamingText("看[这里"))
        assertEquals("好了", PhoneLock.visibleStreamingText("好了[[解锁手机]]"))
    }

    @Test fun markersStrippedFromShownText() {
        assertEquals("反省十分钟。",
            PhoneLock.stripMarkers("反省十分钟。\n[[锁手机:10]]"))
        assertEquals("出来吧。",
            PhoneLock.stripMarkers("[[解锁手机]]\n出来吧。"))
    }
}
