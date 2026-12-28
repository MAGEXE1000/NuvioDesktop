package com.nuvio.app.features.player.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import coil3.BitmapImage
import coil3.Image
import coil3.toBitmap
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal data class OpeningRgb(
    val r: Float,
    val g: Float,
    val b: Float,
)

internal data class OpeningAdaptivePalette(
    val primary: OpeningRgb,
    val secondary: OpeningRgb,
    val baseTint: OpeningRgb,
)

internal data class OpeningEclipseParams(
    val revealExpansion: Float,
    val revealActive: Float,
    val intensity: Float,
    val veilAlpha: Float,
    val globalAlpha: Float,
)

private fun eclipseSmoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val l = (maxC + minC) * 0.5f
    val d = maxC - minC
    if (d < 1e-5f) return floatArrayOf(0f, 0f, l)
    val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
    val h = when (maxC) {
        r -> ((g - b) / d + (if (g < b) 6f else 0f)) * 60f
        g -> ((b - r) / d + 2f) * 60f
        else -> ((r - g) / d + 4f) * 60f
    }
    return floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

private fun hslToOpeningRgb(hDeg: Float, s: Float, l: Float): OpeningRgb {
    val h = (((hDeg % 360f) + 360f) % 360f) / 360f
    val sat = s.coerceIn(0f, 1f)
    val lig = l.coerceIn(0f, 1f)
    if (sat < 1e-4f) return OpeningRgb(lig, lig, lig)
    val q = if (lig < 0.5f) lig * (1f + sat) else lig + sat - lig * sat
    val p = 2f * lig - q
    fun hue2rgb(tIn: Float): Float {
        var t = tIn
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 0.5f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
    }
    return OpeningRgb(
        r = hue2rgb(h + 1f / 3f).coerceIn(0f, 1f),
        g = hue2rgb(h).coerceIn(0f, 1f),
        b = hue2rgb(h - 1f / 3f).coerceIn(0f, 1f),
    )
}

private fun circularHueDistanceDeg(a: Float, b: Float): Float {
    val diff = abs(((a - b) % 360f + 540f) % 360f - 180f)
    return diff
}

internal fun defaultOpeningAdaptivePalette(accentColor: Color): OpeningAdaptivePalette {
    val hsl = rgbToHsl(accentColor.red, accentColor.green, accentColor.blue)
    val hasHue = hsl[1] >= 0.18f
    val primaryHue = if (hasHue) hsl[0] else 224f
    val secondaryHue = if (hasHue) (primaryHue + 38f) % 360f else 258f
    val primarySat = if (hasHue) hsl[1].coerceIn(0.46f, 0.72f) else 0.52f
    return OpeningAdaptivePalette(
        primary = hslToOpeningRgb(primaryHue, primarySat, 0.50f),
        secondary = hslToOpeningRgb(secondaryHue, (primarySat * 0.88f).coerceIn(0.42f, 0.68f), 0.46f),
        baseTint = hslToOpeningRgb(primaryHue, 0.34f, 0.095f),
    )
}

internal fun lerpOpeningAdaptivePalette(
    a: OpeningAdaptivePalette,
    b: OpeningAdaptivePalette,
    fraction: Float,
): OpeningAdaptivePalette {
    val t = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 1f
    if (t <= 0f) return a
    if (t >= 1f) return b
    return OpeningAdaptivePalette(
        primary = OpeningRgb(
            lerpFloat(a.primary.r, b.primary.r, t),
            lerpFloat(a.primary.g, b.primary.g, t),
            lerpFloat(a.primary.b, b.primary.b, t),
        ),
        secondary = OpeningRgb(
            lerpFloat(a.secondary.r, b.secondary.r, t),
            lerpFloat(a.secondary.g, b.secondary.g, t),
            lerpFloat(a.secondary.b, b.secondary.b, t),
        ),
        baseTint = OpeningRgb(
            lerpFloat(a.baseTint.r, b.baseTint.r, t),
            lerpFloat(a.baseTint.g, b.baseTint.g, t),
            lerpFloat(a.baseTint.b, b.baseTint.b, t),
        ),
    )
}

private data class HueBucketSummary(
    val hueDeg: Float,
    val saturation: Float,
    val lightness: Float,
    val weight: Float,
)

