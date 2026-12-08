package com.nuvio.app.features.details

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SeasonBingeSummaryTest {
    private val eightPmMs = 20L * 60L * 60_000L
    private val deterministicTime: (Long) -> String = { epochMs ->
        val totalMinutes = ((epochMs / 60_000L) % (24L * 60L)).toInt()
        val hour24 = totalMinutes / 60
        val min = totalMinutes % 60
        val amPm = if (hour24 >= 12) "PM" else "AM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        "$hour12:${min.toString().padStart(2, '0')} $amPm"
    }

    @Test
    fun `computeSeasonBingeSummary calculates partial, completed, and averaged runtime`() {
        val episodes = listOf(
            MetaVideo(id = "e1", title = "Ep 1", season = 1, episode = 1, runtime = 50),
            MetaVideo(id = "e2", title = "Ep 2", season = 1, episode = 2, runtime = 50),
            MetaVideo(id = "e3", title = "Ep 3", season = 1, episode = 3, runtime = null),
            MetaVideo(id = "e4", title = "Ep 4", season = 1, episode = 4, runtime = 50),
        )
        val partial = computeSeasonBingeSummary(
            episodes = episodes,
            fallbackRuntimeMinutes = 45,
            isWatched = { it.id == "e1" },
        )
        assertEquals(4, partial.totalEpisodes)
        assertEquals(3, partial.unwatchedEpisodes)
        // e3 uses average of known episodes (50m) -> 3 * 50 = 150m
        assertEquals(150, partial.remainingMinutes)
        assertFalse(partial.isSeasonComplete)

        val formatted = formatSeasonBingeText(partial, eightPmMs, deterministicTime)
        assertTrue(formatted?.contains("3 eps left") == true)
        assertTrue(formatted?.contains("Ends at 10:30 PM") == true)

        val completed = computeSeasonBingeSummary(episodes, 45) { true }
        assertTrue(completed.isSeasonComplete)
        assertEquals("Season completed · 4 eps", formatSeasonBingeText(completed, eightPmMs, deterministicTime))

        val overTwelveHours = computeSeasonBingeSummary(
            episodes = List(20) { i -> MetaVideo(id = "x$i", title = "Ep $i", runtime = 50) },
            fallbackRuntimeMinutes = 50,
            isWatched = { false },
        )
        val longText = formatSeasonBingeText(overTwelveHours, eightPmMs, deterministicTime)
        assertTrue(longText?.contains("20 eps left") == true)
        assertFalse(longText?.contains("Ends at") == true)

        assertNull(formatSeasonBingeText(computeSeasonBingeSummary(emptyList(), null) { false }, eightPmMs, deterministicTime))
    }
}
