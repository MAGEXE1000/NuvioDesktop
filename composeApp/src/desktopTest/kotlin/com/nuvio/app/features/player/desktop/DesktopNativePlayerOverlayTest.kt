package com.nuvio.app.features.player.desktop

import androidx.compose.ui.geometry.Offset
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.formatPlayerControlsSeconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopNativePlayerOverlayTest {

    @Test
    fun `hidden chrome zeroes ticking positions so overlay skips idle recompositions`() {
        val base = PlayerControlsState(title = "Movie", positionMs = 123_456L, bufferedPositionMs = 200_000L)
        val hiddenA = stabilizeOverlayStateForHiddenChrome(base, needsTimeUpdates = false)
        val hiddenB = stabilizeOverlayStateForHiddenChrome(
            base.copy(positionMs = 124_456L, bufferedPositionMs = 205_000L),
            needsTimeUpdates = false,
        )
        assertEquals(0L, hiddenA.positionMs)
        assertEquals(0L, hiddenA.bufferedPositionMs)
        assertEquals(hiddenA, hiddenB)

        val visible = stabilizeOverlayStateForHiddenChrome(base, needsTimeUpdates = true)
        assertEquals(123_456L, visible.positionMs)
        assertEquals(200_000L, visible.bufferedPositionMs)
    }

    @Test
    fun `initial synthetic move without previous position does not count as real movement`() {
        assertFalse(hasMeaningfulPointerMove(previous = null, current = Offset(640f, 360f)))
    }

    @Test
    fun `identical or sub-threshold pointer coordinates do not reset auto-hide`() {
        val origin = Offset(420f, 210f)
        assertFalse(hasMeaningfulPointerMove(previous = origin, current = origin))
        assertFalse(hasMeaningfulPointerMove(previous = origin, current = Offset(421.5f, 211.5f)))
        assertFalse(hasMeaningfulPointerMove(previous = origin, current = Offset(422.9f, 210f)))
    }

    @Test
    fun `real movement at or above threshold wakes controls and cursor`() {
        val origin = Offset(420f, 210f)
        assertTrue(hasMeaningfulPointerMove(previous = origin, current = Offset(423f, 210f)))
        assertTrue(hasMeaningfulPointerMove(previous = origin, current = Offset(420f, 214f)))
        assertTrue(hasMeaningfulPointerMove(previous = origin, current = Offset(422.5f, 212.5f)))
    }

    @Test
    fun `open non-time modals do not trigger 250ms overlay time updates when chrome is faded`() {
        assertFalse(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Subtitles,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
        assertFalse(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Subtitles,
                skipPromptVisible = true,
                skipPromptDismissed = false,
            ),
        )
        assertFalse(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Picture,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
        assertTrue(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Chapters,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
        assertTrue(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = true,
                activeModal = DesktopPlayerModal.None,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
    }

    @Test
    fun `seek thumbnail cache quantizes to 5s buckets and evicts LRU entries cleanly`() {
        val evicted = mutableListOf<String>()
        val cache = SeekThumbnailCache<String>(
            maxEntries = 3,
            bucketMs = 5_000L,
            onEvict = { evicted.add(it) },
        )
        assertEquals(0L, cache.quantize(0L))
        assertEquals(0L, cache.quantize(4_999L))
        assertEquals(5_000L, cache.quantize(5_000L))
        assertEquals(10_000L, cache.quantize(14_500L))

        cache.put(0L, "f0")
        cache.put(5_000L, "f5")
        cache.put(10_000L, "f10")
        // Access 0s so 5s becomes least-recently used
        assertEquals("f0", cache.get(0L))

        cache.put(15_000L, "f15")
        assertEquals(3, cache.size())
        assertEquals(listOf("f5"), evicted)
        assertEquals(null, cache.get(5_000L))

        cache.clear()
        assertEquals(0, cache.size())
        assertEquals(setOf("f5", "f10", "f0", "f15"), evicted.toSet())
    }

    @Test
    fun `metadata subtitle removes duplicate provider names`() {
        assertEquals("Torrentio" to "", resolvePlayerMetadataSubtitle("Torrentio", "Torrentio"))
        assertEquals("Torrentio" to "", resolvePlayerMetadataSubtitle("torrentio", "Torrentio"))
        assertEquals("Torrentio 4K DV" to "", resolvePlayerMetadataSubtitle("Torrentio 4K DV", "Torrentio"))
        assertEquals("4K DV | 12.2 GB" to "Torrentio", resolvePlayerMetadataSubtitle("4K DV | 12.2 GB", "Torrentio"))
        assertEquals("" to "Torrentio", resolvePlayerMetadataSubtitle("  ", "Torrentio"))
    }

    @Test
    fun `title logo url resolves openingLogo or pauseOverlayLogo and ignores blanks`() {
        assertEquals(
            "https://example.com/opening.png",
            resolvePlayerTitleLogoUrl(
                PlayerControlsState(
                    openingLogo = " https://example.com/opening.png ",
                    pauseOverlayLogo = "https://example.com/pause.png",
                ),
            ),
        )
        assertEquals(
            "https://example.com/pause.png",
            resolvePlayerTitleLogoUrl(
                PlayerControlsState(
                    openingLogo = "  ",
                    pauseOverlayLogo = "https://example.com/pause.png",
                ),
            ),
        )
        assertEquals(
            null,
            resolvePlayerTitleLogoUrl(
                PlayerControlsState(
                    openingLogo = "",
                    pauseOverlayLogo = "   ",
                ),
            ),
        )
    }

    @Test
    fun `frame pacing tracker ignores duplicate seq redraws and computes fps and p95 interval`() {
        DesktopFramePacingTracker.reset()
        try {
            val frameStepNs = 41_666_667L // 24 fps
            var now = 1_000_000_000L
            for (seq in 1L..20L) {
                DesktopFramePacingTracker.recordFrame(seq = seq, zeroCopy = true, nowNanos = now)
                // Simulate UI-only repaint for the same video frame seq 4ms later: must not affect stats.
                DesktopFramePacingTracker.recordFrame(seq = seq, zeroCopy = true, nowNanos = now + 4_000_000L)
                now += frameStepNs
            }
            val snap = DesktopFramePacingTracker.snapshot()
            assertEquals(19, snap.sampleCount)
            assertTrue(snap.zeroCopyActive)
            assertTrue(snap.presentedFps in 23.5..24.5, "expected ~24fps, got ${snap.presentedFps}")
            assertTrue(snap.p95IntervalMs in 41.0..42.5, "expected ~41.7ms p95, got ${snap.p95IntervalMs}")

            DesktopFramePacingTracker.reset()
            val cleared = DesktopFramePacingTracker.snapshot()
            assertEquals(0, cleared.sampleCount)
            assertFalse(cleared.zeroCopyActive)
        } finally {
            DesktopFramePacingTracker.reset()
        }
    }

    @Test
    fun `next episode card visual spec transitions to starting state and blocks double click`() {
        val idle = resolveNextEpisodeCardVisualSpec(
            playable = true,
            triggered = false,
            actionLabel = "Play",
        )
        assertEquals(NextEpisodeCardPhase.Idle, idle.phase)
        assertTrue(idle.canTriggerPlay)
        assertEquals("Play", idle.pillLabel)
        assertFalse(idle.showShimmerBar)
        assertFalse(idle.showSpinner)

        val unplayable = resolveNextEpisodeCardVisualSpec(
            playable = false,
            triggered = false,
            actionLabel = "Play",
        )
        assertEquals(NextEpisodeCardPhase.Idle, unplayable.phase)
        assertFalse(unplayable.canTriggerPlay)
        assertFalse(unplayable.showShimmerBar)

        val starting = resolveNextEpisodeCardVisualSpec(
            playable = true,
            triggered = true,
            actionLabel = "Play",
        )
        assertEquals(NextEpisodeCardPhase.Starting, starting.phase)
        assertFalse(starting.canTriggerPlay)
        assertEquals("Starting…", starting.pillLabel)
        assertTrue(starting.showShimmerBar)
        assertTrue(starting.showSpinner)
    }

    @Test
    fun `introDB timestamp formatting keeps valid MM SS format past one hour`() {
        assertEquals("00:00", formatPlayerControlsSeconds(-5.0))
        assertEquals("00:00", formatPlayerControlsSeconds(Double.NaN))
        assertEquals("01:05", formatPlayerControlsSeconds(65.0))
        assertEquals("61:05", formatPlayerControlsSeconds(3_665.0))
        assertEquals("120:00", formatPlayerControlsSeconds(7_200.0))
    }

    @Test
    fun `stripReconnectStreamedLavfOption removes reconnect_streamed without touching other flags`() {
        assertEquals(
            "reconnect=1,reconnect_on_network_error=1,reconnect_on_http_error=%23%408,429,500,502,503,504,reconnect_delay_max=15",
            stripReconnectStreamedLavfOption(
                "reconnect=1,reconnect_streamed=1,reconnect_on_network_error=1,reconnect_on_http_error=%23%408,429,500,502,503,504,reconnect_delay_max=15",
            ),
        )
        assertEquals(null, stripReconnectStreamedLavfOption("reconnect=1,reconnect_on_network_error=1"))
        assertEquals(null, stripReconnectStreamedLavfOption(""))
    }

    @Test
    fun `skip prompt visual spec confirms click and blocks double trigger`() {
        val idle = resolveSkipPromptVisualSpec(triggered = false, promptLabel = "Skip Intro")
        assertTrue(idle.canTrigger)
        assertEquals("Skip Intro", idle.label)
        assertFalse(idle.showCheckIcon)

        val skipped = resolveSkipPromptVisualSpec(triggered = true, promptLabel = "Skip Intro")
        assertFalse(skipped.canTrigger)
        assertEquals("Skipped", skipped.label)
        assertTrue(skipped.showCheckIcon)
    }
}
