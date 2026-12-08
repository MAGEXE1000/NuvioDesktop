package com.nuvio.app.features.player.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopSubtitleSyncHelperTest {
    @Test
    fun `computeTwoTapSubtitleDeltaMs aligns early and late subtitles cleanly`() {
        // Dialogue heard at 10.0s, late subtitle appeared at 12.5s -> pull subtitles 2.5s earlier
        assertEquals(-2_500, computeTwoTapSubtitleDeltaMs(heardAtMs = 10_000L, seenAtMs = 12_500L))
        // Subtitle appeared early at 8.0s, dialogue heard at 10.0s -> push subtitles 2.0s later
        assertEquals(2_000, computeTwoTapSubtitleDeltaMs(heardAtMs = 10_000L, seenAtMs = 8_000L))
        // Clamped within +/- 60s
        assertEquals(-60_000, computeTwoTapSubtitleDeltaMs(heardAtMs = 5_000L, seenAtMs = 120_000L))
        assertEquals(60_000, computeTwoTapSubtitleDeltaMs(heardAtMs = 120_000L, seenAtMs = 5_000L))
    }

    @Test
    fun `format helpers produce readable delay, toast, and timestamps`() {
        assertEquals("0.00s", formatSubtitleDelayLabel(0))
        assertEquals("+0.25s", formatSubtitleDelayLabel(250))
        assertEquals("-1.40s", formatSubtitleDelayLabel(-1_400))

        assertEquals("Subtitles: Synced (0.00s)", formatSubtitleDelayToast(0))
        assertEquals("Subtitles: +0.25s (later)", formatSubtitleDelayToast(250))
        assertEquals("Subtitles: -1.40s (earlier)", formatSubtitleDelayToast(-1_400))

        assertEquals("0:00.0", formatShortSyncTimestamp(-50L))
        assertEquals("12:34.5", formatShortSyncTimestamp((12 * 60 + 34) * 1000L + 500L))
    }
}
