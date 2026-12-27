package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChapterSkipIntervalsDesktopTest {
    private val durationMs = 1_440_000L

    private fun chapters(vararg pairs: Pair<Long, String?>): List<PlayerChapter> =
        PlayerChapters.normalize(pairs.map { (startMs, title) -> PlayerChapter(startMs, title) })

    @Test
    fun numberedOpeningAndEndingWithSongTitleMatch() {
        val chapters = chapters(
            0L to "Opening 4 - \"Bon Voyage!\" por Bon-Bon Blanco",
            111_000L to "Parte A",
            619_000L to "Parte B",
            1_315_000L to "Ending 13 - \"Dream ship\" por Aiko Ikuta",
            1_386_000L to "Adelanto",
        )
        val intervals = ChapterSkipIntervals.fromChapters(chapters, durationMs)
        assertEquals(0.0, intervals.single { it.type == "intro" }.startTime)
        assertEquals(1_315.0, intervals.single { it.type == "outro" }.startTime)
    }

    @Test
    fun opWithColonSongTitleMatches() {
        val chapters = chapters(0L to "Prologue", 90_000L to "OP: Cruel Angel's Thesis", 180_000L to "Episode")
        val intervals = ChapterSkipIntervals.fromChapters(chapters, durationMs)
        assertTrue(intervals.any { it.type == "intro" })
    }

    @Test
    fun openingFollowedByWordsWithoutSeparatorDoesNotMatch() {
        val chapters = chapters(0L to "Opening Night", 90_000L to "Ending Of The War", 180_000L to "Episode")
        val intervals = ChapterSkipIntervals.fromChapters(chapters, durationMs)
        assertTrue(intervals.isEmpty())
    }

    @Test
    fun movieEndCreditsLongerThanFourMinutesMatch() {
        val chapters = chapters(0L to "Opening Titles", 5_873_000L to "End Credits")
        val intervals = ChapterSkipIntervals.fromChapters(chapters, 6_191_000L)
        assertEquals(5_873.0, intervals.single { it.type == "outro" }.startTime)
    }

    @Test
    fun endCreditsLongerThanFifteenMinutesAreFilteredOut() {
        val chapters = chapters(0L to "Movie", 5_000_000L to "End Credits")
        val intervals = ChapterSkipIntervals.fromChapters(chapters, 6_000_000L)
        assertTrue(intervals.none { it.type == "outro" })
    }

    @Test
    fun edLongerThanFourMinutesIsStillFilteredOut() {
        val chapters = chapters(0L to "Episode", 1_100_000L to "ED")
        val intervals = ChapterSkipIntervals.fromChapters(chapters, durationMs)
        assertTrue(intervals.none { it.type == "outro" })
    }
}
