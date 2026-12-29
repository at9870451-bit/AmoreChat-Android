package app.amorechat.android

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundAppsTest {
    private val now = 1_000_000_000L

    @Test fun foregroundWins() {
        assertEquals(BackgroundAppStatus.Foreground,
            backgroundAppStatus(now - 60 * 60_000L, now, isForeground = true))
    }

    @Test fun activeWithinThirtyMinutesIsBackgroundOnline() {
        assertEquals(BackgroundAppStatus.BackgroundOnline,
            backgroundAppStatus(now - 30 * 60_000L, now, isForeground = false))
        assertEquals(BackgroundAppStatus.BackgroundOnline,
            backgroundAppStatus(now - 60_000L, now, isForeground = false))
    }

    @Test fun olderIsRecent() {
        assertEquals(BackgroundAppStatus.Recent,
            backgroundAppStatus(now - 31 * 60_000L, now, isForeground = false))
        assertEquals(BackgroundAppStatus.Recent,
            backgroundAppStatus(0L, now, isForeground = false))
    }
}
