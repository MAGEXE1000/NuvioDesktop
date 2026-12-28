package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Dark-room-safe adaptive colors derived from a movie or show's artwork.
 *
 * - [accent]: Normalized, readable highlight for seekbars, active indicators, and primary buttons.
 * - [vignetteTint]: Deep low-light tint (L ~ 0.095) matching `OpeningEclipseShader`'s `baseTint`
 *   for subtle hero/backdrop vignettes without crushing details.
 * - [glowColor]: Soft translucent glow (default alpha ~ 0.36f) suitable for scrubber halos and
 *   button rim highlights; callers may override alpha with `.copy(alpha = ...)`.
 */
data class AdaptiveShowAccent(
    val accent: Color,
    val vignetteTint: Color,
    val glowColor: Color,
)

private const val DEFAULT_FALLBACK_HUE_DEG = 224f
private const val MIN_CHROMATIC_ALPHA = 0.5f
private const val MIN_CHROMATIC_SAT = 0.14f
private const val MIN_CHROMATIC_LIG = 0.05f
private const val MAX_CHROMATIC_LIG = 0.94f
private const val VIGNETTE_LIGHTNESS = 0.095f
private const val DEFAULT_GLOW_ALPHA = 0.36f
private const val FALLBACK_GLOW_ALPHA = 0.28f

/**
 * Derives a tasteful, dark-room-safe [AdaptiveShowAccent] from an optional [dominantColor].
 *
 * If [dominantColor] is null, mostly transparent, or near-achromatic (black/white/grey),
 * the palette gracefully falls back to [fallbackAccent] while still providing a cohesive
 * dark [vignetteTint] matching `OpeningEclipseShader`.
 */
fun deriveAdaptiveShowAccent(
    dominantColor: Color?,
    fallbackAccent: Color,
): AdaptiveShowAccent {
    if (dominantColor == null || dominantColor.alpha < MIN_CHROMATIC_ALPHA) {
        return fallbackAdaptiveShowAccent(fallbackAccent)
    }

    val hsl = rgbToHsl(dominantColor.red, dominantColor.green, dominantColor.blue)
    val hue = hsl[0]
    val sat = hsl[1]
    val lig = hsl[2]

    if (sat < MIN_CHROMATIC_SAT || lig < MIN_CHROMATIC_LIG || lig > MAX_CHROMATIC_LIG) {
        return fallbackAdaptiveShowAccent(fallbackAccent)
    }

    return buildNormalizedAdaptiveAccent(hueDeg = hue, saturation = sat, lightness = lig)
}

/**
 * Extracts a dominant hue from raw ARGB pixel grids using a 12-bucket weighted hue histogram
 * matching `OpeningEclipseShader`, then normalizes it into a dark-room-safe [AdaptiveShowAccent].
 *
 * Prefers balanced midtone pixels from [artworkArgb], falling back to [logoArgb] and finally
 * [fallbackAccent] when artwork is absent or near-monochrome.
 */
fun deriveAdaptiveShowAccentFromArgb(
    artworkArgb: IntArray?,
    logoArgb: IntArray?,
    fallbackAccent: Color,
): AdaptiveShowAccent {
    val artBuckets = analyzeChromaticHueBuckets(artworkArgb)
    val logoBuckets = analyzeChromaticHueBuckets(logoArgb)

    val topArt = artBuckets.firstOrNull()
    val topLogo = logoBuckets.firstOrNull()
    val primaryBucket = topArt ?: topLogo ?: return fallbackAdaptiveShowAccent(fallbackAccent)

    val primaryHue = primaryBucket.hueDeg
    val distinctLogo = logoBuckets.firstOrNull {
        it.saturation >= 0.34f && circularHueDistanceDeg(it.hueDeg, primaryHue) >= 32f
    }

    val base = buildNormalizedAdaptiveAccent(
        hueDeg = primaryHue,
        saturation = primaryBucket.saturation,
        lightness = primaryBucket.lightness,
    )

    // Keep seekbar/button accent cohesive to artwork primary, while letting a vivid distinct logo
    // gently warm/cool the soft glow halo just like OpeningEclipseShader's dual-tone plume.
    val glowColor = if (distinctLogo != null) {
        val secondary = hslToColor(
            hDeg = distinctLogo.hueDeg,
            s = distinctLogo.saturation.coerceIn(0.46f, 0.72f),
            l = normalizeAccentLightness(distinctLogo.hueDeg, distinctLogo.lightness),
        )
        lerpColor(base.accent, secondary, 0.35f).copy(alpha = DEFAULT_GLOW_ALPHA)
    } else {
        base.glowColor
    }

    return base.copy(glowColor = glowColor)
}

/**
 * Convenience helper returning [derived] when [enabled] is true, or a clean fallback palette
 * built solely from [fallbackAccent] when adaptive tinting is disabled in Settings.
 */
fun resolveAdaptiveShowAccent(
    enabled: Boolean,
    derived: AdaptiveShowAccent,
    fallbackAccent: Color,
): AdaptiveShowAccent = if (enabled) derived else fallbackAdaptiveShowAccent(fallbackAccent)

private fun fallbackAdaptiveShowAccent(fallbackAccent: Color): AdaptiveShowAccent {
    val fbHsl = rgbToHsl(fallbackAccent.red, fallbackAccent.green, fallbackAccent.blue)
    val hasHue = fbHsl[1] >= 0.18f
    val vignetteHue = if (hasHue) fbHsl[0] else DEFAULT_FALLBACK_HUE_DEG
    val vignetteTint = hslToColor(vignetteHue, 0.34f, VIGNETTE_LIGHTNESS)
    return AdaptiveShowAccent(
        accent = fallbackAccent,
        vignetteTint = vignetteTint,
        glowColor = fallbackAccent.copy(alpha = if (hasHue) DEFAULT_GLOW_ALPHA else FALLBACK_GLOW_ALPHA),
    )
}

