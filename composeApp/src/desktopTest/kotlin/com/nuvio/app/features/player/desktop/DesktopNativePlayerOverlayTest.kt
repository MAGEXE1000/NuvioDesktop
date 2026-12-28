package com.nuvio.app.features.player.desktop

import androidx.compose.ui.geometry.Offset
import com.nuvio.app.features.player.NightMode
import com.nuvio.app.features.player.PlayerCommand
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

    @Test
    fun `accumulateSeekStep coalesces rapid same-direction presses and clamps within duration`() {
        val duration = 120_000L
        val first = accumulateSeekStep(
            current = SeekCoalesceState(),
            currentPosMs = 30_000L,
            durationMs = duration,
            deltaMs = 10_000L,
            nowMs = 1_000L,
        )
        assertEquals(30_000L, first.basePositionMs)
        assertEquals(10_000L, first.accumulatedDeltaMs)
        assertEquals(40_000L, first.targetPositionMs)
        assertEquals("10s »", formatDirectionalSeekHudLabel(first.accumulatedDeltaMs))

        val second = accumulateSeekStep(
            current = first,
            currentPosMs = 30_000L,
            durationMs = duration,
            deltaMs = 10_000L,
            nowMs = 1_060L,
        )
        assertEquals(20_000L, second.accumulatedDeltaMs)
        assertEquals(50_000L, second.targetPositionMs)
        assertEquals("20s »", formatDirectionalSeekHudLabel(second.accumulatedDeltaMs))

        val third = accumulateSeekStep(
            current = second,
            currentPosMs = 30_000L,
            durationMs = duration,
            deltaMs = 10_000L,
            nowMs = 1_120L,
        )
        assertEquals(30_000L, third.accumulatedDeltaMs)
        assertEquals(60_000L, third.targetPositionMs)
        assertEquals("30s »", formatDirectionalSeekHudLabel(third.accumulatedDeltaMs))

        // Reversing direction within window starts cleanly from the latest optimistic target
        val reversed = accumulateSeekStep(
            current = third,
            currentPosMs = 30_000L,
            durationMs = duration,
            deltaMs = -10_000L,
            nowMs = 1_250L,
        )
        assertEquals(60_000L, reversed.basePositionMs)
        assertEquals(-10_000L, reversed.accumulatedDeltaMs)
        assertEquals(50_000L, reversed.targetPositionMs)
        assertEquals("« 10s", formatDirectionalSeekHudLabel(reversed.accumulatedDeltaMs))

        // Clamping at 0 and duration boundaries
        val clampLow = accumulateSeekStep(
            current = SeekCoalesceState(),
            currentPosMs = 4_000L,
            durationMs = duration,
            deltaMs = -10_000L,
            nowMs = 5_000L,
        )
        assertEquals(0L, clampLow.targetPositionMs)

        val clampHigh = accumulateSeekStep(
            current = SeekCoalesceState(),
            currentPosMs = 115_000L,
            durationMs = duration,
            deltaMs = 10_000L,
            nowMs = 6_000L,
        )
        assertEquals(duration, clampHigh.targetPositionMs)
    }

    @Test
    fun `shouldKeepOptimisticPosition holds briefly then yields once mpv lands or hold window expires`() {
        assertFalse(shouldKeepOptimisticPosition(null, 1_000L, 1_050L, 30_000L))
        // Immediately after commit (before 160ms), hold optimistic position even if reported is far
        assertTrue(shouldKeepOptimisticPosition(40_000L, 1_000L, 1_100L, 30_000L))
        // After 160ms, still holds if mpv hasn't caught up yet
        assertTrue(shouldKeepOptimisticPosition(40_000L, 1_000L, 1_300L, 30_000L))
        // Yields once mpv reports a position within settle tolerance
        assertFalse(shouldKeepOptimisticPosition(40_000L, 1_000L, 1_300L, 39_500L))
        // Yields after hold window expires
        assertFalse(shouldKeepOptimisticPosition(40_000L, 1_000L, 1_000L + OPTIMISTIC_SEEK_HOLD_MS + 1L, 30_000L))
    }

    @Test
    fun `resolveVolumeHudSpec handles mute, normal range, and amber boost range above 100 percent`() {
        val muted = resolveVolumeHudSpec(0f)
        assertTrue(muted.isMuted)
        assertFalse(muted.isBoosted)
        assertEquals("Muted", muted.label)
        assertEquals(0f, muted.normalFillFraction, 0.001f)
        assertEquals(0f, muted.boostFillFraction, 0.001f)

        val normal = resolveVolumeHudSpec(0.75f)
        assertFalse(normal.isMuted)
        assertFalse(normal.isBoosted)
        assertEquals(75, normal.percent)
        assertEquals("75%", normal.label)
        assertEquals(0.75f, normal.normalFillFraction, 0.001f)
        assertEquals(0f, normal.boostFillFraction, 0.001f)
        assertEquals(0.375f, normal.totalFillFraction, 0.001f)
        assertEquals(VolumeNormalWhite, resolveVolumeFillColor(0.75f))
        assertEquals(VolumeNormalWhite, resolveVolumeFillColor(1.0f))

        val boosted = resolveVolumeHudSpec(1.5f)
        assertFalse(boosted.isMuted)
        assertTrue(boosted.isBoosted)
        assertEquals(150, boosted.percent)
        assertEquals("150%", boosted.label)
        assertEquals(1f, boosted.normalFillFraction, 0.001f)
        assertEquals(0.5f, boosted.boostFillFraction, 0.001f)
        assertEquals(0.75f, boosted.totalFillFraction, 0.001f)
        assertEquals(VolumeBoostYellow, resolveVolumeFillColor(1.35f))
        assertEquals(VolumeBoostOrange, resolveVolumeFillColor(1.70f))
        assertEquals(VolumeBoostRed, resolveVolumeFillColor(2.0f))

        // Clamps NaN / out-of-range safely
        val nanSpec = resolveVolumeHudSpec(Float.NaN)
        assertTrue(nanSpec.isMuted)
        assertEquals(0f, nanSpec.totalFillFraction, 0.001f)
        val maxSpec = resolveVolumeHudSpec(3.5f)
        assertEquals(200, maxSpec.percent)
        assertEquals(1f, maxSpec.totalFillFraction, 0.001f)
    }

    @Test
    fun `evaluatePauseOverlayStagger progresses cleanly across title, metadata, and description beats`() {
        assertEquals(1_200L, PAUSE_OVERLAY_REVEAL_DELAY_MS)
        assertEquals(260, PAUSE_VEIL_FADE_MS)

        val t0 = evaluatePauseOverlayStagger(0L)
        assertEquals(0f, t0.titleLogoAlpha, 0.001f)
        assertEquals(12f, t0.titleLogoOffsetYDp, 0.01f)
        assertEquals(0f, t0.metaRowAlpha, 0.001f)
        assertEquals(0f, t0.descriptionAlpha, 0.001f)

        // At 150ms, stage 1 (title) is well underway, stage 2 (meta) just started, stage 3 (desc) still waiting
        val t150 = evaluatePauseOverlayStagger(150L)
        assertTrue(t150.titleLogoAlpha > t150.metaRowAlpha)
        assertTrue(t150.metaRowAlpha > 0f)
        assertEquals(0f, t150.descriptionAlpha, 0.001f)
        assertTrue(t150.titleLogoOffsetYDp < 12f)

        // At 650ms, all 3 beats are fully settled at alpha 1.0 and offset 0dp
        val tEnd = evaluatePauseOverlayStagger(650L)
        assertEquals(1f, tEnd.titleLogoAlpha, 0.001f)
        assertEquals(0f, tEnd.titleLogoOffsetYDp, 0.001f)
        assertEquals(1f, tEnd.metaRowAlpha, 0.001f)
        assertEquals(0f, tEnd.metaRowOffsetYDp, 0.001f)
        assertEquals(1f, tEnd.descriptionAlpha, 0.001f)
        assertEquals(0f, tEnd.descriptionOffsetYDp, 0.001f)
    }

    @Test
    fun `resolvePlayerActiveIndicators flags subtitle delay, audio enhancements, and sleep or speed tools`() {
        val clean = resolvePlayerActiveIndicators(
            subtitleDelayMs = 0,
            audioEnhancement = DesktopAudioEnhancementState(),
            sleepTimer = DesktopSleepTimerState(),
            playbackSpeed = 1f,
            pictureState = DesktopVideoPictureState(),
        )
        assertFalse(clean.subtitlesActive)
        assertFalse(clean.audioActive)
        assertFalse(clean.moreActive)

        val activeAll = resolvePlayerActiveIndicators(
            subtitleDelayMs = 250,
            audioEnhancement = DesktopAudioEnhancementState(nightMode = NightMode.MEDIUM, voiceBoost = true),
            sleepTimer = DesktopSleepTimerState.startEndOfContent(),
            playbackSpeed = 1.25f,
            pictureState = DesktopVideoPictureState(),
        )
        assertTrue(activeAll.subtitlesActive)
        assertTrue(activeAll.audioActive)
        assertTrue(activeAll.moreActive)
    }

    @Test
    fun `consecutive forward and backward skips advance monotonically even when mpv reports stale position`() {
        val durationMs = 3_600_000L // 1 hour movie
        val staleMpvPositionMs = 300_000L // mpv stuck reporting 05:00 while seeking/buffering
        var coalesce = SeekCoalesceState()
        var optimisticPos: Long? = null
        var optimisticCommittedAt = 0L
        var nowMs = 10_000L

        // +10s x 5 with mixed timing (some rapid, some spaced > 900ms while still loading/seeking)
        val expectedForward = listOf(310_000L, 320_000L, 330_000L, 340_000L, 350_000L)
        val stepDelays = listOf(0L, 120L, 950L, 1_100L, 200L)
        for (i in expectedForward.indices) {
            nowMs += stepDelays[i]
            val keepOpt = shouldKeepOptimisticPosition(
                optimisticPosMs = optimisticPos,
                committedAtMs = optimisticCommittedAt,
                nowMs = nowMs,
                reportedPosMs = staleMpvPositionMs,
                isSeekingOrLoading = true,
            )
            // Even if HUD accumulate window expired (950ms / 1100ms), optimistic hold keeps anchoring!
            val anchor = resolveOverlaySeekAnchorMs(
                seekCoalesceState = coalesce,
                optimisticPositionMs = optimisticPos,
                keepOptimisticPos = keepOpt,
                displayedPositionMs = if (keepOpt && optimisticPos != null) optimisticPos else staleMpvPositionMs,
                controllerLatestPosMs = optimisticPos ?: staleMpvPositionMs,
                nowMs = nowMs,
            )
            coalesce = accumulateSeekStep(
                current = coalesce,
                currentPosMs = anchor,
                durationMs = durationMs,
                deltaMs = 10_000L,
                nowMs = nowMs,
            )
            optimisticPos = coalesce.targetPositionMs
            optimisticCommittedAt = nowMs
            assertEquals(
                expectedForward[i],
                coalesce.targetPositionMs,
                "Forward skip #${i + 1} must advance monotonically without stalling on stale mpv pos",
            )
        }

        // -10s x 5 from 350_000L while mpv still reports stale 300_000L
        val expectedBackward = listOf(340_000L, 330_000L, 320_000L, 310_000L, 300_000L)
        for (i in expectedBackward.indices) {
            nowMs += stepDelays[i]
            val keepOpt = shouldKeepOptimisticPosition(
                optimisticPosMs = optimisticPos,
                committedAtMs = optimisticCommittedAt,
                nowMs = nowMs,
                reportedPosMs = staleMpvPositionMs,
                isSeekingOrLoading = true,
            )
            val anchor = resolveOverlaySeekAnchorMs(
                seekCoalesceState = coalesce,
                optimisticPositionMs = optimisticPos,
                keepOptimisticPos = keepOpt,
                displayedPositionMs = if (keepOpt && optimisticPos != null) optimisticPos else staleMpvPositionMs,
                controllerLatestPosMs = optimisticPos ?: staleMpvPositionMs,
                nowMs = nowMs,
            )
            coalesce = accumulateSeekStep(
                current = coalesce,
                currentPosMs = anchor,
                durationMs = durationMs,
                deltaMs = -10_000L,
                nowMs = nowMs,
            )
            optimisticPos = coalesce.targetPositionMs
            optimisticCommittedAt = nowMs
            assertEquals(
                expectedBackward[i],
                coalesce.targetPositionMs,
                "Backward skip #${i + 1} must step backward monotonically without stalling",
            )
        }
    }

    @Test
    fun `hidden chrome zeroed state position falls back to controller latest known position on skip`() {
        val anchor = resolveOverlaySeekAnchorMs(
            seekCoalesceState = SeekCoalesceState(),
            optimisticPositionMs = null,
            keepOptimisticPos = false,
            displayedPositionMs = 0L, // zeroed by stabilizeOverlayStateForHiddenChrome
            controllerLatestPosMs = 620_000L,
            nowMs = 5_000L,
        )
        assertEquals(620_000L, anchor)

        val stepped = accumulateSeekStep(
            current = SeekCoalesceState(),
            currentPosMs = anchor,
            durationMs = 3_600_000L,
            deltaMs = 10_000L,
            nowMs = 5_000L,
        )
        assertEquals(630_000L, stepped.targetPositionMs)
    }

    @Test
    fun `native seek anchor chains consecutive seeks and does not clear prematurely on 10s step`() {
        val startPos = 600_000L
        val firstTarget = 610_000L
        val startedAt = 10_000L

        // On first snapshot 80ms later, mpv still reports 600_000L (10s behind 610_000L) and mpvSeeking=false:
        // Must NOT prematurely clear pendingSeekTargetMs (old 15s tolerance wrongly cleared it!).
        assertFalse(
            shouldClearPendingNativeSeek(
                pendingSeekTargetMs = firstTarget,
                pendingSeekStartedAtMs = startedAt,
                mpvSeeking = false,
                isLoading = true,
                reportedPositionMs = startPos,
                nowMs = startedAt + 80L,
            ),
        )
        assertFalse(
            shouldClearPendingNativeSeek(
                pendingSeekTargetMs = firstTarget,
                pendingSeekStartedAtMs = startedAt,
                mpvSeeking = false,
                isLoading = true,
                reportedPositionMs = startPos,
                nowMs = startedAt + 400L,
            ),
        )

        // Chaining a second +10s seek while first is in flight anchors from 610_000L -> 620_000L
        val chainedAnchor = resolveNativeSeekAnchorMs(
            pendingSeekTargetMs = firstTarget,
            pendingSeekStartedAtMs = startedAt,
            lastKnownPositionMs = startPos,
            nowMs = startedAt + 400L,
        )
        assertEquals(firstTarget, chainedAnchor)

        // Once mpv reports a position within settle tolerance (<= 2s) after minElapsedMs, it clears cleanly
        assertTrue(
            shouldClearPendingNativeSeek(
                pendingSeekTargetMs = firstTarget,
                pendingSeekStartedAtMs = startedAt,
                mpvSeeking = false,
                isLoading = false,
                reportedPositionMs = 609_200L,
                nowMs = startedAt + 350L,
            ),
        )
    }

    @Test
    fun `shouldKeepOptimisticPosition extends hold window while seeking or buffering on slow streams`() {
        val committedAt = 1_000L
        // Past default 1.4s hold window, normal playback yields
        assertFalse(
            shouldKeepOptimisticPosition(
                optimisticPosMs = 40_000L,
                committedAtMs = committedAt,
                nowMs = committedAt + OPTIMISTIC_SEEK_HOLD_MS + 500L,
                reportedPosMs = 30_000L,
                isSeekingOrLoading = false,
            ),
        )
        // While still loading/buffering (e.g. P2P seek taking 3.5s), optimistic target stays held
        assertTrue(
            shouldKeepOptimisticPosition(
                optimisticPosMs = 40_000L,
                committedAtMs = committedAt,
                nowMs = committedAt + 3_500L,
                reportedPosMs = 30_000L,
                isSeekingOrLoading = true,
            ),
        )
        // Yields immediately once mpv actually arrives near target even while still loading
        assertFalse(
            shouldKeepOptimisticPosition(
                optimisticPosMs = 40_000L,
                committedAtMs = committedAt,
                nowMs = committedAt + 3_500L,
                reportedPosMs = 39_400L,
                isSeekingOrLoading = true,
            ),
        )
    }

    @Test
    fun `DesktopPlayerOverlayCommandBridge dispatches playback commands when registered`() {
        val received = mutableListOf<PlayerCommand>()
        DesktopPlayerOverlayCommandBridge.register { cmd ->
            received.add(cmd)
            true
        }
        try {
            assertTrue(DesktopPlayerOverlayCommandBridge.dispatch(PlayerCommand.SeekForward))
            assertTrue(DesktopPlayerOverlayCommandBridge.dispatch(PlayerCommand.SeekBack))
            assertTrue(DesktopPlayerOverlayCommandBridge.dispatch(PlayerCommand.VolumeUp))
            assertTrue(DesktopPlayerOverlayCommandBridge.dispatch(PlayerCommand.VolumeDown))
            assertTrue(DesktopPlayerOverlayCommandBridge.dispatch(PlayerCommand.TogglePlayback))
            assertEquals(
                listOf(
                    PlayerCommand.SeekForward,
                    PlayerCommand.SeekBack,
                    PlayerCommand.VolumeUp,
                    PlayerCommand.VolumeDown,
                    PlayerCommand.TogglePlayback,
                ),
                received,
            )
        } finally {
            DesktopPlayerOverlayCommandBridge.register(null)
            DesktopPlayerOverlayCommandBridge.isModalOpen = false
        }
    }

    @Test
    fun `computePlayerTooltipOffsetPx aligns edges cleanly and stays below seekbar`() {
        // Play button (44px diameter -> half=22), tooltip 96x20 (1x) / 27 (1.5x), gap=6 above
        // Unhovered seekbar track bottom sits at -(22 + 24 + 10) = -56 -> generous clear gap even at 1.5x font scale
        val playAboveStart = computePlayerTooltipOffsetPx(
            tooltipWidthPx = 96,
            tooltipHeightPx = 20,
            anchorHalfWidthPx = 22,
            anchorHalfHeightPx = 22,
            gapPx = 6,
            placeAbove = true,
            horizontalAlign = PlayerTooltipAlign.Start,
        )
        assertEquals(-22, playAboveStart.x)
        assertEquals(-48, playAboveStart.y)
        assertTrue(playAboveStart.y > -56, "Tooltip top (${playAboveStart.y}) must stay below seekbar (-56)")

        val playAboveScaled = computePlayerTooltipOffsetPx(
            tooltipWidthPx = 140,
            tooltipHeightPx = 27,
            anchorHalfWidthPx = 22,
            anchorHalfHeightPx = 22,
            gapPx = 6,
            placeAbove = true,
            horizontalAlign = PlayerTooltipAlign.Start,
        )
        assertEquals(-55, playAboveScaled.y)
        assertTrue(playAboveScaled.y > -56, "Scaled tooltip top (${playAboveScaled.y}) must stay below seekbar (-56)")

        // Center-aligned 38px bottom icon (half=19), tooltip 80x20, gap=6 above -> y = -(19+6+20) = -45
        val actionAboveCenter = computePlayerTooltipOffsetPx(
            tooltipWidthPx = 80,
            tooltipHeightPx = 20,
            anchorHalfWidthPx = 19,
            anchorHalfHeightPx = 19,
            gapPx = 6,
            placeAbove = true,
            horizontalAlign = PlayerTooltipAlign.Center,
        )
        assertEquals(-40, actionAboveCenter.x)
        assertEquals(-45, actionAboveCenter.y)

        // Top-right Close icon (half=19), tooltip 54x20, gap=6 below, End-aligned -> x = 19 - 54 = -35, y = 25
        val closeBelowEnd = computePlayerTooltipOffsetPx(
            tooltipWidthPx = 54,
            tooltipHeightPx = 20,
            anchorHalfWidthPx = 19,
            anchorHalfHeightPx = 19,
            gapPx = 6,
            placeAbove = false,
            horizontalAlign = PlayerTooltipAlign.End,
        )
        assertEquals(-35, closeBelowEnd.x)
        assertEquals(25, closeBelowEnd.y)
    }

    @Test
    fun `resolveNextEpisodeButtonLabel never leaks Unaired or still-watching copy`() {
        assertEquals(
            "Next Episode",
            resolveNextEpisodeButtonLabel(
                PlayerControlsState(
                    nextEpisodeHeaderLabel = "Next Episode",
                    nextEpisodeActionLabel = "Unaired",
                    nextEpisodePlayable = true,
                ),
            ),
        )
        assertEquals(
            "Siguiente episodio",
            resolveNextEpisodeButtonLabel(
                PlayerControlsState(
                    nextEpisodeHeaderLabel = "Siguiente episodio",
                    nextEpisodeActionLabel = "Play",
                    nextEpisodePlayable = true,
                ),
            ),
        )
        assertEquals(
            "Next Episode",
            resolveNextEpisodeButtonLabel(
                PlayerControlsState(
                    nextEpisodeHeaderLabel = "Are you still watching?",
                    nextEpisodeExitLabel = "Exit",
                    nextEpisodePlayable = true,
                ),
            ),
        )
        assertEquals(
            "Next Episode",
            resolveNextEpisodeButtonLabel(
                PlayerControlsState(nextEpisodeHeaderLabel = "   "),
            ),
        )
    }

    @Test
    fun `resolveNextPlaybackToggleState flips playing state and honors explicit overrides`() {
        assertFalse(resolveNextPlaybackToggleState(effectiveIsPlaying = true))
        assertTrue(resolveNextPlaybackToggleState(effectiveIsPlaying = false))
        assertTrue(resolveNextPlaybackToggleState(effectiveIsPlaying = true, explicitPlay = true))
        assertFalse(resolveNextPlaybackToggleState(effectiveIsPlaying = false, explicitPlay = false))
    }

    @Test
    fun `computeOverlayDialogBounds overhangs inset host by 1px while staying strictly under monitor height`() {
        val monitor = java.awt.Rectangle(0, 0, 1536, 864)
        // Full-monitor host is trimmed by 1 logical px to prevent Windows DWM opaque flip
        val fullBounds = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 0,
            hostWidth = 1536,
            hostHeight = 864,
            monitorBounds = monitor,
            isFullscreen = true,
            avoidExactMonitorMatch = true,
            extraBottomOverlapPx = 1,
        )
        assertEquals(java.awt.Rectangle(0, 0, 1536, 863), fullBounds)

        // When SwingPanel applies the 2dp bottom inset (862), overlay overhangs by +1 logical px (863)
        // so fractional DPI truncation on SkiaLayer can never expose raw video pixels beneath the veil
        val insetBounds = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 0,
            hostWidth = 1536,
            hostHeight = 862,
            monitorBounds = monitor,
            isFullscreen = true,
            avoidExactMonitorMatch = true,
            extraBottomOverlapPx = 1,
        )
        assertEquals(java.awt.Rectangle(0, 0, 1536, 863), insetBounds)

        // Windowed/maximized mode also receives +1 logical px overhang within the inset padding
        val windowedBounds = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 32,
            hostWidth = 1536,
            hostHeight = 790,
            monitorBounds = monitor,
            isFullscreen = false,
            avoidExactMonitorMatch = true,
            extraBottomOverlapPx = 1,
        )
        assertEquals(java.awt.Rectangle(0, 32, 1536, 791), windowedBounds)
    }

    @Test
    fun `isWindowsAltF4Shortcut matches Alt+F4 on Windows only`() {
        val dummy = java.awt.Canvas()
        val altF4 = java.awt.event.KeyEvent(
            dummy,
            java.awt.event.KeyEvent.KEY_PRESSED,
            0L,
            java.awt.event.KeyEvent.ALT_DOWN_MASK,
            java.awt.event.KeyEvent.VK_F4,
            java.awt.event.KeyEvent.CHAR_UNDEFINED,
        )
        val plainF4 = java.awt.event.KeyEvent(
            dummy,
            java.awt.event.KeyEvent.KEY_PRESSED,
            0L,
            0,
            java.awt.event.KeyEvent.VK_F4,
            java.awt.event.KeyEvent.CHAR_UNDEFINED,
        )
        val ctrlAltF4 = java.awt.event.KeyEvent(
            dummy,
            java.awt.event.KeyEvent.KEY_PRESSED,
            0L,
            java.awt.event.KeyEvent.ALT_DOWN_MASK or java.awt.event.KeyEvent.CTRL_DOWN_MASK,
            java.awt.event.KeyEvent.VK_F4,
            java.awt.event.KeyEvent.CHAR_UNDEFINED,
        )
        assertTrue(altF4.isWindowsAltF4Shortcut(isWindows = true))
        assertFalse(altF4.isWindowsAltF4Shortcut(isWindows = false))
        assertFalse(plainF4.isWindowsAltF4Shortcut(isWindows = true))
        assertFalse(ctrlAltF4.isWindowsAltF4Shortcut(isWindows = true))
    }
}
