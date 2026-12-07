package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopPlayerSeekAndStartupTest {
    @Test
    fun rebufferIndicatorUsesRamBufferAndShowsSeekingLabelInsteadOfStaleSsdBuffer() {
        // Default snapshot keeps ramBufferedPositionMs equal to bufferedPositionMs for Android/iOS callers.
        val defaultSnap = PlayerPlaybackSnapshot(
            isLoading = true,
            positionMs = 300_000L,
            bufferedPositionMs = 310_000L,
        )
        assertEquals(310_000L, defaultSnap.ramBufferedPositionMs)
        assertFalse(defaultSnap.isSeeking)

        // Desktop snapshot during an unbuffered seek: SSD grey bar may be far ahead (73s),
        // while libmpv RAM buffer is 0s and isSeeking is true.
        val seekingSnap = PlayerPlaybackSnapshot(
            isLoading = true,
            positionMs = 300_000L,
            bufferedPositionMs = 373_000L,
            ramBufferedPositionMs = 300_000L,
            isSeeking = true,
        )
        val (seekMsg, seekProgress) = computeP2pRebufferIndicator(
            positionMs = seekingSnap.positionMs,
            ramBufferedPositionMs = seekingSnap.ramBufferedPositionMs,
            isSeeking = seekingSnap.isSeeking,
            peerInfo = "24 seeds · 25 peers",
            downloadSpeed = "1.7 MB/s",
        )
        assertEquals("Seeking... · 24 seeds · 25 peers · 1.7 MB/s", seekMsg)
        assertEquals(0f, seekProgress)

        // As libmpv fills its 1.5s RAM cache after seek lands, progress scales cleanly against 2s.
        val (fillingMsg, fillingProgress) = computeP2pRebufferIndicator(
            positionMs = 300_000L,
            ramBufferedPositionMs = 301_000L,
            isSeeking = false,
            peerInfo = "24 seeds · 25 peers",
            downloadSpeed = "4.2 MB/s",
        )
        assertEquals("1s buffered · 24 seeds · 25 peers · 4.2 MB/s", fillingMsg)
        assertEquals(0.5f, fillingProgress)

        // Full RAM refill (>= 2s) caps progress at 1.0f without ever reporting stale SSD seconds.
        val (fullMsg, fullProgress) = computeP2pRebufferIndicator(
            positionMs = 300_000L,
            ramBufferedPositionMs = 302_500L,
            isSeeking = false,
            peerInfo = "12 seeds",
            downloadSpeed = "8.0 MB/s",
        )
        assertEquals("2s buffered · 12 seeds · 8.0 MB/s", fullMsg)
        assertEquals(1f, fullProgress)
    }

    @Test
    fun prematureMidMovieEofResumesLastKnownPositionInsteadOfRestartingFromZero() {
        val durationMs = 7_200_000L // 2h movie

        // Mid-movie premature EOF at 35m (after a slow seek timeout) MUST NOT restart at 00:00.
        assertFalse(
            shouldRestartFromBeginningOnEnded(
                isEnded = true,
                positionMs = 2_100_000L,
                durationMs = durationMs,
            ),
        )
        assertEquals(
            2_400_000L,
            resolveEndedResumeSeekTargetMs(
                positionMs = 2_100_000L,
                durationMs = durationMs,
                lastKnownPositionMs = 2_400_000L,
            ),
        )

        // Genuine EOF within 15s of the end restarts cleanly at 00:00.
        assertTrue(
            shouldRestartFromBeginningOnEnded(
                isEnded = true,
                positionMs = durationMs - 5_000L,
                durationMs = durationMs,
            ),
        )
        assertEquals(
            0L,
            resolveEndedResumeSeekTargetMs(
                positionMs = durationMs - 5_000L,
                durationMs = durationMs,
                lastKnownPositionMs = durationMs - 5_000L,
            ),
        )

        // Unknown duration (live/unprobed) falls back to 00:00 when ended.
        assertTrue(
            shouldRestartFromBeginningOnEnded(
                isEnded = true,
                positionMs = 0L,
                durationMs = 0L,
            ),
        )
        assertEquals(
            0L,
            resolveEndedResumeSeekTargetMs(
                positionMs = 120_000L,
                durationMs = 0L,
                lastKnownPositionMs = 120_000L,
            ),
        )
    }

    @Test
    fun defersStartupHttpProbesOnlyForLocalLoopbackP2pStreamsUntilPlaybackClearsLoading() {
        assertTrue(isLocalLoopbackHttpUrl("http://127.0.0.1:41234/stream/abc"))
        assertTrue(isLocalLoopbackHttpUrl("HTTP://localhost:8080/video.mkv"))
        assertTrue(isLocalLoopbackHttpUrl("http://[::1]:5000/stream"))
        assertFalse(isLocalLoopbackHttpUrl("https://localhost.example.com/movie.mkv"))
        assertFalse(isLocalLoopbackHttpUrl("https://cdn.debrid.example/video.mkv"))
        assertFalse(isLocalLoopbackHttpUrl("file:///C:/Videos/movie.mkv"))

        val p2pUrl = "http://127.0.0.1:41234/stream/abc"
        // Deferred while still loading or before initial frame renders.
        assertTrue(
            shouldDeferLocalLoopbackStartupProbe(
                sourceUrl = p2pUrl,
                initialLoadCompleted = false,
                isLoading = true,
                positionMs = 0L,
            ),
        )
        assertTrue(
            shouldDeferLocalLoopbackStartupProbe(
                sourceUrl = p2pUrl,
                initialLoadCompleted = false,
                isLoading = false,
                positionMs = 0L,
            ),
        )
        // Unblocked once initialLoadCompleted is true OR playback advances past 0ms with !isLoading.
        assertFalse(
            shouldDeferLocalLoopbackStartupProbe(
                sourceUrl = p2pUrl,
                initialLoadCompleted = true,
                isLoading = true,
                positionMs = 0L,
            ),
        )
        assertFalse(
            shouldDeferLocalLoopbackStartupProbe(
                sourceUrl = p2pUrl,
                initialLoadCompleted = false,
                isLoading = false,
                positionMs = 1_200L,
            ),
        )
        // Normal remote HTTP streams are NEVER deferred.
        assertFalse(
            shouldDeferLocalLoopbackStartupProbe(
                sourceUrl = "https://cdn.debrid.example/movie.mkv",
                initialLoadCompleted = false,
                isLoading = true,
                positionMs = 0L,
            ),
        )
    }
}
