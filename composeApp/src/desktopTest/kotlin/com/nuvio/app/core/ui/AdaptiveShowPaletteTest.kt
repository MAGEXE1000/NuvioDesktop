package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdaptiveShowPaletteTest {

    private fun rgbToHsl(color: Color): FloatArray {
        val r = color.red
        val g = color.green
        val b = color.blue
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
        return floatArrayOf(((h % 360f) + 360f) % 360f, s, l)
    }

    private fun circularHueDistanceDeg(a: Float, b: Float): Float =
        abs(((a - b) % 360f + 540f) % 360f - 180f)

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun `null dominant color falls back cleanly to fallback accent`() {
        val fallback = Color(0xFF3A6DF0)
        val result = deriveAdaptiveShowAccent(dominantColor = null, fallbackAccent = fallback)

        assertEquals(fallback, result.accent)
        assertTrue(result.glowColor.alpha in 0.25f..0.45f)
        val vignetteHsl = rgbToHsl(result.vignetteTint)
        assertTrue(vignetteHsl[2] in 0.08f..0.11f, "Expected dark-room vignette lightness ~0.095, got ${vignetteHsl[2]}")
    }

    @Test
    fun `achromatic white and black inputs fall back cleanly`() {
        val fallback = Color(0xFFFFFFFF)
        val fromWhite = deriveAdaptiveShowAccent(Color.White, fallback)
        val fromBlack = deriveAdaptiveShowAccent(Color.Black, fallback)
        val fromGray = deriveAdaptiveShowAccent(Color(0xFF777777), fallback)
        val fromTransparent = deriveAdaptiveShowAccent(Color(0x20FF0000), fallback)

        assertEquals(fallback, fromWhite.accent)
        assertEquals(fallback, fromBlack.accent)
        assertEquals(fallback, fromGray.accent)
        assertEquals(fallback, fromTransparent.accent)

        // Vignette tint still provides subtle cool dark base matching OpeningEclipseShader (hue ~224)
        val vignetteHsl = rgbToHsl(fromWhite.vignetteTint)
        assertTrue(circularHueDistanceDeg(vignetteHsl[0], 224f) < 5f)
        assertTrue(vignetteHsl[2] in 0.08f..0.11f)
    }

    @Test
    fun `dark crushed dominant color is lifted to readable range`() {
        val deepNavy = Color(0xFF0A1433)
        val result = deriveAdaptiveShowAccent(deepNavy, fallbackAccent = Color.White)
        val accentHsl = rgbToHsl(result.accent)
        val vignetteHsl = rgbToHsl(result.vignetteTint)

        assertTrue(accentHsl[2] >= 0.52f, "Deep navy accent should be lifted for dark-room readability, got ${accentHsl[2]}")
        assertTrue(accentHsl[1] in 0.46f..0.78f)
        assertTrue(circularHueDistanceDeg(accentHsl[0], 225f) < 12f)
        assertTrue(vignetteHsl[2] in 0.08f..0.11f)
        assertTrue(result.glowColor.alpha in 0.30f..0.42f)
    }

    @Test
    fun `neon bright dominant color is softened to dark-room-safe range`() {
        val blindingYellow = Color(0xFFFFFF44)
        val result = deriveAdaptiveShowAccent(blindingYellow, fallbackAccent = Color.White)
        val accentHsl = rgbToHsl(result.accent)

        assertTrue(accentHsl[2] <= 0.60f, "Bright yellow should be calmed below 0.60 lightness, got ${accentHsl[2]}")
        assertTrue(accentHsl[1] <= 0.78f, "Neon saturation should be clamped <= 0.78, got ${accentHsl[1]}")
        assertTrue(circularHueDistanceDeg(accentHsl[0], 60f) < 10f)
    }

    @Test
    fun `argb extractor picks dominant chromatic hue ignoring black bars and white text`() {
        val crimson = argb(255, 200, 35, 50)
        val blackBar = argb(255, 5, 5, 8)
        val whiteText = argb(255, 250, 250, 252)
        val transparent = argb(0, 0, 255, 0)

        val artwork = IntArray(40) { idx ->
            when {
                idx < 15 -> blackBar
                idx < 25 -> whiteText
                idx < 30 -> transparent
                else -> crimson
            }
        }

        val result = deriveAdaptiveShowAccentFromArgb(
            artworkArgb = artwork,
            logoArgb = null,
            fallbackAccent = Color(0xFF3A6DF0),
        )
        val accentHsl = rgbToHsl(result.accent)
        assertTrue(
            circularHueDistanceDeg(accentHsl[0], 354f) < 15f,
            "Expected crimson hue near 354 deg, got ${accentHsl[0]}",
        )
        assertTrue(accentHsl[1] in 0.46f..0.78f)
        assertTrue(accentHsl[2] in 0.48f..0.64f)
    }

    @Test
    fun `argb extractor falls back to logo when artwork is monochrome or null`() {
        val emerald = argb(255, 28, 185, 110)
        val monochromeArt = IntArray(20) { argb(255, 40, 40, 42) }
        val logo = IntArray(12) { emerald }

        val result = deriveAdaptiveShowAccentFromArgb(
            artworkArgb = monochromeArt,
            logoArgb = logo,
            fallbackAccent = Color.White,
        )
        val accentHsl = rgbToHsl(result.accent)
        assertTrue(
            circularHueDistanceDeg(accentHsl[0], 151f) < 15f,
            "Expected emerald hue near 151 deg, got ${accentHsl[0]}",
        )
    }

    @Test
    fun `argb extractor blends distinct vivid logo hue subtly into glowColor`() {
        val blueArt = IntArray(20) { argb(255, 30, 90, 210) }
        val crimsonLogo = IntArray(10) { argb(255, 220, 40, 50) }

        val artOnly = deriveAdaptiveShowAccentFromArgb(blueArt, null, Color.White)
        val withLogo = deriveAdaptiveShowAccentFromArgb(blueArt, crimsonLogo, Color.White)

        // Primary accent stays anchored to artwork hue
        assertTrue(circularHueDistanceDeg(rgbToHsl(artOnly.accent)[0], rgbToHsl(withLogo.accent)[0]) < 2f)
        // Distinct logo gently shifts the glow color warmer
        assertTrue(withLogo.glowColor.red > artOnly.glowColor.red + 0.08f)
    }

    @Test
    fun `argb extractor falls back when both artwork and logo are null or empty`() {
        val fallback = Color(0xFF8B5CF6)
        val result = deriveAdaptiveShowAccentFromArgb(null, IntArray(0), fallback)
        assertEquals(fallback, result.accent)
    }

    @Test
    fun `resolveAdaptiveShowAccent respects enabled flag`() {
        val fallback = Color(0xFFFFFFFF)
        val derived = deriveAdaptiveShowAccent(Color(0xFFCC3344), fallback)

        val enabledResult = resolveAdaptiveShowAccent(enabled = true, derived = derived, fallbackAccent = fallback)
        val disabledResult = resolveAdaptiveShowAccent(enabled = false, derived = derived, fallbackAccent = fallback)

        assertEquals(derived, enabledResult)
        assertEquals(fallback, disabledResult.accent)
    }
}
