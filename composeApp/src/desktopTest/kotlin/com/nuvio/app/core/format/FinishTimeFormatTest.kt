package com.nuvio.app.core.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FinishTimeFormatTest {
    @Test
    fun `computeFinishEpochMs handles 1h 40m across playback speeds and edge cases`() {
        val startEpochMs = 1_700_000_000_000L
        val oneHourFortyMs = 100L * 60_000L

        assertEquals(startEpochMs + oneHourFortyMs, computeFinishEpochMs(startEpochMs, oneHourFortyMs, 1.0f))
        assertEquals(startEpochMs + 80L * 60_000L, computeFinishEpochMs(startEpochMs, oneHourFortyMs, 1.25f))
        assertEquals(startEpochMs + 50L * 60_000L, computeFinishEpochMs(startEpochMs, oneHourFortyMs, 2.0f))
        assertEquals(startEpochMs + oneHourFortyMs, computeFinishEpochMs(startEpochMs, oneHourFortyMs, Float.NaN))
        assertEquals(startEpochMs + oneHourFortyMs, computeFinishEpochMs(startEpochMs, oneHourFortyMs, 0f))

        assertNull(computeFinishEpochMs(startEpochMs, 0L, 1.0f))
        assertNull(computeFinishEpochMs(startEpochMs, -500L, 1.0f))
    }

    @Test
    fun `formatEndsAtFromMinutes formats 8 00 plus 100 min as Ends at 9 40 PM`() {
        val eightPmMs = 20L * 60L * 60_000L
        val formatted = formatEndsAtFromMinutes(
            nowEpochMs = eightPmMs,
            runtimeMinutes = 100,
            formatTime = { epochMs ->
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
            },
        )
        assertEquals("Ends at 9:40 PM", formatted)
        assertNull(formatEndsAtFromMinutes(eightPmMs, null))
        assertNull(formatEndsAtFromMinutes(eightPmMs, 0))
    }
}