private fun analyzeChromaticHueBuckets(pixels: IntArray?): List<HueBucketSummary> {
    if (pixels == null || pixels.isEmpty()) return emptyList()
    val bucketCount = 12
    val weightSum = FloatArray(bucketCount)
    val hueWeightedSin = FloatArray(bucketCount)
    val hueWeightedCos = FloatArray(bucketCount)
    val satWeightedSum = FloatArray(bucketCount)
    val ligWeightedSum = FloatArray(bucketCount)

    for (argb in pixels) {
        val alpha = (argb ushr 24) and 0xFF
        if (alpha < 128) continue
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val hsl = rgbToHsl(r, g, b)
        val hue = hsl[0]
        val sat = hsl[1]
        val lig = hsl[2]
        if (lig < 0.05f || lig > 0.94f || sat < 0.14f) continue

        // Prefer balanced midtones; avoid blown highlights or crushed mud
        val midtoneWeight = 1f - abs(lig - 0.48f).coerceAtMost(0.45f) * 1.45f
        val sampleWeight = sat.pow(1.35f) * midtoneWeight.coerceAtLeast(0.12f)
        val bucket = ((hue / 30f).toInt()).coerceIn(0, bucketCount - 1)
        val rad = Math.toRadians(hue.toDouble())
        weightSum[bucket] += sampleWeight
        hueWeightedSin[bucket] += (kotlin.math.sin(rad) * sampleWeight).toFloat()
        hueWeightedCos[bucket] += (kotlin.math.cos(rad) * sampleWeight).toFloat()
        satWeightedSum[bucket] += sat * sampleWeight
        ligWeightedSum[bucket] += lig * sampleWeight
    }

    return buildList {
        for (i in 0 until bucketCount) {
            val w = weightSum[i]
            if (w <= 0.01f) continue
            val avgRad = kotlin.math.atan2(hueWeightedSin[i].toDouble(), hueWeightedCos[i].toDouble())
            val avgHue = ((Math.toDegrees(avgRad).toFloat() % 360f) + 360f) % 360f
            add(
                HueBucketSummary(
                    hueDeg = avgHue,
                    saturation = (satWeightedSum[i] / w).coerceIn(0f, 1f),
                    lightness = (ligWeightedSum[i] / w).coerceIn(0f, 1f),
                    weight = w,
                ),
            )
        }
    }.sortedByDescending { it.weight }
}

internal fun extractOpeningPaletteFromArgbPixels(
    artworkArgb: IntArray?,
    logoArgb: IntArray?,
    fallbackAccent: Color,
): OpeningAdaptivePalette {
    val fallback = defaultOpeningAdaptivePalette(fallbackAccent)
    val artBuckets = analyzeChromaticHueBuckets(artworkArgb)
    val logoBuckets = analyzeChromaticHueBuckets(logoArgb)

    val topArt = artBuckets.firstOrNull()
    val topLogo = logoBuckets.firstOrNull()

    if (topArt == null && topLogo == null) return fallback

    val primaryBucket = topArt ?: topLogo!!
    val primaryHue = primaryBucket.hueDeg
    val primarySat = primaryBucket.saturation.coerceIn(0.48f, 0.76f)
    val primaryLig = primaryBucket.lightness.coerceIn(0.42f, 0.56f)
    val primaryRgb = hslToOpeningRgb(primaryHue, primarySat, primaryLig)

    // Choose secondary color:
    // 1. Vivid logo accent if distinct from backdrop primary (e.g., crimson title logo over cool dark artwork)
    // 2. Otherwise strongest distinct backdrop hue (>= 45 deg away)
    // 3. Otherwise harmonious analogous +42 deg shift so dual-tone liquid gradients always breathe
    val distinctLogo = logoBuckets.firstOrNull {
        it.saturation >= 0.34f && circularHueDistanceDeg(it.hueDeg, primaryHue) >= 32f
    } ?: topLogo?.takeIf { it.saturation >= 0.42f && topArt == null }

    val distinctArt = artBuckets.firstOrNull {
        it !== primaryBucket && circularHueDistanceDeg(it.hueDeg, primaryHue) >= 45f
    }

    val secondaryRgb = when {
        distinctLogo != null -> hslToOpeningRgb(
            distinctLogo.hueDeg,
            distinctLogo.saturation.coerceIn(0.52f, 0.78f),
            distinctLogo.lightness.coerceIn(0.44f, 0.56f),
        )
        distinctArt != null -> hslToOpeningRgb(
            distinctArt.hueDeg,
            distinctArt.saturation.coerceIn(0.46f, 0.72f),
            distinctArt.lightness.coerceIn(0.42f, 0.54f),
        )
        else -> hslToOpeningRgb(
            (primaryHue + 42f) % 360f,
            (primarySat * 0.88f).coerceIn(0.44f, 0.70f),
            (primaryLig * 0.94f).coerceIn(0.40f, 0.54f),
        )
    }

    val baseTint = hslToOpeningRgb(
        primaryHue,
        primaryBucket.saturation.coerceIn(0.28f, 0.44f),
        0.095f,
    )

    return OpeningAdaptivePalette(
        primary = primaryRgb,
        secondary = secondaryRgb,
        baseTint = baseTint,
    )
}

