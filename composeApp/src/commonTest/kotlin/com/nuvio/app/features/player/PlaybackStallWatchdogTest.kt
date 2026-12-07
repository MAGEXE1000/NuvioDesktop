package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackStallWatchdogTest {

    @Test
    fun `triggers startup stall fallback after 18s without position progress`() {
        val watchdog = PlaybackStallWatchdog()

        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(
                nowMs = 1_000L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 0L,
                initialLoadCompleted = false,
                isLocalOrPartyFollower = false,
                attemptsUsed = 0,
            ),
        )
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(
                nowMs = 18_999L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 0L,
                initialLoadCompleted = false,
                isLocalOrPartyFollower = false,
                attemptsUsed = 0,
            ),
        )
        assertEquals(
            StallWatchdogAction.FallbackToNextSource(isMidPlayback = false),
            watchdog.evaluate(
                nowMs = 19_000L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 0L,
                initialLoadCompleted = false,
                isLocalOrPartyFollower = false,
                attemptsUsed = 0,
            ),
        )
        // Does not re-trigger for the same ongoing stall.
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(
                nowMs = 25_000L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 0L,
                initialLoadCompleted = false,
                isLocalOrPartyFollower = false,
                attemptsUsed = 0,
            ),
        )
    }

    @Test
    fun `triggers mid-playback stall fallback after 22s buffering without advance`() {
        val watchdog = PlaybackStallWatchdog()
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(
                nowMs = 0L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 120_000L,
                initialLoadCompleted = true,
                isLocalOrPartyFollower = false,
                attemptsUsed = 1,
            ),
        )
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(
                nowMs = 21_500L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 120_100L,
                initialLoadCompleted = true,
                isLocalOrPartyFollower = false,
                attemptsUsed = 1,
            ),
        )
        assertEquals(
            StallWatchdogAction.FallbackToNextSource(isMidPlayback = true),
            watchdog.evaluate(
                nowMs = 22_000L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 120_100L,
                initialLoadCompleted = true,
                isLocalOrPartyFollower = false,
                attemptsUsed = 1,
            ),
        )
    }

    @Test
    fun `resets timer when position advances or playback pauses`() {
        val watchdog = PlaybackStallWatchdog()
        watchdog.evaluate(0L, true, true, 50_000L, true, false, 0)
        watchdog.evaluate(15_000L, true, true, 50_000L, true, false, 0)
        // Position advances by >= 250ms -> resets stall timer
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(16_000L, true, true, 51_000L, true, false, 0),
        )
        // Would have crossed 22s from t=0 if not reset
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(25_000L, true, true, 51_000L, true, false, 0),
        )
        // Pausing resets stall timer completely
        watchdog.evaluate(35_000L, false, true, 51_000L, true, false, 0)
        watchdog.evaluate(36_000L, true, true, 51_000L, true, false, 0)
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(50_000L, true, true, 51_000L, true, false, 0),
        )
    }

    @Test
    fun `never triggers for local files, party followers, or after max attempts`() {
        val watchdog = PlaybackStallWatchdog()
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(0L, true, true, 0L, false, true, 0),
        )
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(60_000L, true, true, 0L, false, true, 0),
        )
        assertEquals(
            StallWatchdogAction.None,
            watchdog.evaluate(
                nowMs = 90_000L,
                isPlayingExpected = true,
                isLoading = true,
                positionMs = 0L,
                initialLoadCompleted = false,
                isLocalOrPartyFollower = false,
                attemptsUsed = PlaybackStallWatchdogConfig.MAX_STALL_FALLBACK_ATTEMPTS,
            ),
        )
    }
}