private fun buildNormalizedAdaptiveAccent(
    hueDeg: Float,
    saturation: Float,
    lightness: Float,
): AdaptiveShowAccent {
    val normSat = saturation.coerceIn(0.48f, 0.76f)
    val normLig = normalizeAccentLightness(hueDeg, lightness)
    val accent = hslToColor(hueDeg, normSat, normLig)
    val vignetteTint = hslToColor(hueDeg, saturation.coerceIn(0.28f, 0.44f), VIGNETTE_LIGHTNESS)
    val glowColor = hslToColor(
        hueDeg,
        normSat.coerceIn(0.46f, 0.72f),
        (normLig + 0.04f).coerceIn(0.50f, 0.66f),
    ).copy(alpha = DEFAULT_GLOW_ALPHA)
    return AdaptiveShowAccent(
        accent = accent,
        vignetteTint = vignetteTint,
        glowColor = glowColor,
    )
}

/**
 * Normalizes lightness into a dark-room-safe, readable range while compensating lightly for
 * perceived luminance differences (yellow/green appear much brighter than deep blue/violet
 * at identical HSL lightness).
 */
private fun normalizeAccentLightness(hueDeg: Float, rawLightness: Float): Float {
    val h = ((hueDeg % 360f) + 360f) % 360f
    // Warm yellows/limes (45..160 deg) look harsher at high L; blues/violets (210..290 deg) look darker.
    val isBrightHue = h in 40f..170f
    val isDeepHue = h in 210f..290f
    val minL = when {
        isBrightHue -> 0.46f
        isDeepHue -> 0.54f
        else -> 0.50f
    }
    val maxL = when {
        isBrightHue -> 0.58f
        isDeepHue -> 0.66f
        else -> 0.62f
    }
    return rawLightness.coerceIn(minL, maxL)
}

private data class AdaptiveHueBucketSummary(
    val hueDeg: Float,
    val saturation: Float,
    val lightness: Float,
    val weight: Float,
)

private fun analyzeChromaticHueBuckets(pixels: IntArray?): List<AdaptiveHueBucketSummary> {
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
        if (lig < MIN_CHROMATIC_LIG || lig > MAX_CHROMATIC_LIG || sat < MIN_CHROMATIC_SAT) continue

        // Prefer balanced midtones; avoid blown highlights or crushed mud
        val midtoneWeight = 1f - abs(lig - 0.48f).coerceAtMost(0.45f) * 1.45f
        val sampleWeight = sat.pow(1.35f) * midtoneWeight.coerceAtLeast(0.12f)
        val bucket = ((hue / 30f).toInt()).coerceIn(0, bucketCount - 1)
        val rad = hue.toDouble() * (PI / 180.0)
        weightSum[bucket] += sampleWeight
        hueWeightedSin[bucket] += (sin(rad) * sampleWeight).toFloat()
        hueWeightedCos[bucket] += (cos(rad) * sampleWeight).toFloat()
        satWeightedSum[bucket] += sat * sampleWeight
        ligWeightedSum[bucket] += lig * sampleWeight
    }

    return buildList {
        for (i in 0 until bucketCount) {
            val w = weightSum[i]
            if (w <= 0.01f) continue
            val avgRad = atan2(hueWeightedSin[i].toDouble(), hueWeightedCos[i].toDouble())
            val avgHue = (((avgRad * (180.0 / PI)).toFloat() % 360f) + 360f) % 360f
            add(
                AdaptiveHueBucketSummary(
                    hueDeg = avgHue,
                    saturation = (satWeightedSum[i] / w).coerceIn(0f, 1f),
                    lightness = (ligWeightedSum[i] / w).coerceIn(0f, 1f),
                    weight = w,
                ),
            )
        }
    }.sortedByDescending { it.weight }
}

private fun circularHueDistanceDeg(a: Float, b: Float): Float =
    abs(((a - b) % 360f + 540f) % 360f - 180f)

private fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val l = (maxC + minC) * 0.5f
    val d = maxC - minC
    if (d < 1e-5f) return floatArrayOf(0f, 0f, l.coerceIn(0f, 1f))
    val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
    val h = when (maxC) {
        r -> ((g - b) / d + (if (g < b) 6f else 0f)) * 60f
        g -> ((b - r) / d + 2f) * 60f
        else -> ((r - g) / d + 4f) * 60f
    }
    return floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

private fun hslToColor(hDeg: Float, s: Float, l: Float, alpha: Float = 1f): Color {
    val h = (((hDeg % 360f) + 360f) % 360f) / 360f
    val sat = s.coerceIn(0f, 1f)
    val lig = l.coerceIn(0f, 1f)
    if (sat < 1e-4f) return Color(lig, lig, lig, alpha)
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
    return Color(
        red = hue2rgb(h + 1f / 3f).coerceIn(0f, 1f),
        green = hue2rgb(h).coerceIn(0f, 1f),
        blue = hue2rgb(h - 1f / 3f).coerceIn(0f, 1f),
        alpha = alpha.coerceIn(0f, 1f),
    )
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val f = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * f,
        green = a.green + (b.green - a.green) * f,
        blue = a.blue + (b.blue - a.blue) * f,
        alpha = a.alpha + (b.alpha - a.alpha) * f,
    )
}