internal fun sampleArgbGridFromCoilImage(
    image: Image,
    cols: Int = 20,
    rows: Int = 12,
): IntArray? = runCatching {
    val safeCols = cols.coerceIn(4, 32)
    val safeRows = rows.coerceIn(4, 32)
    val directBitmap = (image as? BitmapImage)?.bitmap
    if (directBitmap != null) {
        if (directBitmap.isEmpty || directBitmap.width <= 0 || directBitmap.height <= 0) return@runCatching null
        val samples = IntArray(safeCols * safeRows)
        var idx = 0
        for (ry in 0 until safeRows) {
            val py = (((ry + 0.5f) / safeRows) * directBitmap.height).toInt().coerceIn(0, directBitmap.height - 1)
            for (cx in 0 until safeCols) {
                val px = (((cx + 0.5f) / safeCols) * directBitmap.width).toInt().coerceIn(0, directBitmap.width - 1)
                samples[idx++] = directBitmap.getColor(px, py)
            }
        }
        return@runCatching samples
    }

    val scaled = image.toBitmap(safeCols, safeRows)
    try {
        if (scaled.isEmpty || scaled.width <= 0 || scaled.height <= 0) return@runCatching null
        val w = scaled.width
        val h = scaled.height
        val samples = IntArray(safeCols * safeRows)
        var idx = 0
        for (ry in 0 until safeRows) {
            val py = (((ry + 0.5f) / safeRows) * h).toInt().coerceIn(0, h - 1)
            for (cx in 0 until safeCols) {
                val px = (((cx + 0.5f) / safeCols) * w).toInt().coerceIn(0, w - 1)
                samples[idx++] = scaled.getColor(px, py)
            }
        }
        samples
    } finally {
        scaled.close()
    }
}.getOrNull()

internal fun advanceOpeningShaderTimeSeconds(
    currentTimeSeconds: Float,
    frameDeltaMs: Float,
    maxFrameStepMs: Float = 33f,
): Float {
    val safeCurrent = if (currentTimeSeconds.isFinite() && currentTimeSeconds >= 0f) {
        currentTimeSeconds
    } else {
        0f
    }
    val safeDeltaMs = if (frameDeltaMs.isFinite()) {
        frameDeltaMs.coerceIn(0f, maxFrameStepMs.coerceAtLeast(1f))
    } else {
        0f
    }
    val next = safeCurrent + safeDeltaMs / 1000f
    return if (next >= 10_000f) next % 10_000f else next
}

internal fun evaluateOpeningEclipseBackdropAlpha(revealProgress: Float): Float {
    val t = if (revealProgress.isFinite()) revealProgress.coerceIn(0f, 1f) else 0f
    return 1f - eclipseSmoothstep(0.03f, 0.30f, t)
}

