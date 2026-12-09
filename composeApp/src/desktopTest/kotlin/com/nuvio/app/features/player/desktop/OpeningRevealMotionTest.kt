package com.nuvio.app.features.player.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpeningRevealMotionTest {
    @Test
    fun `evaluateOpeningRevealFrame produces seamless inhale and 3D parallax fly-through`() {
        val start = evaluateOpeningRevealFrame(0f)
        assertEquals(1f, start.logoScale, 0.0001f)
        assertEquals(1f, start.logoAlpha, 0.0001f)
        assertEquals(1f, start.backdropScale, 0.0001f)
        assertEquals(1f, start.backdropAlpha, 0.0001f)
        assertEquals(1f, start.chromeAlpha, 0.0001f)
        assertEquals(0f, start.glowAlpha, 0.0001f)
        assertEquals(0f, start.apertureProgress, 0.0001f)
        assertEquals(0f, start.vignetteAlpha, 0.0001f)

        val inhale = evaluateOpeningRevealFrame(0.08f)
        assertTrue(inhale.logoScale < 1f && inhale.logoScale >= 0.965f)
        assertEquals(1f, inhale.logoAlpha, 0.0001f)
        assertTrue(inhale.chromeAlpha < 0.6f)

        val midFlight = evaluateOpeningRevealFrame(0.35f)
        assertEquals(0f, midFlight.chromeAlpha, 0.0001f)
        assertEquals(1f, midFlight.logoAlpha, 0.0001f)
        assertTrue(midFlight.logoScale > midFlight.backdropScale)
        assertTrue(midFlight.glowAlpha > 0.25f)
        assertTrue(midFlight.apertureProgress in 0.01f..0.99f)
        assertTrue(midFlight.vignetteAlpha > 0.2f)

        var prevLogoScale = evaluateOpeningRevealFrame(0.14f).logoScale
        var prevBackdropScale = evaluateOpeningRevealFrame(0.14f).backdropScale
        var prevAperture = evaluateOpeningRevealFrame(0.14f).apertureProgress
        for (step in 3..20) {
            val t = step / 20f
            val frame = evaluateOpeningRevealFrame(t)
            assertTrue(frame.logoScale > prevLogoScale, "logoScale should increase during fly-through at t=$t")
            assertTrue(frame.backdropScale >= prevBackdropScale, "backdropScale should increase monotonically")
            assertTrue(frame.apertureProgress >= prevAperture, "apertureProgress should expand monotonically")
            assertTrue(frame.logoScale >= frame.backdropScale || t < 0.20f, "logo should lead backdrop once past 0.20 (t=$t)")
            prevLogoScale = frame.logoScale
            prevBackdropScale = frame.backdropScale
            prevAperture = frame.apertureProgress
        }

        val end = evaluateOpeningRevealFrame(1f)
        assertEquals(5.2f, end.logoScale, 0.001f)
        assertEquals(1.28f, end.backdropScale, 0.001f)
        assertEquals(0f, end.logoAlpha, 0.0001f)
        assertEquals(0f, end.backdropAlpha, 0.0001f)
        assertEquals(0f, end.chromeAlpha, 0.0001f)
        assertEquals(0f, end.glowAlpha, 0.0001f)
        assertEquals(1f, end.apertureProgress, 0.0001f)
        assertEquals(0f, end.vignetteAlpha, 0.0001f)
    }

    @Test
    fun `advanceOpeningRevealClockMs preserves 120Hz cadence and clamps startup hitches`() {
        var elapsed = 0f
        repeat(12) {
            elapsed = advanceOpeningRevealClockMs(elapsed, 8.3333f)
        }
        assertEquals(100f, elapsed, 0.05f)

        // A single 900ms GPU/GC spike must clamp to at most 33ms so the reveal never skips invisibly
        val afterSpike = advanceOpeningRevealClockMs(elapsed, 900f)
        assertEquals(elapsed + 33f, afterSpike, 0.001f)

        // Non-finite or negative deltas never corrupt the clock
        assertEquals(afterSpike, advanceOpeningRevealClockMs(afterSpike, -16f), 0.001f)
        assertEquals(afterSpike, advanceOpeningRevealClockMs(afterSpike, Float.NaN), 0.001f)
    }

    @Test
    fun `advanceOpeningLoadingProgress eases organically and glides cleanly to 100 percent when ready`() {
        var progress = 0f
        repeat(60) {
            progress = advanceOpeningLoadingProgress(progress, externalProgress = null, isReady = false, deltaMs = 16f)
        }
        assertTrue(progress > 0.3f && progress <= 0.90f, "organic progress should rise below cap (got $progress)")

        // External P2P progress overrides target smoothly without jumping backward
        val tracked = advanceOpeningLoadingProgress(progress, externalProgress = 0.94f, isReady = false, deltaMs = 16f)
        assertTrue(tracked >= progress && tracked <= 0.96f)

        // When ready becomes true, glides swiftly and monotonically all the way to 1.0
        var readyProg = tracked
        repeat(40) {
            readyProg = advanceOpeningLoadingProgress(readyProg, externalProgress = 1f, isReady = true, deltaMs = 16f)
        }
        assertEquals(1f, readyProg, 0.0001f)

        // Regression: once progress is past the cap (e.g., 1.0f at Ready or 0.98f with external < current),
        // non-ready updates must remain safe and monotonic without empty-range coerceIn exceptions.
        assertEquals(1f, advanceOpeningLoadingProgress(1.0f, null, false, 16f), 0.0001f)
        assertEquals(0.98f, advanceOpeningLoadingProgress(0.98f, 0.5f, false, 16f), 0.0001f)
    }

    @Test
    fun `evaluateOpeningRevealFrame expands portal halo and dual light ripples then settles cleanly`() {
        val start = evaluateOpeningRevealFrame(0f)
        assertEquals(0f, start.portalHaloAlpha, 0.0001f)
        assertEquals(0f, start.ripple1Alpha, 0.0001f)
        assertEquals(0f, start.ripple2Alpha, 0.0001f)

        val mid = evaluateOpeningRevealFrame(0.35f)
        assertTrue(mid.portalHaloAlpha > 0.1f, "portalHaloAlpha should bloom during takeoff")
        assertTrue(mid.ripple1Alpha > 0.1f && mid.ripple1RadiusFraction > 0.1f, "primary ripple should expand")
        assertTrue(mid.ripple2Alpha > 0.02f && mid.ripple2RadiusFraction > 0.02f, "secondary ripple should follow")
        assertTrue(mid.ripple1RadiusFraction > mid.ripple2RadiusFraction, "ripple1 should lead ripple2")

        val end = evaluateOpeningRevealFrame(1f)
        assertEquals(0f, end.portalHaloAlpha, 0.0001f)
        assertEquals(0f, end.ripple1Alpha, 0.0001f)
        assertEquals(0f, end.ripple2Alpha, 0.0001f)
    }
}
