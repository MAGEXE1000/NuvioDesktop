package com.nuvio.app.features.player.desktop

import kotlin.math.exp
import kotlin.math.pow

internal data class OpeningRevealFrame(
    val logoScale: Float,
    val logoAlpha: Float,
    val backdropScale: Float,
    val backdropAlpha: Float,
    val chromeAlpha: Float,
    val chromeOffsetYDp: Float,
    val glowAlpha: Float,
    val apertureProgress: Float,
    val vignetteAlpha: Float,
    val portalHaloAlpha: Float,
    val ripple1RadiusFraction: Float,
    val ripple1Alpha: Float,
    val ripple2RadiusFraction: Float,
    val ripple2Alpha: Float,
)

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun advanceOpeningRevealClockMs(
    currentElapsedMs: Float,
    frameDeltaMs: Float,
    maxFrameStepMs: Float = 33f,
): Float {
    val safeCurrent = if (currentElapsedMs.isFinite() && currentElapsedMs > 0f) currentElapsedMs else 0f
    val safeDelta = if (frameDeltaMs.isFinite()) frameDeltaMs.coerceIn(0f, maxFrameStepMs.coerceAtLeast(1f)) else 0f
    return safeCurrent + safeDelta
}

internal fun advanceOpeningLoadingProgress(
    currentProgress: Float,
    externalProgress: Float?,
    isReady: Boolean,
    deltaMs: Float,
): Float {
    val current = if (currentProgress.isFinite()) currentProgress.coerceIn(0f, 1f) else 0f
    val dt = (if (deltaMs.isFinite()) deltaMs else 0f).coerceIn(0f, 50f) / 1000f
    if (dt <= 0f) return current
    if (isReady) {
        val next = current + maxOf(dt * 3.2f, (1f - current) * (1f - exp(-dt * 12f)))
        return if (next >= 0.995f) 1f else next.coerceIn(current, 1f)
    }
    if (externalProgress != null && externalProgress.isFinite()) {
        if (current >= 0.96f) return current
        val target = externalProgress.coerceIn(0.02f, 0.96f)
        val alpha = 1f - exp(-dt * 6.5f)
        val next = current + (target - current) * alpha
        return next.coerceIn(current, 0.96f)
    }
    if (current >= 0.90f) return current
    val next = current + (0.90f - current) * (1f - exp(-dt * 1.35f))
    return next.coerceIn(current, 0.90f)
}

/**
 * Pure GPU-layer motion evaluator for the loading-to-playback opening transition.
 *
 * Evaluated strictly inside Compose `.graphicsLayer { ... }` and `Canvas` draw lambdas so the
 * full 1040 ms cinema fly-through runs at native refresh rate (60/120/144+ Hz) with zero recompositions.
 */
internal fun evaluateOpeningRevealFrame(progress: Float): OpeningRevealFrame {
    val t = progress.coerceIn(0f, 1f)

    // Beat 1 (0.00 -> 0.14): Progress chrome & corner buttons glide away cleanly.
    val chromeOut = smoothstep(0.0f, 0.14f, t)
    val chromeAlpha = 1f - chromeOut
    val chromeOffsetYDp = 14f * chromeOut

    // Beat 2 (0.00 -> 0.14): Subtle anticipation inhale (1.0 -> 0.965), then Beat 3 (0.14 -> 1.00):
    // snappy, seamless zoom-through to 5.2x, staying crisp through 0.42 before feathering to 0.
    val inhale = smoothstep(0.0f, 0.14f, t)
    val flyT = ((t - 0.14f) / 0.86f).coerceIn(0f, 1f)
    val flyCurve = flyT.pow(1.75f)
    val logoScale = if (t <= 0.14f) {
        1f - 0.035f * inhale
    } else {
        0.965f + (5.2f - 0.965f) * flyCurve
    }
    val logoAlpha = 1f - smoothstep(0.42f, 0.86f, t)

    // 3D depth parallax backdrop zoom (1.0x -> 1.28x) starts right after logo launch for crisp foreground separation.
    val backdropEase = smoothstep(0.18f, 0.86f, t)
    val backdropScale = 1f + 0.28f * backdropEase
    val backdropAlpha = 1f - smoothstep(0.12f, 0.78f, t)

    // Soft cinema accent bloom pulsing gently on takeoff (~0.24) and clearing before end.
    val glowIn = smoothstep(0.06f, 0.24f, t)
    val glowOut = 1f - smoothstep(0.32f, 0.76f, t)
    val glowAlpha = 0.38f * glowIn * glowOut

    // Radial cinema aperture expanding from the center with a luminous portal gradient rim.
    val apertureProgress = smoothstep(0.16f, 1.0f, t)
    val vignetteIn = smoothstep(0.10f, 0.22f, t)
    val vignetteOut = 1f - smoothstep(0.48f, 0.96f, t)
    val vignetteAlpha = 0.78f * vignetteIn * vignetteOut

    val portalIn = smoothstep(0.08f, 0.26f, t)
    val portalOut = 1f - smoothstep(0.42f, 0.92f, t)
    val portalHaloAlpha = 0.34f * portalIn * portalOut

    // Primary and secondary light-ripple shockwaves radiating outward from the logo takeoff.
    val r1T = smoothstep(0.10f, 0.84f, t)
    val ripple1RadiusFraction = if (t <= 0.10f) 0f else 0.05f + 1.40f * r1T
    val r1Fade = if (t >= 0.84f) 0f else smoothstep(0.10f, 0.22f, t) * (1f - smoothstep(0.36f, 0.84f, t))
    val ripple1Alpha = 0.42f * r1Fade

    val r2T = smoothstep(0.20f, 0.96f, t)
    val ripple2RadiusFraction = if (t <= 0.20f) 0f else 0.02f + 1.23f * r2T
    val r2Fade = if (t >= 0.96f) 0f else smoothstep(0.20f, 0.32f, t) * (1f - smoothstep(0.48f, 0.96f, t))
    val ripple2Alpha = 0.24f * r2Fade

    return OpeningRevealFrame(
        logoScale = logoScale,
        logoAlpha = logoAlpha,
        backdropScale = backdropScale,
        backdropAlpha = backdropAlpha,
        chromeAlpha = chromeAlpha,
        chromeOffsetYDp = chromeOffsetYDp,
        glowAlpha = glowAlpha,
        apertureProgress = apertureProgress,
        vignetteAlpha = vignetteAlpha,
        portalHaloAlpha = portalHaloAlpha,
        ripple1RadiusFraction = ripple1RadiusFraction,
        ripple1Alpha = ripple1Alpha,
        ripple2RadiusFraction = ripple2RadiusFraction,
        ripple2Alpha = ripple2Alpha,
    )
}