internal fun evaluateOpeningEclipseParams(
    loadingProgress: Float,
    readyBeatProgress: Float,
    revealProgress: Float,
    enterAlpha: Float,
): OpeningEclipseParams {
    val load = if (loadingProgress.isFinite()) loadingProgress.coerceIn(0f, 1f) else 0f
    val ready = if (readyBeatProgress.isFinite()) readyBeatProgress.coerceIn(0f, 1f) else 0f
    val rev = if (revealProgress.isFinite()) revealProgress.coerceIn(0f, 1f) else 0f
    val enter = if (enterAlpha.isFinite()) enterAlpha.coerceIn(0f, 1f) else 0f

    val readyEase = eclipseSmoothstep(0f, 1f, ready)
    val revExpansion = eclipseSmoothstep(0.04f, 0.98f, rev)
    val revealActive = eclipseSmoothstep(0.01f, 0.14f, rev) * (1f - eclipseSmoothstep(0.84f, 1.0f, rev))

    // Kept softly translucent so the dimmed movie backdrop shines gently through the flowing halftone liquid.
    val loadIntensity = 0.28f + 0.07f * load
    val readyBoost = 0.05f * readyEase * (1f - eclipseSmoothstep(0.45f, 0.92f, rev))
    val sweepBoost = 0.05f * eclipseSmoothstep(0.04f, 0.28f, rev) * (1f - eclipseSmoothstep(0.58f, 0.98f, rev))
    val revealFade = 1f - eclipseSmoothstep(0.74f, 1.0f, rev)
    val intensity = ((loadIntensity + readyBoost + sweepBoost) * revealFade).coerceIn(0f, 0.48f)

    // Translucent dark obsidian veil behind the full-screen fluid halftone; clears inside the reveal wave.
    val veilBase = 0.48f + 0.06f * eclipseSmoothstep(0.02f, 0.16f, rev)
    val veilAlpha = (veilBase * (1f - eclipseSmoothstep(0.86f, 1.0f, rev))).coerceIn(0f, 1f)

    val globalAlpha = (enter * (1f - eclipseSmoothstep(0.92f, 1.0f, rev))).coerceIn(0f, 1f)

    return OpeningEclipseParams(
        revealExpansion = revExpansion,
        revealActive = revealActive.coerceIn(0f, 1f),
        intensity = intensity,
        veilAlpha = veilAlpha,
        globalAlpha = globalAlpha,
    )
}

internal const val OPENING_ECLIPSE_SKSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float uCornerRadius;
uniform float uRevealThreshold;
uniform float uRevealActive;
uniform float uIntensity;
uniform float uVeilAlpha;
uniform float uGlobalAlpha;
uniform float uDotPitch;
uniform float3 uColorPrimary;
uniform float3 uColorSecondary;
uniform float3 uColorBaseTint;

float hash21(float2 p) {
    p = fract(p * float2(0.1031, 0.1030));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}

float noise2(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm2(float2 p) {
    float v = 0.56 * noise2(p);
    p = float2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80) * 2.04 + float2(13.7, 7.3);
    return v + 0.44 * noise2(p);
}

