package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.NightMode
import com.nuvio.app.features.player.PlayerControlSubtitleOptionItem
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.ZoneOffset
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPlayerEnhancementsTest {
    @Test
    fun `buildMpvAudioFilterGraph builds clean lavfi chains across presets`() {
        assertEquals("", buildMpvAudioFilterGraph(DesktopAudioEnhancementState()))

        val light = buildMpvAudioFilterGraph(DesktopAudioEnhancementState(nightMode = NightMode.LIGHT))
        assertTrue(light.startsWith("lavfi=[acompressor=") && light.contains("dynaudnorm="))

        val med = buildMpvAudioFilterGraph(DesktopAudioEnhancementState(nightMode = NightMode.MEDIUM))
        assertTrue(med.contains("ratio=4"))

        val strong = buildMpvAudioFilterGraph(DesktopAudioEnhancementState(nightMode = NightMode.STRONG))
        assertTrue(strong.contains("ratio=6"))

        val voiceOnly = buildMpvAudioFilterGraph(DesktopAudioEnhancementState(voiceBoost = true))
        assertTrue(voiceOnly.contains("highpass=f=100") && voiceOnly.contains("equalizer=f=2400") && voiceOnly.contains("alimiter="))

        val combined = buildMpvAudioFilterGraph(
            DesktopAudioEnhancementState(nightMode = NightMode.MEDIUM, voiceBoost = true, amplificationDb = 18),
        )
        assertTrue(combined.contains("acompressor=") && combined.contains("highpass=") && combined.contains("volume=12dB") && combined.endsWith("alimiter=limit=0.95:attack=5:release=50]"))
    }

    @Test
    fun `what did they say helpers rewind, select track, and restore cleanly`() {
        assertEquals(0L, computeRewindTargetMs(3_000L, 8_000L))
        assertEquals(52_000L, computeRewindTargetMs(60_000L, 8_000L))

        val activeTempSession = WhatDidTheySaySession(
            active = true,
            restoreHideAtMs = 60_500L,
            hadSubtitlesVisibleBefore = false,
            temporaryTrackApplied = true,
        )
        assertFalse(shouldRestoreSubtitlesOff(activeTempSession, 55_000L))
        assertTrue(shouldRestoreSubtitlesOff(activeTempSession, 60_500L))
        assertFalse(shouldRestoreSubtitlesOff(activeTempSession.copy(hadSubtitlesVisibleBefore = true), 70_000L))

        val options = listOf(
            PlayerControlSubtitleOptionItem(id = "off", languageKey = "__off__"),
            PlayerControlSubtitleOptionItem(id = "es-addon", languageKey = "es", kind = "addon", index = 0),
            PlayerControlSubtitleOptionItem(id = "en-addon", languageKey = "en", kind = "addon", index = 1),
            PlayerControlSubtitleOptionItem(id = "en-builtin", languageKey = "eng", kind = "builtIn", index = 2),
        )
        assertEquals("en-builtin", pickBestTemporarySubtitleOption(options, "en")?.id)
        assertEquals("es-addon", pickBestTemporarySubtitleOption(options, "es")?.id)
        assertNull(pickBestTemporarySubtitleOption(listOf(options.first()), "en"))
    }

    @Test
    fun `sleep timer state computes countdown, extend, end of content, and badge`() {
        val t0 = 1_700_000_000_000L
        val timer = DesktopSleepTimerState.startDuration(t0, 15)
        assertEquals(15 * 60_000L, timer.remainingMs(t0))
        assertFalse(timer.isExpired(t0 + 14 * 60_000L))
        assertTrue(timer.isExpired(t0 + 15 * 60_000L))
        assertEquals("Sleep 15:00", timer.formatBadgeText(t0))
        assertEquals("1:05:00", DesktopSleepTimerState.formatCountdown(65 * 60_000L))

        val extended = DesktopSleepTimerState.extendDuration(timer, t0 + 5 * 60_000L, 15)
        assertEquals(25 * 60_000L, extended.remainingMs(t0 + 5 * 60_000L))

        val endTimer = DesktopSleepTimerState.startEndOfContent()
        assertEquals("Sleep at end", endTimer.formatBadgeText(t0))
        assertEquals(null, DesktopSleepTimerState().formatBadgeText(t0))
    }

    @Test
    fun `screenshot helper sanitizes titles and avoids filename collisions`() {
        assertEquals("Spider-Man_No_Way_Home", sanitizeScreenshotTitle("Spider-Man: No Way Home?"))
        assertEquals("Nuvio", sanitizeScreenshotTitle("///:::   "))

        val tempDir = Files.createTempDirectory("nuvio_ss_test").toFile()
        try {
            val epoch = 1_700_000_000_000L
            val first = resolveScreenshotFile("Primetime: 4K", epoch, tempDir, ZoneOffset.UTC)
            assertTrue(first.name.startsWith("Primetime_4K_") && first.name.endsWith(".png"))
            assertNotNull(first.parentFile)
            first.writeText("fake")

            val second = resolveScreenshotFile("Primetime: 4K", epoch, tempDir, ZoneOffset.UTC)
            assertTrue(second.name.endsWith("_1.png"))

            // Encode 2x2 BGRA buffer and verify exact decoded RGB pixels in written PNG
            val packed = ByteArray(8 + 2 * 2 * 4)
            ByteBuffer.wrap(packed, 0, 8).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(2)
            // Pixel (0,0) BGRA = (56, 133, 255, 255) -> RGB (255, 133, 56)
            packed[8] = 56; packed[9] = 133.toByte(); packed[10] = 255.toByte(); packed[11] = 255.toByte()
            val encodedPng = Files.createTempFile(tempDir.toPath(), "encoded", ".png").toFile()
            assertTrue(writeBgraScreenshotPng(packed, encodedPng))
            val decoded = ImageIO.read(encodedPng)
            assertEquals(2, decoded.width)
            assertEquals(2, decoded.height)
            assertEquals(0xFFFF8538.toInt(), decoded.getRGB(0, 0))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
