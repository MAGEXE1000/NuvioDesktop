package com.nuvio.app.features.player.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSmartPlaybackFeaturesTest {

    @Test
    fun `auto translate triggers only when enabled, loaded, missing Spanish, and English source exists`() {
        assertFalse(
            shouldAutoTranslateToLatAmSpanish(
                enabled = false,
                isLoadingAddonSubtitles = false,
                isOpeningOverlayVisible = false,
                alreadyAttemptedForSession = false,
                subtitleLanguageKeys = listOf("__off__", "en"),
                hasTranslatableAddon = true,
            ),
        )
        assertFalse(
            shouldAutoTranslateToLatAmSpanish(
                enabled = true,
                isLoadingAddonSubtitles = false,
                isOpeningOverlayVisible = false,
                alreadyAttemptedForSession = false,
                subtitleLanguageKeys = listOf("__off__", "en", "es-419"),
                hasTranslatableAddon = true,
            ),
        )
        assertFalse(
            shouldAutoTranslateToLatAmSpanish(
                enabled = true,
                isLoadingAddonSubtitles = false,
                isOpeningOverlayVisible = false,
                alreadyAttemptedForSession = false,
                subtitleLanguageKeys = listOf("__off__", "en", "es-MX"),
                hasTranslatableAddon = true,
            ),
        )
        assertFalse(
            shouldAutoTranslateToLatAmSpanish(
                enabled = true,
                isLoadingAddonSubtitles = true,
                isOpeningOverlayVisible = false,
                alreadyAttemptedForSession = false,
                subtitleLanguageKeys = listOf("__off__", "en"),
                hasTranslatableAddon = true,
            ),
        )
        assertTrue(
            shouldAutoTranslateToLatAmSpanish(
                enabled = true,
                isLoadingAddonSubtitles = false,
                isOpeningOverlayVisible = false,
                alreadyAttemptedForSession = false,
                subtitleLanguageKeys = listOf("__off__", "en", "fr"),
                hasTranslatableAddon = true,
            ),
        )
    }

    @Test
    fun `drag and drop helpers filter supported subtitle extensions cleanly`() {
        assertTrue(isSupportedSubtitleFileName("movie.srt"))
        assertTrue(isSupportedSubtitleFileName("Episode.01.VTT"))
        assertTrue(isSupportedSubtitleFileName("anime.ass"))
        assertTrue(isSupportedSubtitleFileName("legacy.ssa"))
        assertFalse(isSupportedSubtitleFileName("video.mkv"))
        assertFalse(isSupportedSubtitleFileName("notes.txt"))

        val tempDir = Files.createTempDirectory("nuvio-dnd-test")
        try {
            val videoFile = tempDir.resolve("movie.mkv").toFile().apply { writeText("video") }
            val subFile = tempDir.resolve("subs.es.srt").toFile().apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHola\n") }
            assertEquals(subFile, extractDroppedSubtitleFile(listOf(videoFile, subFile)))
            assertNull(extractDroppedSubtitleFile(listOf(videoFile)))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `deriveSeriesMemoryKey normalizes series titles and ignores movies or blanks`() {
        assertNull(deriveSeriesMemoryKey(title = "Inception", isSeries = false))
        assertNull(deriveSeriesMemoryKey(title = "   ", isSeries = true))
        assertEquals("series:breaking bad", deriveSeriesMemoryKey(title = "  Breaking Bad  ", isSeries = true))
    }

    @Test
    fun `computeEndCreditsVideoTransform stays identity at 0 and shrinks upper-left inside bounds at 1`() {
        val full = computeEndCreditsVideoTransform(progress = 0f, containerW = 1920f, containerH = 1080f)
        assertEquals(1f, full.scale)
        assertEquals(0f, full.translationX)
        assertEquals(0f, full.translationY)
        assertEquals(0f, full.cornerRadiusDp)

        val shrunk = computeEndCreditsVideoTransform(progress = 1f, containerW = 1920f, containerH = 1080f)
        assertEquals(0.54f, shrunk.scale)
        assertTrue(shrunk.translationX < 0f, "expected upper-left X shift, got ${shrunk.translationX}")
        assertTrue(shrunk.translationY < 0f, "expected upper-left Y shift, got ${shrunk.translationY}")
        assertEquals(16f, shrunk.cornerRadiusDp)

        val leftEdge = (1920f * (1f - shrunk.scale) * 0.5f) + shrunk.translationX
        val topEdge = (1080f * (1f - shrunk.scale) * 0.5f) + shrunk.translationY
        assertTrue(leftEdge >= 0f && leftEdge + 1920f * shrunk.scale <= 1920f)
        assertTrue(topEdge >= 0f && topEdge + 1080f * shrunk.scale <= 1080f)
    }
}