half4 main(float2 fragCoord) {
    float minDim = max(min(uResolution.x, uResolution.y), 1.0);
    float2 p = (fragCoord - uResolution * 0.5) / minDim;
    float r = length(p);
    float t = uTime * 0.62;

    // 2-stage lively domain-warped liquid currents flowing across the entire viewport
    float2 uv = p * 1.42;
    float2 q = float2(
        fbm2(uv + float2(t * 0.42, -t * 0.31)),
        fbm2(uv + float2(-t * 0.34, t * 0.44) + float2(5.2, 1.3))
    );
    float2 rFlow = float2(
        fbm2(uv + 1.85 * q + float2(1.7, 9.2) + float2(t * 0.56, t * 0.28)),
        fbm2(uv + 1.85 * q + float2(8.3, 2.8) + float2(-t * 0.46, -t * 0.52))
    );
    float liquidBase = fbm2(uv + 1.80 * rFlow + float2(-t * 0.32, t * 0.38));
    float shear = 0.5 + 0.5 * sin(uv.x * 1.8 - uv.y * 1.4 + q.x * 2.6 + t * 0.62);
    float liquid = mix(liquidBase, liquidBase * 0.68 + shear * 0.32, 0.55);

    // Sculpted dark-room contrast: moody dark valleys vs flowing luminous silk plumes
    float centerCalm = mix(0.60, 1.0, smoothstep(0.05, 0.46, r));
    float fieldEnergy = pow(clamp((liquid - 0.18) * 1.48, 0.0, 1.0), 1.45) * centerCalm;

    // Distinct weaving ink streams across primary, secondary, and baseTint
    float streamMix = smoothstep(0.22, 0.78, clamp(q.x * 0.48 + rFlow.y * 0.34 + shear * 0.28, 0.0, 1.0));
    float3 fluidRgb = mix(uColorPrimary, uColorSecondary, streamMix);
    fluidRgb = mix(uColorBaseTint * 1.55, fluidRgb, smoothstep(0.14, 0.66, liquid));
    float plumeGlow = clamp(length(rFlow - float2(0.5)) * 1.40, 0.0, 1.0) * shear;
    fluidRgb += mix(uColorPrimary, uColorSecondary, 0.5) * (plumeGlow * 0.24);

    // Organic, uneven liquid dissolve reveal starting near center (zero ring/circle outline)
    float radialNorm = r / max(uCornerRadius, 0.5);
    float macroBlob = fbm2(p * 1.18 + q * 1.85 + float2(t * 0.30, -t * 0.24)) - 0.5;
    float microEdge = liquid - 0.5;
    float dissolveHeight = radialNorm * 0.68 + macroBlob * 0.84 + microEdge * 0.36;
    float delta = dissolveHeight - uRevealThreshold;
    float presence = mix(1.0, smoothstep(-0.24, 0.24, delta), uRevealActive);

    // Subtle wispy mist shimmering along the irregular melting frontier
    float edgeMist = smoothstep(0.32, 0.0, abs(delta)) * uRevealActive * (0.45 + 0.85 * liquid);

    // Full-screen halftone micro-dot matrix with lively dot swell & subtle sparkle
    float pitch = max(uDotPitch, 3.0);
    float2 cellId = floor(fragCoord / pitch);
    float2 cellUv = fract(fragCoord / pitch) - 0.5;
    float cellDist = length(cellUv);
    float cellHash = hash21(cellId);
    float twinkle = 0.88 + 0.12 * sin(cellHash * 6.28318 + uTime * 1.15);

    float dotPresence = mix(
        1.0,
        smoothstep(-0.24, 0.24, delta + (cellHash - 0.5) * 0.22 * uRevealActive),
        uRevealActive
    );
    float dotEnergy = clamp((fieldEnergy * dotPresence + edgeMist * 0.65) * twinkle, 0.0, 1.0);
    float dotRadius = mix(0.06, 0.45, pow(max(dotEnergy, 0.0), 0.78)) * dotPresence;
    float dotMask = smoothstep(dotRadius + 0.10, dotRadius - 0.10, cellDist) * dotPresence;

    float textureMod = mix(0.34, 1.22, dotMask) * twinkle;

    // Adaptive obsidian dark wash across un-dissolved areas (0 inside live video opening)
    float darkAlpha = uVeilAlpha * presence;
    float3 darkRgb = mix(float3(0.014, 0.016, 0.024), uColorBaseTint * 0.65, 0.62);

    // Strict premultiplied RGBA output
    float3 glowRgb = fluidRgb * ((fieldEnergy * dotPresence * textureMod + edgeMist * (0.28 + 0.52 * dotMask)) * uIntensity);
    float glowAlpha = clamp(max(glowRgb.r, max(glowRgb.g, glowRgb.b)), 0.0, 1.0);
    float outA = clamp(darkAlpha + glowAlpha * (1.0 - darkAlpha), 0.0, 1.0) * uGlobalAlpha;
    float3 rawRgb = (darkRgb * darkAlpha * (1.0 - glowAlpha * 0.42) + glowRgb) * uGlobalAlpha;
    float3 outRgb = min(rawRgb, float3(outA));
    return half4(outRgb, outA);
}
"""

internal fun compileOpeningEclipseEffect(): RuntimeEffect? =
    runCatching { RuntimeEffect.makeForShader(OPENING_ECLIPSE_SKSL) }.getOrNull()

private val cachedOpeningEclipseEffect: RuntimeEffect? by lazy {
    compileOpeningEclipseEffect()
}

internal fun prewarmOpeningEclipseShader() {
    runCatching { cachedOpeningEclipseEffect }
}

internal class OpeningEclipseRenderer : AutoCloseable {
    private val builder: RuntimeShaderBuilder? = cachedOpeningEclipseEffect?.let { effect ->
        runCatching { RuntimeShaderBuilder(effect) }.getOrNull()
    }
    private val paint: Paint? = builder?.let {
        runCatching {
            Paint().apply {
                isAntiAlias = false
                isDither = true
            }
        }.getOrNull()
    }
    private var smoothedPalette: OpeningAdaptivePalette? = null
    private var lastDrawTimeSec: Float = -1f
    private var closed = false

    fun draw(
        scope: DrawScope,
        timeSeconds: Float,
        params: OpeningEclipseParams,
        targetPalette: OpeningAdaptivePalette,
    ) {
        if (closed || params.globalAlpha <= 0.001f || scope.size.width <= 1f || scope.size.height <= 1f) {
            return
        }

        val currentPalette = smoothedPalette
        val palette = if (currentPalette == null) {
            smoothedPalette = targetPalette
            targetPalette
        } else {
            val dtSec = if (lastDrawTimeSec >= 0f && timeSeconds >= lastDrawTimeSec) {
                (timeSeconds - lastDrawTimeSec).coerceIn(0f, 0.05f)
            } else {
                0.016f
            }
            val blendFraction = 1f - exp(-dtSec * 4.5f)
            lerpOpeningAdaptivePalette(currentPalette, targetPalette, blendFraction).also {
                smoothedPalette = it
            }
        }
        lastDrawTimeSec = timeSeconds

        val minDim = minOf(scope.size.width, scope.size.height).coerceAtLeast(1f)
        val cornerRadiusNorm = hypot(scope.size.width * 0.5, scope.size.height * 0.5).toFloat() / minDim
        val revealThreshold = -0.85f + 2.40f * params.revealExpansion

        val shaderBuilder = builder
        val skiaPaint = paint
        if (shaderBuilder != null && skiaPaint != null) {
            val drawnWithShader = runCatching {
                val dotPitch = (6.0f * scope.density).coerceIn(5.0f, 13.0f)
                shaderBuilder.uniform("uResolution", scope.size.width, scope.size.height)
                shaderBuilder.uniform("uTime", timeSeconds)
                shaderBuilder.uniform("uCornerRadius", cornerRadiusNorm)
                shaderBuilder.uniform("uRevealThreshold", revealThreshold)
                shaderBuilder.uniform("uRevealActive", params.revealActive)
                shaderBuilder.uniform("uIntensity", params.intensity)
                shaderBuilder.uniform("uVeilAlpha", params.veilAlpha)
                shaderBuilder.uniform("uGlobalAlpha", params.globalAlpha)
                shaderBuilder.uniform("uDotPitch", dotPitch)
                shaderBuilder.uniform("uColorPrimary", palette.primary.r, palette.primary.g, palette.primary.b)
                shaderBuilder.uniform("uColorSecondary", palette.secondary.r, palette.secondary.g, palette.secondary.b)
                shaderBuilder.uniform("uColorBaseTint", palette.baseTint.r, palette.baseTint.g, palette.baseTint.b)
                val shader = shaderBuilder.makeShader()
                try {
                    skiaPaint.shader = shader
                    scope.drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRect(
                            Rect.makeWH(scope.size.width, scope.size.height),
                            skiaPaint,
                        )
                    }
                } finally {
                    skiaPaint.shader = null
                    shader.close()
                }
            }.isSuccess
            if (drawnWithShader) return
        }

        drawFallbackEclipse(scope, params, palette)
    }

    private fun drawFallbackEclipse(
        scope: DrawScope,
        params: OpeningEclipseParams,
        palette: OpeningAdaptivePalette,
    ) {
        val center = Offset(scope.size.width * 0.5f, scope.size.height * 0.5f)
        val cornerPx = hypot(scope.size.width * 0.5, scope.size.height * 0.5).toFloat().coerceAtLeast(1f)
        val baseDark = Color(palette.baseTint.r, palette.baseTint.g, palette.baseTint.b)
        val primaryColor = Color(palette.primary.r, palette.primary.g, palette.primary.b)
        val secondaryColor = Color(palette.secondary.r, palette.secondary.g, palette.secondary.b)
        val clearFade = (1f - params.revealExpansion).coerceIn(0f, 1f) * params.globalAlpha

        scope.drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to baseDark.copy(alpha = params.veilAlpha * 0.85f * clearFade),
                    0.45f to primaryColor.copy(alpha = params.intensity * 0.34f * clearFade),
                    0.82f to secondaryColor.copy(alpha = params.intensity * 0.30f * clearFade),
                    1.0f to baseDark.copy(alpha = params.veilAlpha * clearFade),
                ),
                center = center,
                radius = cornerPx,
            ),
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { paint?.shader = null }
        runCatching { paint?.close() }
        runCatching { builder?.close() }
    }
}
