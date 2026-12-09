package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.audiosync.FastSyncCandidate
import com.nuvio.app.features.audiosync.SpeechTimeline
import com.nuvio.app.features.audiosync.SubtitleAudioAligner
import com.nuvio.app.features.audiosync.SubtitleSpeechTrack
import com.nuvio.app.features.audiosync.evaluateFastAudioCandidates
import com.nuvio.app.features.audiosync.planFastBurstSpots
import com.nuvio.app.features.autosync.AutoSyncMpvCoordinator
import com.nuvio.app.features.autosync.AutoSyncMpvPlatform
import com.nuvio.app.features.autosync.AutoSyncSyncedSubtitle
import com.nuvio.app.features.player.PlayerEngineController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSubtitleSyncHelperTest {
    @Test
    fun `computeTwoTapSubtitleDeltaMs aligns early and late subtitles cleanly`() {
        // Dialogue heard at 10.0s, late subtitle appeared at 12.5s -> pull subtitles 2.5s earlier
        assertEquals(-2_500, computeTwoTapSubtitleDeltaMs(heardAtMs = 10_000L, seenAtMs = 12_500L))
        // Subtitle appeared early at 8.0s, dialogue heard at 10.0s -> push subtitles 2.0s later
        assertEquals(2_000, computeTwoTapSubtitleDeltaMs(heardAtMs = 10_000L, seenAtMs = 8_000L))
        // Clamped within +/- 60s
        assertEquals(-60_000, computeTwoTapSubtitleDeltaMs(heardAtMs = 5_000L, seenAtMs = 120_000L))
        assertEquals(60_000, computeTwoTapSubtitleDeltaMs(heardAtMs = 120_000L, seenAtMs = 5_000L))
    }

    @Test
    fun `format helpers produce readable delay, toast, and timestamps`() {
        assertEquals("0.00s", formatSubtitleDelayLabel(0))
        assertEquals("+0.25s", formatSubtitleDelayLabel(250))
        assertEquals("-1.40s", formatSubtitleDelayLabel(-1_400))

        assertEquals("Subtitles: Synced (0.00s)", formatSubtitleDelayToast(0))
        assertEquals("Subtitles: +0.25s (later)", formatSubtitleDelayToast(250))
        assertEquals("Subtitles: -1.40s (earlier)", formatSubtitleDelayToast(-1_400))

        assertEquals("0:00.0", formatShortSyncTimestamp(-50L))
        assertEquals("12:34.5", formatShortSyncTimestamp((12 * 60 + 34) * 1000L + 500L))
    }

    @Test
    fun `desktop coordinator skips automatic background sync and runs only on button press`() {
        AutoSyncSyncedSubtitle.clear()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var attachedUrl: String? = null
        val dummyController = Proxy.newProxyInstance(
            PlayerEngineController::class.java.classLoader,
            arrayOf(PlayerEngineController::class.java),
        ) { _, method, args ->
            if (method.name == "setSubtitleUri" && args != null && args.isNotEmpty()) {
                attachedUrl = args[0] as? String
            }
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                else -> null
            }
        } as PlayerEngineController

        val coordinator = AutoSyncMpvCoordinator(
            scope = scope,
            sourceUrl = "https://example.com/movie.mkv",
            sourceHeaders = emptyMap(),
            getSubtitleHeaders = { emptyMap() },
            getPreferredLanguage = { "en" },
            platform = object : AutoSyncMpvPlatform {
                override suspend fun writeSubtitleFile(
                    fileName: String,
                    stalePrefix: String,
                    content: String,
                ): String? = null
            },
            allowAutomaticStart = false,
        )
        val wrapped = coordinator.wrap(dummyController) { _, _ -> } as com.nuvio.app.features.autosync.AutoSyncPlayerController
        val testSubUrl = "https://example.com/sub.srt"

        // Automatic startup/selection calls must attach the subtitle directly without triggering AutoSync.
        wrapped.setSubtitleUriWithAutoSync(testSubUrl)
        assertEquals(testSubUrl, attachedUrl)
        assertNull(AutoSyncSyncedSubtitle.status.value)

        wrapped.setSubtitleUriWithSelectedAutoSync(testSubUrl)
        assertNull(AutoSyncSyncedSubtitle.status.value)

        wrapped.setSubtitleUriWithRestoredAutoSync(testSubUrl)
        assertNull(AutoSyncSyncedSubtitle.status.value)

        // Pressing the Auto-Sync button triggers on-demand sync explicitly.
        wrapped.syncSubtitleOnDemand(testSubUrl)
        assertNotNull(AutoSyncSyncedSubtitle.status.value)
        assertEquals(testSubUrl, AutoSyncSyncedSubtitle.status.value?.url)

        coordinator.dispose()
        scope.cancel()
    }

    @Test
    fun `planFastBurstSpots works for both short clips and feature films`() {
        val shortTrack = SubtitleSpeechTrack.fromCues(
            listOf(
                Triple(20_000L, 22_500L, "Hello there"),
                Triple(24_000L, 27_000L, "General Kenobi"),
                Triple(28_000L, 31_000L, "Short dialogue burst"),
                Triple(32_000L, 34_000L, "More words here"),
            ),
        )
        val shortSpots = planFastBurstSpots(
            track = shortTrack,
            positionMs = 25_000L,
            durationMs = 180_000L,
            spotMs = 16_000L,
        )
        assertTrue(shortSpots.isNotEmpty())
        assertTrue(shortSpots.all { it in 0L..(180_000L - 16_000L) })

        val movieCues = buildList {
            for (sec in 300..6600 step 4) {
                add(Triple(sec * 1_000L, sec * 1_000L + 1_800L, "Dialogue line $sec"))
            }
        }
        val movieTrack = SubtitleSpeechTrack.fromCues(movieCues)
        val movieSpots = planFastBurstSpots(
            track = movieTrack,
            positionMs = 600_000L,
            durationMs = 7_200_000L,
            spotMs = 16_000L,
        )
        assertEquals(2, movieSpots.size)
        assertTrue(kotlin.math.abs(movieSpots[1] - movieSpots[0]) >= 32_000L)
    }

    @Test
    fun `evaluateFastAudioCandidates matches primary or switches to best alternative`() {
        val timeline = SpeechTimeline()
        val totalFrames = 600 // 19.2 seconds at 32 ms per frame
        val activeSpeechIntervals = listOf(3_000L..4_800L, 6_500L..8_200L, 10_000L..12_200L, 14_000L..15_800L)
        for (f in 0 until totalFrames) {
            val ms = (f * SpeechTimeline.FRAME_DURATION_MS).toLong()
            val speaking = activeSpeechIntervals.any { ms in it }
            timeline.record(f, if (speaking) 0.92f else 0.03f)
        }
        val prepared = SubtitleAudioAligner.prepare(timeline.segments(), -60_000.0, 60_000.0)
        assertNotNull(prepared)

        val alignedCues = activeSpeechIntervals.mapIndexed { idx, range ->
            Triple(range.first - 2_000L, range.last - 2_000L, "Line $idx")
        }
        val mismatchedCues = listOf(
            Triple(100_000L, 102_000L, "Wrong A"),
            Triple(110_000L, 112_000L, "Wrong B"),
            Triple(120_000L, 122_000L, "Wrong C"),
            Triple(130_000L, 132_000L, "Wrong D"),
        )

        val goodCandidate = FastSyncCandidate(
            url = "https://example.com/good.srt",
            body = "",
            track = SubtitleSpeechTrack.fromCues(alignedCues),
        )
        val badCandidate = FastSyncCandidate(
            url = "https://example.com/bad.srt",
            body = "",
            track = SubtitleSpeechTrack.fromCues(mismatchedCues),
        )

        val directMatch = evaluateFastAudioCandidates(prepared, goodCandidate, listOf(badCandidate))
        assertNotNull(directMatch)
        assertFalse(directMatch.switched)
        assertEquals(goodCandidate.url, directMatch.candidate.url)
        assertEquals(2_000.0, directMatch.estimate.shiftMs, 450.0)

        val switchedMatch = evaluateFastAudioCandidates(prepared, badCandidate, listOf(goodCandidate))
        assertNotNull(switchedMatch)
        assertTrue(switchedMatch.switched)
        assertEquals(goodCandidate.url, switchedMatch.candidate.url)
    }
}
