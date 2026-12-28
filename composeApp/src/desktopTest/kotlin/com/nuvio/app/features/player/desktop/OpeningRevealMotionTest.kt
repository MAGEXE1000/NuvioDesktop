package com.nuvio.app.features.player.desktop

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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

    @Test
    fun `OPENING_ECLIPSE_SKSL compiles cleanly on Skiko RuntimeEffect`() {
        val effect = compileOpeningEclipseEffect()
        assertNotNull(effect, "OPENING_ECLIPSE_SKSL must compile cleanly via Skiko RuntimeEffect.makeForShader")
        effect.close()
    }

    @Test
    fun `evaluateOpeningEclipseParams keeps loading subtle and opens portal cleanly to full transparency`() {
        val loading = evaluateOpeningEclipseParams(
            loadingProgress = 0.25f,
            readyBeatProgress = 0f,
            revealProgress = 0f,
            enterAlpha = 1f,
        )
        assertTrue(loading.intensity in 0.28f..0.36f, "loading intensity must stay subtle (got ${loading.intensity})")
        assertTrue(loading.veilAlpha in 0.46f..0.54f, "loading veilAlpha must stay translucent (got ${loading.veilAlpha})")
        assertEquals(0f, loading.revealExpansion, 0.0001f)
        assertEquals(0f, loading.revealActive, 0.0001f)
        assertEquals(1f, loading.globalAlpha, 0.0001f)

        val ready = evaluateOpeningEclipseParams(
            loadingProgress = 1f,
            readyBeatProgress = 1f,
            revealProgress = 0f,
            enterAlpha = 1f,
        )
        assertTrue(ready.intensity > loading.intensity && ready.intensity <= 0.48f, "ready beat glow must stay translucent and capped <=0.48 (got ${ready.intensity})")

        val midReveal = evaluateOpeningEclipseParams(
            loadingProgress = 1f,
            readyBeatProgress = 1f,
            revealProgress = 0.45f,
            enterAlpha = 1f,
        )
        assertEquals(0f, evaluateOpeningEclipseBackdropAlpha(0.45f), 0.0001f)
        assertTrue(midReveal.revealExpansion in 0.15f..0.85f)
        assertTrue(midReveal.revealActive > 0.85f)
        assertTrue(midReveal.intensity > 0.16f && midReveal.intensity <= 0.48f)

        var prevExpansion = 0f
        for (step in 1..20) {
            val rev = step / 20f
            val p = evaluateOpeningEclipseParams(1f, 1f, rev, 1f)
            assertTrue(p.revealExpansion >= prevExpansion, "revealExpansion must expand monotonically at rev=$rev")
            assertTrue(p.intensity <= 0.48f, "intensity must remain capped at <=0.48 at rev=$rev")
            prevExpansion = p.revealExpansion
        }

        val end = evaluateOpeningEclipseParams(
            loadingProgress = 1f,
            readyBeatProgress = 1f,
            revealProgress = 1f,
            enterAlpha = 1f,
        )
        assertEquals(0f, end.globalAlpha, 0.0001f)
        assertEquals(0f, end.intensity, 0.0001f)
        assertEquals(0f, end.veilAlpha, 0.0001f)
        assertEquals(0f, end.revealActive, 0.0001f)
        assertEquals(1f, end.revealExpansion, 0.0001f)
        assertEquals(1f, evaluateOpeningEclipseBackdropAlpha(0f), 0.0001f)
    }

    @Test
    fun `extractOpeningPaletteFromArgbPixels adapts to backdrop and logo hues cleanly`() {
        // Teal/cyan backdrop + crimson red logo (like Dexter): primary leans cyan/teal, secondary leans red
        val tealPixels = IntArray(40) { 0xFF145A66.toInt() }
        val crimsonLogoPixels = IntArray(20) { idx -> if (idx % 2 == 0) 0xFFD81B2A.toInt() else 0x00000000 }
        val dexterPalette = extractOpeningPaletteFromArgbPixels(
            artworkArgb = tealPixels,
            logoArgb = crimsonLogoPixels,
            fallbackAccent = Color(0xFF4C6FFF),
        )
        assertTrue(dexterPalette.primary.b > dexterPalette.primary.r && dexterPalette.primary.g > dexterPalette.primary.r, "primary should adapt to teal/cyan backdrop")
        assertTrue(dexterPalette.secondary.r > dexterPalette.secondary.g && dexterPalette.secondary.r > dexterPalette.secondary.b, "secondary should pick up crimson logo accent")
        assertTrue(dexterPalette.baseTint.r < 0.25f && dexterPalette.baseTint.g < 0.25f && dexterPalette.baseTint.b < 0.25f, "baseTint should stay dark-room moody")

        // Warm gold/amber backdrop extracts warm primary
        val warmPixels = IntArray(40) { 0xFFC98B2E.toInt() }
        val warmPalette = extractOpeningPaletteFromArgbPixels(
            artworkArgb = warmPixels,
            logoArgb = null,
            fallbackAccent = Color(0xFF4C6FFF),
        )
        assertTrue(warmPalette.primary.r > warmPalette.primary.b, "warm gold backdrop must extract warm primary")

        // Crushed black / transparent / null samples fall back cleanly to defaultOpeningAdaptivePalette
        val fallback = defaultOpeningAdaptivePalette(Color(0xFF5070E0))
        val blackPalette = extractOpeningPaletteFromArgbPixels(
            artworkArgb = IntArray(16) { 0xFF050505.toInt() },
            logoArgb = IntArray(8) { 0x00FFFFFF },
            fallbackAccent = Color(0xFF5070E0),
        )
        assertEquals(fallback, blackPalette)
    }

    @Test
    fun `lerpOpeningAdaptivePalette interpolates endpoints and clamps out-of-range fractions`() {
        val a = defaultOpeningAdaptivePalette(Color(0xFFE03030))
        val b = defaultOpeningAdaptivePalette(Color(0xFF2080E0))
        assertEquals(a, lerpOpeningAdaptivePalette(a, b, -0.5f))
        assertEquals(b, lerpOpeningAdaptivePalette(a, b, 1.5f))
        val mid = lerpOpeningAdaptivePalette(a, b, 0.5f)
        assertEquals((a.primary.r + b.primary.r) * 0.5f, mid.primary.r, 0.0001f)
        assertEquals((a.secondary.b + b.secondary.b) * 0.5f, mid.secondary.b, 0.0001f)
    }

    @Test
    fun `advanceOpeningShaderTimeSeconds clamps hitches and wraps safely`() {
        var t = 0f
        repeat(120) {
            t = advanceOpeningShaderTimeSeconds(t, 8.3333f)
        }
        assertEquals(1.0f, t, 0.01f)

        // Large 2000ms spike clamps to maxFrameStepMs (33ms = 0.033s)
        val afterSpike = advanceOpeningShaderTimeSeconds(t, 2000f)
        assertEquals(t + 0.033f, afterSpike, 0.0005f)

        // Negative or non-finite frame deltas must be ignored safely
        assertEquals(afterSpike, advanceOpeningShaderTimeSeconds(afterSpike, -25f), 0.0001f)
        assertEquals(afterSpike, advanceOpeningShaderTimeSeconds(afterSpike, Float.NaN), 0.0001f)

        // Wraps modulo 10_000s so trig uniforms retain full float32 precision
        val wrapped = advanceOpeningShaderTimeSeconds(9999.995f, 20f)
        assertTrue(wrapped in 0f..0.05f, "expected wrapped shader time near 0 (got $wrapped)")
    }
}
